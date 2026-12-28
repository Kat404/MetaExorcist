#!/usr/bin/env python3
"""Acceptance matrix for MetaExorcist: which criterion is actually PROVEN, and which is not.

Every row names the command that proves it, and the recipe RUNS those that can be run. A criterion
with no working proof is printed `NO PROBADO` with the reason, never silently dropped and never
assumed green. An acceptance list that cannot say "not proven" is a wish list.

Byte-level checks read `build/qa`, which `just qa-files` populates with both sides of every fixture.

Criterion 8 costs a gigabyte and minutes per run, so it is deferred to `just qa-large` (the nightly
and manual workflow) unless this script is called with `--include-large`.
"""

import os
import subprocess
import sys
from pathlib import Path

# QA_DIR lo exporta el justfile como ruta ABSOLUTA (justfile_directory() / "build" / "qa"), y las
# recetas la prefieren así porque Gradle corre los tests con el directorio del MÓDULO como cwd, donde
# un `build/qa` relativo acaba en data-iso/build/qa. Sin QA_DIR —una corrida a mano, por ejemplo— el
# relativo sigue siendo correcto desde la raíz del repo, que es donde vive este script.
QA = Path(os.environ.get("QA_DIR") or "build/qa")
CONTAINERS = {"moov", "trak", "mdia", "minf", "stbl", "dinf", "udta", "edts", "mvex"}


def boxes(buf, off, end):
    while off + 8 <= end:
        size = int.from_bytes(buf[off : off + 4], "big")
        typ = buf[off + 4 : off + 8].decode("latin1")
        header = 8
        if size == 1:
            size = int.from_bytes(buf[off + 8 : off + 16], "big")
            header = 16
        elif size == 0:
            size = end - off
        yield off, size, typ, header
        off += size


def deep_boxes(buf, off, end, wanted):
    """Every occurrence of `wanted` at any depth, as (offset, size, type, header_size)."""
    found = []
    stack = [(off, end)]
    while stack:
        start, stop = stack.pop()
        for o, size, typ, header in boxes(buf, start, stop):
            if typ == wanted:
                found.append((o, size, typ, header))
            if typ in CONTAINERS:
                stack.append((o + header, o + size))
    return found


def deep(buf, off, end, wanted):
    """Every occurrence of `wanted` at any depth, as (offset, size) inside buf."""
    return [(o, size) for o, size, _typ, _header in deep_boxes(buf, off, end, wanted)]


TELEMETRY_HANDLERS = {b"meta", b"subt"}
TELEMETRY_ENTRIES = {b"gpmd", b"djmd", b"mett"}


def direct_child(buf, box, wanted):
    """First direct child of `box` with type `wanted`, or None."""
    off, size, _typ, header = box
    for child in boxes(buf, off + header, off + size):
        if child[2] == wanted:
            return child
    return None


def is_telemetry_trak(buf, trak):
    """Whether `trak` is a telemetry track per the engine's handler/sample-entry rule."""
    mdia = direct_child(buf, trak, "mdia")
    if mdia is None:
        return False
    hdlr = direct_child(buf, mdia, "hdlr")
    if hdlr is not None:
        payload = hdlr[0] + hdlr[3]
        if (
            payload + 12 <= hdlr[0] + hdlr[1]
            and buf[payload + 8 : payload + 12] in TELEMETRY_HANDLERS
        ):
            return True
    minf = direct_child(buf, mdia, "minf")
    stbl = direct_child(buf, minf, "stbl") if minf is not None else None
    stsd = direct_child(buf, stbl, "stsd") if stbl is not None else None
    if stsd is None:
        return False
    off = stsd[0] + stsd[3] + 8
    end = stsd[0] + stsd[1]
    while off + 8 <= end:
        entry_size = int.from_bytes(buf[off : off + 4], "big")
        if entry_size < 8 or off + entry_size > end:
            break
        if buf[off + 4 : off + 8] in TELEMETRY_ENTRIES:
            return True
        off += entry_size
    return False


def telemetry_table_spans(buf):
    """(offset, size) of every sample table inside a telemetry trak of buf."""
    spans = set()
    for moov_off, moov_size, _moov_type, moov_header in deep_boxes(
        buf, 0, len(buf), "moov"
    ):
        moov_payload = (moov_off + moov_header, moov_off + moov_size)
        for trak in deep_boxes(buf, moov_payload[0], moov_payload[1], "trak"):
            if not is_telemetry_trak(buf, trak):
                continue
            trak_off, trak_size, _trak_type, trak_header = trak
            for tag in ("stco", "co64", "stsz", "stz2"):
                for table_off, table_size in deep(
                    buf, trak_off + trak_header, trak_off + trak_size, tag
                ):
                    spans.add((table_off, table_size))
    return spans


