# MetaExorcist

![CI](https://github.com/Kat404/MetaExorcist/actions/workflows/ci.yml/badge.svg)
[![License](https://img.shields.io/badge/license-The%20Unlicense-blue.svg)](UNLICENSE)

Metadata anonymization tool for Android video and photos. It reads an MP4, a MOV, a 3GP, a JPEG or a
HEIC, strips everything that says where and when it was recorded, and leaves the media intact byte
for byte.

The Android app builds and runs: it picks files through the Storage Access Framework, shows one
confirmation modal per batch, cleans into copies (`-cleaned`) or replaces the chosen files, and
reports recovery notices after an interrupted run — with **zero** runtime permissions and Auto
Backup disabled. The engine underneath it is measured and verified; real-device SAF verification is
tracked in issue #21.

## What it does today

The engine works with the ISO-BMFF format (MP4, MOV, 3GP) and removes from its `moov`:

| What it removes | Where it lives |
|---|---|
| GPS | the `meta` box, with its `©xyz` tree |
| Recording device and software | the track's metadata |
| Capture and modification timestamps | the container's and the track's dates |
| The whole `meta` and `udta` boxes | by construction: nothing that is not video survives |
| Top-level `meta`/`udta`/`uuid` and any `uuid` (XMP) inside `moov` | replaced by a same-length zeroed `free` box, so every later offset stays where it was |
| Telemetry tracks (`gpmd`, `djmd`, `mett`, `subt` handler) | the `trak` becomes a zeroed `free` box and its samples in `mdat` are zeroed |

And it does it without touching the frames: `mdat` is copied byte for byte except the telemetry
sample ranges, which are zeroed, and the offset tables (`stco`/`co64`) stay identical to the
original's. The video that comes out plays the same as the one that went in — that is not a promise,
`framemd5` checks it on every gate run.

For photographs it takes the other half of the route: the Exif `APP1` block goes, the XMP `APP1`
and its extended form go, and in place of the Exif block a fresh one comes back carrying nothing
but the orientation tag — the tag that says which way up the picture is, without which every
viewer outside this tool shows it sideways. The picture itself, from the `SOS` onward, is byte for
byte the same file.

For HEIC/HEIF photos it removes the `Exif` item and the XMP `mime` item (`content_type`
`application/rdf+xml`, parameters and case ignored; an unrecognized `mime` item is refused rather
than reported clean) from the `meta` box: their entries leave `iinf`, `iloc` and `iref`, their
bytes are zeroed in `mdat` or `idat`, and `meta` is padded with a `free` box so the file size and
every image item offset stay exactly where they were. The encoded image items are copied byte for
byte; the photo is not re-encoded.

What it **does not** touch, and why that is right: the frames, the audio track and the rest of the
media stream — except telemetry tracks (`gpmd`, `djmd`, `mett` and `subt`-handler subtitle tracks,
which drones use for GPS), whose description and samples are zeroed. MetaExorcist removes identity,
it does not re-encode.

## What it does NOT do yet

- **Comments and the other `APPn` blocks of a JPEG.** `COM`, `APP13` and `APP2` are carried through
  untouched. The engine removes the blocks a photograph's identity actually travels in, and it does
  not claim to have swept the format.
- **GPS inside an SEI NAL in `mdat`.** A declared gap with a floor under it: `just qa-sei` measures
  it file by file and **fails if the gap grows** — the output may never carry more GPS than the
  input did. The gap is not hidden; it is bounded.
- **No CLI, no installer, and no in-app before/after metadata report.** The tap-to-reveal report
  (decision F6 in `SECURITY.md`) is designed, not implemented. The full list of open work is in
  [`odd/tasks/`](odd/tasks/), which is the project's execution record.

These are open work and each one has its issue. The full list is in
[`odd/tasks/`](odd/tasks/), which is the project's execution record.

## What this tool does NOT touch

MetaExorcist cleans the metadata inside the media file it is given. Everything around that file is
left exactly as it was:

- **The output filename.** Copy mode writes `<original-stem>-cleaned`, so a name like
  `IMG_20240713_142233` still carries the capture date, time and sequence. The suffix is kept because
  the copy must stay recognisable and unique in the folder; the filename itself is not sanitized.
- **Sidecars.** `.xmp`, `.aae` edit adjustments, `.dop` and Google Takeout `.json` files (which can
  carry `geoData`, `geoDataExif` and `photoTakenTime`) are separate files and are not opened or
  changed.
- **The Live Photo pair.** The `.mov` or `.livp` companion is not touched, even when the still image
  is cleaned.
- **Filesystem mtimes.** The copy gets its own timestamps from the write; the original's mtime is not
  used to rewrite anything.
- **The MediaStore row.** The app works through the Storage Access Framework and does not edit the
  gallery database: `DATE_TAKEN` can survive, and although `LATITUDE`/`LONGITUDE` are deprecated and
  null since API 29, older MediaStore rows can still carry them.

## Real state

The eight acceptance criteria of the engine, measured by `just qa-acceptance`:

- **6 PASS · 0 FAIL · 2 NO PROBADO**

The two that are not proven in that matrix are declared, not disguised: the `stsz` coherence after
surgery inside `mdat` was deliberately dropped on 2026-12-09, and criterion 8 (1 GiB with a 64 MB
heap) runs in [`just qa-large`](.github/workflows/qa-large.yml) — the nightly/manual workflow — so
a pull request does not pay a gigabyte. **A criterion that is not proven here is declared debt, not
disguised green**: the matrix prints the reason next to it.

What is measured, and does not stay at the level of words:

| | Measure |
|---|---|
| Bounded memory | 1.06 GiB processed with a **64 MB** heap, with the 350 frames identical (`just qa-large`) |
| Coverage | Kover enforces at least 70 % of instructions per module; `just coverage` prints the current per-module figures |
| Suite | JVM suites of `:core`, `:data-iso` and `:app` unit tests run in `just test` (and in CI) |
| Fixtures | the ones the CI container generates and the host's are **the same bytes** |

The `:app` module — the Android app — **is in the tree since 2026-12-10**, and it builds: an APK
with **zero runtime permissions** (checked by a gate that fails the day a permission appears), Auto
Backup disabled, and the SAF screen: picker, per-batch confirmation, copy (`-cleaned`) and
replacement modes, recovery notices. Device-level SAF verification is still tracked in issue #21.

The blocker that kept the module out of the tree was measured to the last error and written in
[`odd/tasks/app-blocker.md`](odd/tasks/app-blocker.md), with the attempt matrix and the literal error
of each attempt. It was never the versions: **AGP 8.13.2 + Kotlin 2.4.21 + Gradle 9.5.1** work, as
long as the plugins are declared in the root `plugins { }` and applied in the module without a
version. The Gradle wrapper was not touched to force anything.

## Build and test

Everything goes through [`just`](https://github.com/casey/just). The real list of recipes is
`just --list`; `just --help` explains each one.

```sh
just doctor        # check the toolchain and warn about what is missing
just fixtures      # generate the synthetic fixtures (costs real time: ffmpeg, exiftool and heif-enc for real)
just test          # JVM suites of :core, :data-iso and :app unit tests — :app needs the Android SDK
just qa            # the full gate: suite, media intact, differential oracle, image gate, SEI floor, permissions gate, build
```

The full gate **inside the QA image**, from a clean clone, which is how CI runs it:

```sh
just ci-fresh      # container, fixtures generated inside, the host is not touched
```

And the lint, which runs detekt and ktlint over the two modules:

```sh
just check         # :core:check and :data-iso:check
just lint          # detekt and ktlint, with the JDK the analysis accepts
```

`just test` requires the generated fixtures (`fixtures-check` fails loudly if they are missing);
without them the suite goes red for a reason that has nothing to do with the code. Run
`just fixtures` once if the checkout is fresh.

## Toolchain

| Tool | Version | For what |
|---|---|---|
| JDK | 21 | compile and run Gradle |
| Gradle | 9.5.1 (wrapper) | build |
| Kotlin | 2.4.21 | the engine and the facade |
| ffmpeg | 9.1 | generate the fixtures and measure playback |
| exiftool | 13.68 | the metadata oracle |
| libheif | 1.23.7 | `heif-enc`/`heif-info`/`heif-dec`: generate and verify the real HEIC fixture |
| mat2 | 0.15 | the differential oracle: field by field, against MetaExorcist |
| just | 1.59 | the recipes |
| podman | 6.x | the QA image |
| Android SDK | cmdline-tools 24.0, platform 36, build-tools 36.0.0 | build `:app`, its unit tests, and `just build`/`just qa` |

`exiftool` is not in this machine's `PATH`: it lives at `/usr/bin/vendor_perl/exiftool`. All Gradle
goes through `tools/gw`, which is the one place where the JDK requirement the analysis accepts
lives. The Android SDK is a local dependency of `:app` only: the `:core` and `:data-iso` suites run
without it, but `just test` includes `:app:testDebugUnitTest` and therefore needs it, as do
`just build` and `just qa`.

## How it is used, today

As the Android app (SAF picker → batch modal → copies or replacement, with recovery notices and
zero runtime permissions), or as a library. The library front door is a function and a file:

```kotlin
// from a Source to a Sink — the path Android's ContentResolver will take
val format = Sanitizer.sanitize(source, sink)

// or file to file, with atomic write: the destination does not appear until the
// whole file is written, and the temporary is removed if something fails
val format = Sanitizer.sanitizeFile(input, output)
```

`Sanitizer.sanitize` returns the family it handled and throws `SanitizationException` with four
closed cases: `UnsupportedFormat`, `FormatNotYetSupported`, `MalformedFile` and `ReadFailed`.
Nothing else escapes.

## License

[The Unlicense](UNLICENSE). Public domain: use it, change it, do not look at it.

## Contributing

There are open issues with the acceptance criteria and the RED/GREEN/PRESERVE guide for each one.
The flow for working on one — branch, commits, TDD, gate and where to leave the evidence — is in
[`AGENTS.md`](AGENTS.md), which is the log the project writes for its own agents.

## Security

[`SECURITY.md`](SECURITY.md). Metadata reports that survive sanitization are **critical** by
definition of the product, and the channel is *GitHub Security Advisories*, not a public issue.

## Internal documentation

- [`odd/tasks/`](odd/tasks/) — the execution record: what was decided, what was tested and what is
  left.
- [`investigation.md`](investigation.md) — the investigation with its corrections, including the
  ones that invalidated a conclusion.
- [`CHANGELOG.md`](CHANGELOG.md) — what changed, in the format of
  [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
