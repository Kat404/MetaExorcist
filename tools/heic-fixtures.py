#!/usr/bin/env python3
"""Generate the real HEIC fixture used by the ISO-1.7 tests.

The fixture is produced with libheif's `heif-enc` from a bitexact PNG, then
given Exif (camera identity and GPS) and XMP `dc:Description` with exiftool.
Everything is verified before the file lands in the generated directory:
exiftool must read the fields back, heif-info must see the `pict` handler and
the `Exif`/`mime` items, and heif-dec must still decode the image.

Provenance rule for real camera files: tools/FIXTURES.md. By default, synthetic.
"""

from __future__ import annotations

import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import NoReturn

LATITUDE = "19.0760"
LONGITUDE = "99.4172"
STAMP = "2024:01:02 03:04:05"
XMP_DESCRIPTION = "Fixture XMP description for HEIC metadata removal"
MAKE = "MetaExorcist"
MODEL = "FixtureCam X1"
SOFTWARE = "generate-fixtures.sh"
FILENAME = "heic-metadata.heic"


def fail(message: str) -> NoReturn:
    raise SystemExit(f"[FAIL] {message}")


def resolve_tool(name: str, candidates: tuple[str, ...] = ()) -> str:
    found = shutil.which(name)
    if found:
        return found
    for candidate in candidates:
        if Path(candidate).is_file() and os.access(candidate, os.X_OK):
            return candidate
    fail(
        f"{name} not found on PATH or at {', '.join(candidates) or 'the expected locations'}"
    )


def resolve_exiftool() -> str:
    return resolve_tool(
        "exiftool",
        (
            "/usr/bin/vendor_perl/exiftool",
            "/usr/bin/exiftool",
            "/usr/local/bin/exiftool",
        ),
    )


def run(command: list[str]) -> subprocess.CompletedProcess[str]:
    proc = subprocess.run(command, capture_output=True, text=True, check=False)
    if proc.returncode != 0:
        detail = proc.stderr.strip() or proc.stdout.strip() or "no output"
        fail(f"{' '.join(command)} exited {proc.returncode}: {detail}")
    return proc


def read_tag(exiftool: str, tag: str, path: Path) -> str:
    proc = run([exiftool, "-s3", "-n", f"-{tag}", str(path)])
    return proc.stdout.strip()


def verify_metadata(exiftool: str, path: Path) -> None:
    checks = {
        "FileType": "HEIC",
        "Make": MAKE,
        "Model": MODEL,
        "Orientation": "6",
        "XMP-dc:Description": XMP_DESCRIPTION,
    }
    for tag, expected in checks.items():
        actual = read_tag(exiftool, tag, path)
        if actual != expected:
            fail(f"{FILENAME}: exiftool {tag} expected {expected!r}, got {actual!r}")

    try:
        latitude = float(read_tag(exiftool, "GPSLatitude", path))
        longitude = float(read_tag(exiftool, "GPSLongitude", path))
    except ValueError as error:
        fail(f"{FILENAME}: exiftool returned non-numeric GPS coordinates: {error}")
    if (
        abs(latitude - float(LATITUDE)) > 1e-4
        or abs(longitude + float(LONGITUDE)) > 1e-4
    ):
        fail(
            f"{FILENAME}: GPS expected {LATITUDE},-{LONGITUDE}, got {latitude},{longitude}"
        )


def verify_heif(heif_info: str, heif_dec: str, path: Path, workdir: Path) -> None:
    info = run([heif_info, "-d", str(path)]).stdout
    for marker in (
        "handler_type: pict",
        "item_type: hvc1",
        "item_type: Exif",
        "content_type: application/rdf+xml",
        "image width: 160",
        "image height: 120",
    ):
        if marker not in info:
            fail(f"{FILENAME}: heif-info does not report {marker!r}")

    decoded = workdir / "decoded.y4m"
    run([heif_dec, "-q", "50", "-o", str(decoded), str(path)])
    if not decoded.is_file() or decoded.stat().st_size == 0:
        fail(f"{FILENAME}: heif-dec did not produce a decoded image")


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    out_dir = Path(sys.argv[1])
    out_dir.mkdir(parents=True, exist_ok=True)
    output = out_dir / FILENAME

    ffmpeg = resolve_tool("ffmpeg")
    exiftool = resolve_exiftool()
    heif_enc = resolve_tool("heif-enc")
    heif_info = resolve_tool("heif-info")
    heif_dec = resolve_tool("heif-dec")

    with tempfile.TemporaryDirectory(prefix="metaexorcist-heic-") as temporary:
        workdir = Path(temporary)
        source_png = workdir / "source.png"
        candidate = workdir / FILENAME

        run(
            [
                ffmpeg,
                "-hide_banner",
                "-loglevel",
                "error",
                "-y",
                "-f",
                "lavfi",
                "-i",
                "testsrc=size=160x120:rate=1:duration=1",
                "-frames:v",
                "1",
                "-fflags",
                "+bitexact",
                "-flags:v",
                "+bitexact",
                "-bitexact",
                "-map_metadata",
                "-1",
                str(source_png),
            ]
        )
        run([heif_enc, "-q", "50", "-o", str(candidate), str(source_png)])
        run(
            [
                exiftool,
                "-overwrite_original",
                "-q",
                f"-Make={MAKE}",
                f"-Model={MODEL}",
                f"-Software={SOFTWARE}",
                f"-DateTimeOriginal={STAMP}",
                "-Orientation#=6",
                f"-GPSLatitude={LATITUDE}",
                "-GPSLatitudeRef=N",
                f"-GPSLongitude={LONGITUDE}",
                "-GPSLongitudeRef=W",
                "-GPSAltitude=2240",
                "-GPSAltitudeRef=0",
                "-GPSTimeStamp=03:04:05",
                "-GPSDateStamp=2024:01:02",
                "-GPSMapDatum=WGS-84",
                f"-XMP-dc:Description={XMP_DESCRIPTION}",
                str(candidate),
            ]
        )

        verify_metadata(exiftool, candidate)
        verify_heif(heif_info, heif_dec, candidate, workdir)
        output.write_bytes(candidate.read_bytes())

    print(
        f"  ✓ {FILENAME}: {output.stat().st_size} bytes, Exif GPS + XMP, "
        "heif-info pict/Exif/mime, heif-dec decodes 160x120"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
