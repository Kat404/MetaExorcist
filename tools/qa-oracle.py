#!/usr/bin/env python3
"""Differential QA oracle: what did the sanitizer miss?

Two comparison modes answer the question from different sides:

* `mat2 -s` (MP4 fixtures) — the field list of another anonymiser, intersected with ours so the
  verdict is the residue the original had and we still keep.
* `exiftool -ee -G1 -a -s -u` (embedded pass, every `orig-`/`clean-` pair) — the fields exiftool
  only reports when it extracts embedded carriers (Motion Photo trailers, timed-metadata tracks,
  gain maps, MPF secondary images). mat2 calls exiftool without `-ee`, and its default mode
  re-encodes JPEG and remuxes MP4, so a clean mat2 diff alone is not proof.

The gate prints which modes ran and fails when the embedded pass cannot run. The drift guard
(`--drift-guard`) classifies every field mat2 reports and every field that appears only under
`-ee`, so neither a rename nor a new carrier can slip through unclassified.
"""

from __future__ import annotations

import argparse
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

# Format-mandated or system fields that identify nobody: filtered out of the residue verdict.
# Kept byte-for-byte identical to the previous justfile list so existing failures still fail.
MAT2_STRUCTURAL = frozenset(
    {
        "MajorBrand",
        "MinorVersion",
        "CompatibleBrands",
        "TimeScale",
        "TrackID",
        "TrackLayer",
        "NextTrackID",
        "PixelAspectRatio",
        "Rotation",
        "AverageBitrate",
        "BufferSize",
        "GraphicsMode",
        "PreferredRate",
        "MediaDataOffset",
        "MediaDataSize",
        "MediaHeaderVersion",
        "MovieHeaderVersion",
        "TrackHeaderVersion",
        "HandlerType",
        "Warning",
        "CompressorID",
        "ColorPrimaries",
        "ColorProfiles",
        "FontTable",
        "MatrixCoefficients",
        "OtherFormat",
        "TransferCharacteristics",
        "VideoFullRangeFlag",
        "MaxBitrate",
        "Width",
        "Height",
        "nb_streams",
    }
)

# Fields mat2 reports that the sanitizer is expected to have removed: classified by the drift
# guard, never filtered out of the residue (a survivor is still a finding).
MAT2_EXPECTED = frozenset(
    {
        "Make",
        "Model",
        "CreationDate",
        "ModifyDate",
        "Title",
        "Comment",
        "HandlerDescription",
        "HandlerVendorID",
        "CompressorName",
        "Producer",
        "Artist",
        "Copyright",
        "EncodedBy",
        "Software",
        "Author",
        "Album",
        "Track",
        "Disc",
        "ContentCreateDate",
        "QuickTime",
        "UserData",
        "MetaFormat",
    }
)

# exiftool -ee output carries the format's structure and container booleans alongside metadata.
# Only tags that identify nobody belong here; dates are handled by dropping all-zero stamps so a
# surviving non-zero date is still residue.
EXIFTOOL_STRUCTURAL = frozenset(
    {
        # container and sample tables
        "AVCConfiguration",
        "AverageBitrate",
        "AvgBitrate",
        "BitDepth",
        "BufferSize",
        "ChunkOffset",
        "CompactSampleSizes",
        "CompatibleBrands",
        "CompositionTimeToSample",
        "CompressorID",
        "CurrentTime",
        "Duration",
        "FontTable",
        "Free",
        "GraphicsMode",
        "HandlerType",
        "ImageHeight",
        "ImageSize",
        "ImageWidth",
        "MajorBrand",
        "MatrixStructure",
        "MaxBitrate",
        "MediaData",
        "MediaDataOffset",
        "MediaDataSize",
        "MediaDuration",
        "MediaHeaderVersion",
        "MediaLanguageCode",
        "MediaTimeScale",
        "Megapixels",
        "MinorVersion",
        "MovieHeaderVersion",
        "NextTrackID",
        "NullMediaHeader",
        "OpColor",
        "OtherFormat",
        "PixelAspectRatio",
        "PosterTime",
        "PreferredRate",
        "PreferredVolume",
        "PreviewDuration",
        "PreviewTime",
        "Rotation",
        "SampleDuration",
        "SampleSizes",
        "SampleTime",
        "SampleToChunk",
        "SelectionDuration",
        "SelectionTime",
        "SourceImageHeight",
        "SourceImageWidth",
        "SyncSampleTable",
        "Text",
        "TimeScale",
        "TimeToSampleTable",
        "TrackDuration",
        "TrackHeaderVersion",
        "TrackID",
        "TrackLayer",
        "TrackVolume",
        "Unknown_btrt",
        "Unknown_edts",
        "VideoFrameRate",
        "XResolution",
        "YResolution",
        # exiftool / filesystem noise
        "Directory",
        "ExifToolVersion",
        "FileAccessDate",
        "FileCreateDate",
        "FileInodeChangeDate",
        "FileModifyDate",
        "FileName",
        "FilePermissions",
        "FileSize",
        "FileType",
        "FileTypeExtension",
        "MIMEType",
        "Warning",
        # JPEG structure and the preserved orientation
        "BitsPerSample",
        "ColorComponents",
        "EncodingProcess",
        "ExifByteOrder",
        "JFIFVersion",
        "Orientation",
        "ResolutionUnit",
        "YCbCrSubSampling",
        # HEIC/HEVC structure
        "AverageFrameRate",
        "BitDepthChroma",
        "BitDepthLuma",
        "ChromaFormat",
        "ColorPrimaries",
        "ColorProfiles",
        "ConstantFrameRate",
        "ConstraintIndicatorFlags",
        "GenProfileCompatibilityFlags",
        "GeneralLevelIDC",
        "GeneralProfileIDC",
        "GeneralProfileSpace",
        "GeneralTierFlag",
        "HEVCConfigurationVersion",
        "ImagePixelDepth",
        "ImageSpatialExtent",
        "MatrixCoefficients",
        "MinSpatialSegmentationIDC",
        "NumTemporalLayers",
        "ParallelismType",
        "PrimaryItemReference",
        "TemporalIDNested",
        "TransferCharacteristics",
        "VideoFullRangeFlag",
    }
)

