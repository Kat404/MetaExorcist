# Changelog

Format based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
Versioning follows [SemVer](https://semver.org/).

The project is on `0.x`: **any change may break the output format** before `1.0.0`.

## [Unreleased]

### Added
- The `:app` Android module — builds, declares **zero** runtime permissions, and is compiled by the
  CI image.
- The **seekable** reading route, next to the streaming one: both produce the same bytes, and the
  seekable one finds the `moov` without reading the media.
- The JPEG engine: it strips the Exif and XMP blocks, keeps the orientation, and copies the picture
  through byte for byte.
- QA layers that are **gates**, not meters: the image gate (`qa-image`), the differential oracle
  (`qa-oracle`), the permissions gate (`qa-manifest`), the SEI ceiling (`qa-sei`) and the acceptance
  matrix (`qa-acceptance`).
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
- The Android SDK Command-line Tools pin moved from 22.0 (build 15859902) to 24.0 (build 17093898);
  the installer upgrades an old command-line-tools revision, isolates the Android CLI download
  inside the SDK work directory, and the doctor reads the revision from `source.properties`.
- The coverage floor is enforced by the build (`koverVerify`), not by a script that scrapes an HTML
  report; the measured numbers moved because the tool changed, and the floor did not.
- The lint runs with type resolution, so rules that need types can fire at all.

### Decided
- `minSdk = 29` — a single write path, zero runtime permissions.
- Staged distribution: GitHub Releases + Obtainium during `0.x`, F-Droid at `1.0`.
- No FFmpeg, no NDK, no native dependencies.
- The SEI surgery inside `mdat` is **not** wired: the hole is declared and bounded by a gate instead.

## [0.0.0] — unpublished

No releases yet. The app module compiles, but there is no screen yet: SAF, the per-batch
confirmation and the two save modes are still open work.

[Unreleased]: https://github.com/Kat404/MetaExorcist/compare/v0.0.0...HEAD
[0.0.0]: https://github.com/Kat404/MetaExorcist/releases/tag/v0.0.0