def criterion_2_no_raw_gps():
    """La salida no debe llevar GPS: en JPEG y HEIC, con exiftool, que es el oráculo real.

    El criterio depende del motor de imágenes (F1-05), que existe desde el 2026-12-09, y su prueba
    ES la puerta de imágenes: `just qa-image` sanitiza cada fixture, cuenta con `exiftool` los
    campos GPS de JPEG y de HEIC (y Make/Model/XMP en HEIC), comprueba que la orientación JPEG se
    conserva y que la salida decodifica. Un `grep -c GPS` no valdría: el IFD GPS guarda racionales
    numéricos y nunca la palabra.
    """
    gate = subprocess.run(
        ["just", "qa-image"],
        capture_output=True,
        text=True,
        check=False,
    )
    if gate.returncode != 0:
        failures = [line.strip() for line in gate.stdout.splitlines() if "✗" in line]
        return False, "; ".join(failures)[:200] or "la puerta de imágenes falla"
    return (
        True,
        "la puerta de imágenes está verde: 0 campos GPS/identidad/XMP en JPEG y HEIC",
    )


def criterion_4_moov_never_grows():
    """The resulting moov must never be larger than the original one."""
    for orig in sorted(QA.glob("orig-*.mp4")):
        clean = orig.with_name(orig.name.replace("orig-", "clean-"))
        if not clean.exists():
            continue
        before = deep(orig.read_bytes(), 0, orig.stat().st_size, "moov")
        after = deep(clean.read_bytes(), 0, clean.stat().st_size, "moov")
        if not before or not after:
            return False, "no moov found"
        if after[0][1] > before[0][1]:
            return False, f"{clean.name}: moov grew {before[0][1]} -> {after[0][1]}"
    return True, "moov never grew"


def criterion_5_chunk_offsets_identical():
    """stco / co64 of every surviving track must be byte-identical to the original."""
    checked = 0
    for orig in sorted(QA.glob("orig-*.mp4")):
        clean = orig.with_name(orig.name.replace("orig-", "clean-"))
        if not clean.exists():
            continue
        a, b = orig.read_bytes(), clean.read_bytes()
        telemetry_tables = telemetry_table_spans(a)
        for tag in (b"stco", b"co64"):
            name = tag.decode()
            before = set(deep(a, 0, len(a), name))
            after = set(deep(b, 0, len(b), name))
            for off, size in sorted(before):
                if (off, size) in telemetry_tables:
                    if (off, size) in after:
                        return False, f"{clean.name}: telemetry {name} survived"
                    continue
                if (off, size) not in after:
                    return False, f"{clean.name}: {name} missing or moved"
                if a[off : off + size] != b[off : off + size]:
                    return False, f"{clean.name}: {name} changed"
                checked += 1
            for off, size in sorted(after - before):
                return False, f"{clean.name}: {name} moved or appeared"
    if not checked:
        return False, "no stco/co64 found in any fixture"
    return True, f"{checked} chunk offset tables byte-identical"


def criterion_3_playback_and_stsz():
    """The surviving media plays and stsz/stz2 are coherent: byte-identical to the original.

    SEI zeroing is same-length, so no sample size or chunk offset may move; `qa-playback` proves the
    decoded frames are identical. Both are measured here, never asserted.
    """
    checked = 0
    for orig in sorted(QA.glob("orig-*.mp4")):
        clean = orig.with_name(orig.name.replace("orig-", "clean-"))
        if not clean.exists():
            continue
        a, b = orig.read_bytes(), clean.read_bytes()
        telemetry_tables = telemetry_table_spans(a)
        compared = False
        for tag in ("stsz", "stz2"):
            before = set(deep(a, 0, len(a), tag))
            after = set(deep(b, 0, len(b), tag))
            if before or after:
                compared = True
            for off, size in sorted(before):
                if (off, size) in telemetry_tables:
                    if (off, size) in after:
                        return False, f"{clean.name}: telemetry {tag} survived"
                    continue
                if (off, size) not in after:
                    return False, f"{clean.name}: {tag} missing or moved"
                if a[off : off + size] != b[off : off + size]:
                    return False, f"{clean.name}: {tag} changed"
            for off, size in sorted(after - before):
                return False, f"{clean.name}: {tag} moved or appeared"
        if not compared:
            return False, f"{clean.name}: no stsz/stz2 table to compare"
        checked += 1
    if not checked:
        return False, "no orig/clean pair with stsz/stz2 to check"
    playback = subprocess.run(
        ["just", "qa-playback"], capture_output=True, text=True, check=False
    )
    if playback.returncode != 0:
        return False, "qa-playback failed: " + (playback.stdout or playback.stderr)[
            -160:
        ]
    return (
        True,
        f"{checked} pares con stsz/stz2 idénticos y framemd5 idéntico (qa-playback)",
    )