# Fields that only show up with `-ee`: embedded carriers and subtitle text that must be classified.
EMBEDDED_ONLY_EXPECTED = frozenset(
    {"EmbeddedVideo", "SampleDuration", "SampleTime", "Text"}
)

EXIFTOOL_LINE = re.compile(r"^\[[^\]]+\]\s+(\S+)\s*:\s?(.*)$")
MAT2_LINE = re.compile(r"^\s+([A-Za-z]+)")
ZERO_TIMESTAMP = re.compile(r"^0000:00:00 00:00:00Z?$")


def resolve_exiftool() -> str | None:
    override = os.environ.get("EXIFTOOL")
    if override is not None:
        return (
            override
            if os.access(override, os.X_OK) and Path(override).is_file()
            else None
        )
    found = shutil.which("exiftool")
    if found:
        return found
    for candidate in (
        "/usr/bin/vendor_perl/exiftool",
        "/usr/bin/exiftool",
        "/usr/local/bin/exiftool",
    ):
        if os.access(candidate, os.X_OK):
            return candidate
    return None


def parse_exiftool_entries(output: str) -> list[tuple[str, str]]:
    entries: list[tuple[str, str]] = []
    for line in output.splitlines():
        match = EXIFTOOL_LINE.match(line)
        if match:
            entries.append((match.group(1), match.group(2).strip()))
    return entries


def exiftool_fields_from_output(output: str) -> set[str]:
    # An empty tag value (a zeroed `free` box, an empty HandlerDescription) identifies nobody.
    return {
        tag
        for tag, value in parse_exiftool_entries(output)
        if value and not ZERO_TIMESTAMP.match(value)
    }


def exiftool_fields(path: Path, exiftool: str, *, embedded: bool) -> set[str]:
    command = [exiftool]
    if embedded:
        command.append("-ee")
    command.extend(["-G1", "-a", "-s", "-u", str(path)])
    proc = subprocess.run(command, capture_output=True, text=True, check=False)
    if proc.returncode != 0:
        detail = proc.stderr.strip() or proc.stdout.strip()
        raise RuntimeError(f"exiftool failed on {path.name}: {detail}")
    return exiftool_fields_from_output(proc.stdout)


def mat2_fields(path: Path, mat2: str = "mat2") -> set[str]:
    proc = subprocess.run(
        [mat2, "-s", str(path)], capture_output=True, text=True, check=False
    )
    fields: set[str] = set()
    for line in proc.stdout.splitlines():
        match = MAT2_LINE.match(line)
        if match:
            fields.add(match.group(1))
    return fields


def mat2_residue(before: set[str], after: set[str]) -> list[str]:
    return sorted(field for field in before & after if field not in MAT2_STRUCTURAL)


def embedded_residue(orig_fields: set[str], clean_fields: set[str]) -> list[str]:
    return sorted(
        field
        for field in orig_fields & clean_fields
        if field not in EXIFTOOL_STRUCTURAL
    )


def classify_embedded_only(fields: set[str]) -> list[str]:
    return sorted(field for field in fields if field not in EMBEDDED_ONLY_EXPECTED)


def _pairs(qa_dir: Path) -> list[tuple[Path, Path]]:
    pairs: list[tuple[Path, Path]] = []
    for clean in sorted(qa_dir.glob("clean-*")):
        orig = qa_dir / ("orig-" + clean.name[len("clean-") :])
        if orig.is_file():
            pairs.append((orig, clean))
    return pairs


