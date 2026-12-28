# Changelog

Format based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
Versioning follows [SemVer](https://semver.org/).

The project is on `0.x`: **any change may break the output format** before `1.0.0`.

## [Unreleased]

### Added
- The `:app` Android module — builds, declares **zero** runtime permissions, Auto Backup disabled,
  and is compiled by the CI image.
- The Android screen and flow: SAF picker, one confirmation modal per batch, copy mode
  (`-cleaned`) and replacement mode (skips non-writable files and reports why), persistent
  recovery notices, and a persistent copy-mode modal-skip preference.
- HEIC/HEIF (`ISO-1.7`): removes the `Exif` and XMP items from `meta`, zeroes their bytes in
  `mdat`/`idat`, and pads `meta` with a same-length `free` box in both reading routes.
- Telemetry-track excision (`TELEM`): a telemetry `trak` (`gpmd`, `djmd`, `mett`, `subt`) becomes a
  zeroed `free` box and its samples in `mdat` are zeroed.
- GPS-bearing SEI payloads inside `mdat` are now neutralized in place with the same length in both
  reading routes (message type/size fields and emulation prevention stay intact); `pic_timing` and
  every other SEI message stay byte for byte, and sample sizes plus `stco`/`co64` stay identical.
  SEI discovery covers all retained AVC/HEVC visual entries and each chunk's active description;
  external data references are refused.
- The **seekable** reading route, next to the streaming one: both produce the same bytes, and the
  seekable one finds the `moov` without reading the media.
- The JPEG engine: it strips the Exif and XMP blocks, keeps the orientation, and copies the picture
  through byte for byte.
- QA layers that are **gates**, not meters: the image gate (`qa-image`), the differential oracle
  (`qa-oracle`), the permissions gate (`qa-manifest`), the SEI zero floor (`qa-sei`) and the
  acceptance matrix (`qa-acceptance`).
- Property-based tests over the parsers (`jqwik`): no random input escapes the module's own
  vocabulary of failures.
- The Android SDK inside the QA image, so the gate builds the app outside the maintainer's machine.
- The `just sdk` recipe: it installs **on the host** the same SDK the QA image installs — the same
  zip, the same pinned SHA256 and the same packages — so a clean machine reaches `assembleDebug`
  with one command, without a prompt.
- ODD feature documents for the ISO-BMFF engine (`odd/tasks/iso-bmff-engine.md`) and the
  verification tooling (`odd/tasks/f5-verification-tooling.md`).
- The engineering decision log (`investigation.md`).
- `UNLICENSE` (The Unlicense), `.editorconfig` (4 spaces), `.gitattributes`, `.gitignore`.
- `SECURITY.md` with the reporting policy and the severities.

### Changed
- Pre-release S4 deferred: the public API surface is reduced to what `:app`/`:core` consume, the
  ISO-BMFF/HEIF streaming pass shares its spool logic (fixing HEIF `writtenBytes` bookkeeping),
  parser allocations/copies are trimmed, the app ViewModel logic is split into pure JVM runners
  with tests, `:app` detekt/ktlint and a combined fresh CI coverage recipe are wired, and the test
  fixture helper and transient HEIC probe are shared instead of duplicated.
- The Android SDK Command-line Tools pin moved from 22.0 (build 15859902) to 24.0 (build 17093898);
  the installer upgrades an old command-line-tools revision, isolates the Android CLI download
  inside the SDK work directory, and the doctor reads the revision from `source.properties`.
- The coverage floor is enforced by the build (`koverVerify`), not by a script that scrapes an HTML
  report; the measured numbers moved because the tool changed, and the floor did not.
- The lint runs with type resolution, so rules that need types can fire at all.

### Fixed
- Top-level `meta`/`udta`/`uuid` boxes and any `uuid` (XMP) inside `moov` are now replaced by a
  same-length zeroed `free` box instead of being copied through while the app reported clean.
- HEIC XMP content types with parameters (for example `application/rdf+xml; charset=utf-8`) are
  recognized; an unrecognized `mime` item is refused instead of reported clean.
- `JpegSanitizer` handles 1-byte reads and caps the header at 8 MiB; ISO-BMFF/HEIC containers
  materialized in memory are capped at 16 MiB and refuse with a domain error.
- `just test-fresh`/CI now run `:app:testDebugUnitTest`, `ci-gate` runs `test-sdk`, `test-one`
  finds `:app` tests, and `just clean` removes `app/build`.
- `just qa-acceptance` defers criterion 8 (1 GiB) to `just qa-large` unless `--include-large` is
  passed, matching the nightly/manual workflow contract; criterion 3 (`stsz` coherence plus
  playback) is now measured and PASS after the same-length SEI zeroing.
- The fixture generator fails when a derived fixture (or `python3`) is missing instead of warning
  and exiting 0.
- CodeRabbit review fixes: JPEG header reads stay within the byte budget and retain three trailing
  bytes across chunk boundaries, sniff and replacement I/O failures map to domain errors, seekable
  metadata replacement refuses a stale trailing span, backup-policy files are `:core:test` inputs,
  and `just test-one` matches the class name boundary.

- Pre-release P2 batch 2: copy mode keeps staging → copy (a failed clean never leaves a partial
  destination) and checks cancellation before the provider write, with the transaction extracted
  to the testable `CopyFile`; property tests cover `sanitizeFile` and HEIC/MP4-branded structured
  inputs; `acceptance.py` distinguishes unproven Gradle failures from test failures.
- Pre-release P2 batch: a legal `moov` with 64-bit `largesize` keeps that form instead of being
  refused as malformed (a genuinely oversized one still fails with the real reason), provider and
  permission failures are domain failures again without bug logging, a failed staging cleanup is
  suppressed on the exception that escapes, the dead `UnsupportedMediaException` and the
  unused `androidx-core-ktx` catalog entry are gone, app failure translation is consolidated, CI
  actions are pinned by SHA, the Gradle wrapper checksum is set, and the justfile keeps failure
  diagnostics and quotes paths with spaces.

- Gate script unit tests (`tools/test_gate_scripts.py`: `qa-manifest`, `acceptance` classification,
  `coverage` totals) run inside `qa-tools`; `TableReader.u32` reads bytes directly without a
  per-field array copy (allocation change, not benchmarked).

### Decided
- `minSdk = 29` — a single write path, zero runtime permissions.
- Staged distribution: GitHub Releases + Obtainium during `0.x`, F-Droid at `1.0`.
- No FFmpeg, no NDK, no native dependencies.
- The SEI surgery inside `mdat` is **wired** with same-length neutralization since #112
  (superseding the 2026-12-09 decision to declare it as a bounded hole): sample tables and offsets
  do not change, and `qa-sei` is a floor of zero.

## [0.0.0] — unpublished

Initial development snapshot, never released.

[Unreleased]: https://github.com/Kat404/MetaExorcist/compare/v0.0.0...HEAD
