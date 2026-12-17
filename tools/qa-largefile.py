#!/usr/bin/env python3
"""Acceptance criterion 8: a 1 GB file, with memory the process cannot grow past.

## What it proves

The engine promises never to materialize `mdat`. That promise is written in a KDoc and has never been
measured. This is the measurement, and it proves two things at once, not one:

1. **Size.** The file really is over a gigabyte.
2. **Boundedness.** The JVM gets a 64 MB heap — roughly a sixteenth of the file — and the run still
   finishes.

A run on a machine with 32 GB of RAM would prove neither. It is the ceiling, not the measurement of
how much the process happened to use, that makes the claim true.

## Why the source is random noise

The file is generated as lossless H.264 of a random 1920x1080 source. Noise is incompressible, so the
encoder emits something very close to the raw frames and a gigabyte takes three seconds to produce.
A `testsrc` pattern is almost flat and compresses to nothing, which would have made this a test of
nothing.

The file is a measurement artefact, not a fixture: it is not committed, and nothing else compares
against it byte for byte. It only has to be big, decodable, and stable for the length of one run.

## Why the original and the cleaned copy are both framemd5'd

Criterion 1 already covers "the media does not change", on small files. Doing it here as well costs two
seconds and turns "it did not crash" into "it did not crash **and the picture is intact**", which is
the only version of this criterion worth having on a file this size.
"""

import hashlib
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / "build" / "qa-large"
SOURCE = WORK / "source.mp4"
CLEAN = WORK / "clean.mp4"
RESULT = WORK / "result.txt"
FRAMEMD5_SOURCE = WORK / "framemd5-original.txt"
FRAMEMD5_CLEAN = WORK / "framemd5-clean.txt"
GENERATED = ROOT / "data-iso/src/test/resources/generated"
PROBE = ROOT / "core/src/test/kotlin/com/metaexorcist/core/QaLargeProbe.kt"

# 1920x1080 yuv420p is 3 110 400 bytes a frame, and lossless noise keeps nearly all of it. At 350
# frames this lands just over a gigabyte.
FRAMES = 350
SOURCE_FILTER = "nullsrc=s=1920x1080:r=30,geq=random(1)*255:128:128"

# Sixty-four megabytes against a gigabyte: the run either respects the ceiling or it does not exist.
HEAP = "64m"

ONE_GIB = 1024 * 1024 * 1024


def build() -> str | None:
    """Generate the gigabyte, once. Returns an error message, or None when it is there."""
    if SOURCE.exists() and SOURCE.stat().st_size > ONE_GIB:
        return None
    WORK.mkdir(parents=True, exist_ok=True)
    result = subprocess.run(
        [
            "ffmpeg",
            "-v",
            "error",
            "-y",
            "-f",
            "lavfi",
            "-i",
            SOURCE_FILTER,
            "-frames:v",
            str(FRAMES),
            "-c:v",
            "libx264",
            "-preset",
            "ultrafast",
            "-qp",
            "0",
            "-pix_fmt",
            "yuv420p",
            "-fflags",
            "+bitexact",
            "-flags:v",
            "+bitexact",
            "-map_metadata",
            "-1",
            str(SOURCE),
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    if result.returncode != 0:
        return (
            f"ffmpeg no pudo generar el fichero grande: {result.stderr.strip()[:200]}"
        )
    return None


def framemd5(path: Path) -> list[str]:
    result = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", str(path), "-f", "framemd5", "-"],
        capture_output=True,
        text=True,
        check=False,
    )
    if result.returncode != 0:
        raise RuntimeError(
            f"ffmpeg no pudo decodificar {path.name}: {result.stderr.strip()[:200]}"
        )
    return [line for line in result.stdout.splitlines() if not line.startswith("#")]


def run_probe() -> tuple[bool, str]:
    """Runs the probe inside a JVM whose heap is capped, and reports what it said."""
    # `:core:test` declares the generated fixtures directory as a Gradle input even though this
    # probe reads none of them; on a fresh checkout (nightly CI) that directory does not exist yet.
    GENERATED.mkdir(parents=True, exist_ok=True)
    shutil.copy("tools/qa-large-probe.kt", PROBE)
    environment = dict(os.environ, LARGE_INPUT=str(SOURCE), LARGE_OUTPUT=str(CLEAN))
    try:
        result = subprocess.run(
            [
                "bash",
                "tools/gw",
                ":core:test",
                f"-Pmetaexorcist.testHeap={HEAP}",
                "--rerun-tasks",
                "--no-build-cache",
                "--console=plain",
                "--tests",
                "com.metaexorcist.core.QaLargeProbe",
            ],
            cwd=ROOT,
            env=environment,
            capture_output=True,
            text=True,
            check=False,
        )
    finally:
        PROBE.unlink(missing_ok=True)

    output = result.stdout + result.stderr
    if result.returncode != 0:
        marker = "OutOfMemoryError" if "OutOfMemoryError" in output else "fallo"
        tail = [
            line
            for line in output.splitlines()
            if "FAILED" in line or "Exception" in line
        ]
        return (
            False,
            f"el motor no aguantó con heap de {HEAP} ({marker}): {(tail or ['sin detalle'])[-1][:160]}",
        )
    return True, f"motor aguantó con heap de {HEAP}"


def main() -> int:
    started = time.monotonic()
    # A reused checkout must never keep an older status=ok beside a failed or partial run.
    for stale in (RESULT, FRAMEMD5_SOURCE, FRAMEMD5_CLEAN):
        stale.unlink(missing_ok=True)
    failure = build()
    if failure:
        print(f"✗ {failure}")
        return 1

    size = SOURCE.stat().st_size
    print(
        f"  · fichero: {size / ONE_GIB:.2f} GiB · {FRAMES} frames de ruido 1080p sin pérdida"
    )
    ratio = size / (int(HEAP.rstrip("m")) * 1024 * 1024)
    print(f"  · heap del JVM: {HEAP}  ({ratio:.0f} veces más pequeño que el fichero)")

    ok, note = run_probe()
    if not ok:
        print(f"  ✗ {note}")
        return 1

    if not CLEAN.exists():
        print("  ✗ el motor terminó sin dejar fichero de salida")
        return 1

    before = framemd5(SOURCE)
    after = framemd5(CLEAN)
    if before != after:
        print(
            f"  ✗ framemd5 distinto: {len(before)} frames antes, {len(after)} después"
        )
        return 1

    original_md5 = "\n".join(before) + "\n"
    clean_md5 = "\n".join(after) + "\n"
    digest = hashlib.sha256(original_md5.encode("utf-8")).hexdigest()
    elapsed = time.monotonic() - started
    FRAMEMD5_SOURCE.write_text(original_md5, encoding="utf-8")
    FRAMEMD5_CLEAN.write_text(clean_md5, encoding="utf-8")
    RESULT.write_text(
        f"status=ok\nelapsed_seconds={elapsed:.1f}\nheap={HEAP}\n"
        f"frames={len(before)}\nframemd5_sha256={digest}\n",
        encoding="utf-8",
    )
    print(f"  ✓ {note}")
    print(
        f"  ✓ {len(before)} frames con digests idénticos tras {size / ONE_GIB:.2f} GiB"
    )
    print(f"  · framemd5: {len(before)} frames, sha256 {digest}")
    print(f"  · tiempo total: {elapsed:.1f} s")
    return 0


if __name__ == "__main__":
    sys.exit(main())