def run_gate(qa_dir: Path, exiftool: str | None, mat2: str = "mat2") -> int:
    print("comparison modes: mat2 -s (mp4) + exiftool -ee (embedded)")
    if exiftool is None:
        print("  ✗ exiftool is missing: the embedded pass cannot run", file=sys.stderr)
        return 1

    pairs = _pairs(qa_dir)
    if not pairs:
        print(
            f"  ✗ no files compared in {qa_dir}: the oracle would pass over nothing",
            file=sys.stderr,
        )
        return 1

    failed = False
    embedded_checked = 0
    for orig, clean in pairs:
        name = clean.name[len("clean-") :]
        parts: list[str] = []
        file_failed = False

        mat2_part = "n/a"
        if clean.suffix == ".mp4":
            try:
                left = mat2_residue(mat2_fields(orig, mat2), mat2_fields(clean, mat2))
                if left:
                    mat2_part = f"still exposes: {' '.join(left)}"
                    file_failed = True
                else:
                    mat2_part = "clean"
            except OSError as failure:
                mat2_part = f"could not run: {failure}"
                file_failed = True
        parts.append(f"[mat2 -s: {mat2_part}]")

        try:
            ee_orig = exiftool_fields(orig, exiftool, embedded=True)
            ee_clean = exiftool_fields(clean, exiftool, embedded=True)
            embedded_checked += 1
            left = embedded_residue(ee_orig, ee_clean)
            if left:
                embedded_part = f"still exposes: {' '.join(left)}"
                file_failed = True
            else:
                embedded_part = "clean"
        except (OSError, RuntimeError) as failure:
            embedded_part = f"could not run: {failure}"
            file_failed = True
        parts.append(f"[exiftool -ee: {embedded_part}]")

        if file_failed:
            failed = True
            print(f"  ✗ {name:<28} {' '.join(parts)}")
        else:
            print(f"  ✓ {name:<28} {' '.join(parts)}")

    if embedded_checked == 0:
        print("  ✗ the embedded pass did not run on any file", file=sys.stderr)
        failed = True

    return 1 if failed else 0


def drift_guard(qa_dir: Path, exiftool: str | None, mat2: str = "mat2") -> int:
    problems = 0
    for orig in sorted(qa_dir.glob("orig-*.mp4")):
        try:
            fields = mat2_fields(orig, mat2)
        except OSError as failure:
            print(f"  ✗ {orig.name} mat2 -s could not run: {failure}", file=sys.stderr)
            problems += 1
            continue
        rest = sorted(
            field
            for field in fields
            if field not in MAT2_STRUCTURAL and field not in MAT2_EXPECTED
        )
        if rest:
            print(f"  ✗ {orig.name:<24} fields not classified: {' '.join(rest)}")
            problems += 1
        else:
            print(f"  ✓ {orig.name:<24} inventario clasificado")

    if exiftool is None:
        print(
            "  ✗ exiftool is missing: the embedded field inventory cannot run",
            file=sys.stderr,
        )
        return 1

    embedded_files = 0
    for orig in sorted(qa_dir.glob("orig-*")):
        try:
            plain = exiftool_fields(orig, exiftool, embedded=False)
            embedded = exiftool_fields(orig, exiftool, embedded=True)
        except (OSError, RuntimeError) as failure:
            print(f"  ✗ {orig.name} exiftool could not run: {failure}", file=sys.stderr)
            problems += 1
            continue
        ee_only = embedded - plain
        unclassified = classify_embedded_only(ee_only)
        embedded_files += 1
        if unclassified:
            print(
                f"  ✗ {orig.name:<24} embedded-only fields not classified: {' '.join(unclassified)}"
            )
            problems += 1
        else:
            detail = f" (ee-only: {', '.join(sorted(ee_only))})" if ee_only else ""
            print(f"  ✓ {orig.name:<24} embedded inventory classified{detail}")

    if embedded_files == 0:
        print(
            f"  ✗ no files inspected in {qa_dir}: the drift guard would pass over nothing",
            file=sys.stderr,
        )
        return 1

    if problems:
        print()
        print(
            "  Classify those fields in tools/qa-oracle.py (structural or expected) or in the sanitizer."
        )
        print(
            "  Without that the gate can leak residue or block noise without saying so."
        )
        return 1
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--drift-guard", action="store_true")
    parser.add_argument("qa_dir", type=Path)
    args = parser.parse_args(argv)
    exiftool = resolve_exiftool()
    if args.drift_guard:
        return drift_guard(args.qa_dir, exiftool)
    return run_gate(args.qa_dir, exiftool)


if __name__ == "__main__":
    sys.exit(main())