TELEMETRY_MARKERS = (b"GPMF-GPS-SECRET!", b"GPS5-LAT-SECRET!")


def telemetry_span(mdat: bytes):
    """Byte range covering the telemetry fixture's two sample payloads, if present."""
    starts = [mdat.find(marker) for marker in TELEMETRY_MARKERS]
    if any(start < 0 for start in starts):
        return None
    ends = [start + len(marker) for start, marker in zip(starts, TELEMETRY_MARKERS)]
    return min(starts), max(ends)


def criterion_6_mdat_copied_verbatim():
    """An mdat without SEI or telemetry is copied byte for byte; telemetry zeroes only its samples."""
    for orig in sorted(QA.glob("orig-*.mp4")):
        clean = orig.with_name(orig.name.replace("orig-", "clean-"))
        if not clean.exists():
            continue
        a, b = orig.read_bytes(), clean.read_bytes()
        for off, size in deep(a, 0, len(a), "mdat"):
            original_mdat = a[off : off + size]
            clean_mdat = b[off : off + size]
            if len(clean_mdat) != len(original_mdat):
                return False, f"{clean.name}: mdat length changed"
            if b"GPGGA" in original_mdat:
                continue  # the SEI fixture carries GPS inside mdat on purpose; see criterion 3
            span = telemetry_span(original_mdat)
            if span is not None:
                start, end = span
                if (
                    clean_mdat[:start] != original_mdat[:start]
                    or clean_mdat[end:] != original_mdat[end:]
                ):
                    return False, f"{clean.name}: mdat outside telemetry changed"
                if any(clean_mdat[start:end]):
                    return False, f"{clean.name}: telemetry samples not zeroed"
                continue
            if original_mdat != clean_mdat:
                return False, f"{clean.name}: mdat differs"
    return True, "every SEI-free, telemetry-free mdat is byte-identical"


def classify_gradle_test(proc, label):
    """PASS / FAIL / NO PROBADO from a Gradle test run.

    A run with no test lines means the tests did not execute: non-zero exit is dependency
    resolution, missing SDK or a rate limit; exit 0 may be an empty test filter. Either way it is
    unproven, not a product defect. Tests that ran and failed -- or a run that printed
    PASSED/FAILED and still exited non-zero -- are FAIL.
    """
    passed = proc.stdout.count("PASSED")
    failed = "FAILED" in proc.stdout
    if passed == 0 and not failed:
        tail = " | ".join(proc.stdout.strip().splitlines()[-3:])[:200] or "sin salida"
        return (
            None,
            f"NO PROBADO — Gradle no ejecutó pruebas ({label}): {tail}",
        )
    ok = proc.returncode == 0 and not failed and passed > 0
    if not ok:
        detail = [line.strip() for line in proc.stdout.splitlines() if "FAILED" in line]
        tail = " | ".join(proc.stdout.strip().splitlines()[-3:])[:200]
        return False, "; ".join(detail)[
            :200
        ] or tail or f"las pruebas de {label} no corrieron"
    return True, f"{passed} pruebas de {label} pasaron"


def criterion_1_byte_exact_roundtrip():
    """The writer must reproduce the reader's bytes; the box suites are that proof."""
    proc = subprocess.run(
        [
            "bash",
            "tools/gw",
            ":data-iso:test",
            "--rerun-tasks",
            "--console=plain",
            "--tests",
            "com.metaexorcist.data.iso.IsoBmffBoxTest",
            "--tests",
            "com.metaexorcist.data.iso.IsoBmffBoxSequenceTest",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    ok, note = classify_gradle_test(proc, "round-trip")
    if ok is True:
        return True, f"{proc.stdout.count('PASSED')} round-trip tests passed"
    return ok, note


def criterion_7_seekable_matches_non_seekable():
    """The two reading routes have to give the same result, byte for byte.

    The engine has two routes since `ISO-1.8`: one that reads a file by offset, and one that walks a
    stream it cannot rewind. The proof is a test that runs the same file through both and compares the
    bytes, plus the byte counter that shows the seekable route finds the `moov` without reading the
    media. `IsoHeifSanitizerTest` adds the same parity measurement for HEIC (`ISO-1.7`). A criterion
    proved by reading the code would not be a criterion.
    """
    proc = subprocess.run(
        [
            "bash",
            "tools/gw",
            ":data-iso:test",
            "--rerun-tasks",
            "--console=plain",
            "--tests",
            "com.metaexorcist.data.iso.IsoBmffSeekableRouteTest",
            "--tests",
            "com.metaexorcist.data.iso.IsoHeifSanitizerTest",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    ok, note = classify_gradle_test(proc, "rutas")
    if ok is True:
        return (
            True,
            f"las dos rutas dan los mismos bytes ({proc.stdout.count('PASSED')} pruebas)",
        )
    return ok, note


def criterion_8_bounded_memory():
    """Un GiB procesado con un heap de 64 MB, con los frames intactos al salir."""
    result = subprocess.run(
        ["python3", "tools/qa-largefile.py"],
        capture_output=True,
        text=True,
        check=False,
    )
    for line in result.stdout.splitlines():
        if line.strip().startswith("·") or line.strip().startswith("✓"):
            print(f"      {line.strip()}")
    return result.returncode == 0, (
        "1 GiB con heap de 64 MB, framemd5 idéntico"
        if result.returncode == 0
        else f"NO PROBADO — {result.stdout.strip().splitlines()[-1][:120] if result.stdout.strip() else 'no se pudo medir'}"
    )


MATRIX = [
    (
        "1",
        "byte-exact round-trip de caja ISO-BMFF",
        "V3",
        criterion_1_byte_exact_roundtrip,
    ),
    (
        "2",
        "el archivo de salida no contiene GPS en crudo (JPEG y HEIC)",
        "V1",
        criterion_2_no_raw_gps,
    ),
    (
        "3",
        "el MP4 resultante se reproduce y stsz es coherente",
        "V2",
        criterion_3_playback_and_stsz,
    ),
    (
        "4",
        "el moov resultante nunca es más grande que el original",
        "-",
        criterion_4_moov_never_grows,
    ),
    (
        "5",
        "stco/co64 de las pistas conservadas bit-idénticos al original",
        "-",
        criterion_5_chunk_offsets_identical,
    ),
    (
        "6",
        "un mdat sin SEI ni telemetría se copia byte a byte; en telemetría sólo sus muestras se ponen a cero",
        "-",
        criterion_6_mdat_copied_verbatim,
    ),
    (
        "7",
        "fuentes no seekable dan resultado idéntico al camino seekable",
        "-",
        criterion_7_seekable_matches_non_seekable,
    ),
    (
        "8",
        "cero OutOfMemoryError con un archivo de 1 GB",
        "-",
        criterion_8_bounded_memory,
    ),
]

REASONS = {
    "8": "NO PROBADO en este gate por diseño — cuesta 1 GiB y minutos por corrida; se mide en "
    "`just qa-large` (workflow nocturno/manual `.github/workflows/qa-large.yml`) con guarda de "
    "disco y evidencia publicada. Ejecuta `python3 tools/acceptance.py --include-large` para "
    "medirlo también aquí.",
}


def main():
    if not QA.exists() or not list(QA.glob("clean-*.mp4")):
        print(f"✗ sin archivos en {QA} — corre `just qa-files` primero")
        return 2

    include_large = "--include-large" in sys.argv[1:]
    print("Criterios de aceptación — `odd/tasks/iso-bmff-engine.md` §Criterios\n")
    failures = 0
    unproven = 0
    for number, text, verification, check in MATRIX:
        if check is None or (number == "8" and not include_large):
            unproven += 1
            state, note = "NO PROBADO", REASONS[number]
        else:
            ok, note = check()
            if ok is None:
                unproven += 1
                state = "NO PROBADO"
            else:
                state = "PASS" if ok else "FAIL"
                if not ok:
                    failures += 1
        tag = f"({verification})" if verification != "-" else ""
        print(f"  {state:<11} criterio {number} {tag}")
        print(f"              {text}")
        print(f"              → {note}")

    print(
        f"\n  {len(MATRIX) - unproven - failures} PASS · {failures} FAIL · {unproven} NO PROBADO"
    )
    if failures:
        print(
            "  Un criterio FAIL es un defecto. Uno NO PROBADO es una deuda, y está escrita."
        )
        return 1
    print("  Ningún FAIL. Los NO PROBADO son deuda declarada, no verde disfrazado.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
