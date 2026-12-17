# MetaExorcist

![CI](https://github.com/Kat404/MetaExorcist/actions/workflows/ci.yml/badge.svg)
[![License](https://img.shields.io/badge/license-The%20Unlicense-blue.svg)](UNLICENSE)

Metadata anonymization tool for Android video and photos. It reads an MP4, a MOV, a 3GP, a JPEG or a
HEIC, strips everything that says where and when it was recorded, and leaves the media intact byte
for byte.

**There is no app yet.** This is the engine and its front door, measured and verified, plus the
Android module that wraps them — which builds, and declares **zero** runtime permissions. What is
missing is the screen. That is explained below, without adornment.

## What it does today

The engine works with the ISO-BMFF format (MP4, MOV, 3GP) and removes from its `moov`:

| What it removes | Where it lives |
|---|---|
| GPS | the `meta` box, with its `©xyz` tree |
| Recording device and software | the track's metadata |
| Capture and modification timestamps | the container's and the track's dates |
| The whole `meta` and `udta` boxes | by construction: nothing that is not video survives |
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
`application/rdf+xml`) from the `meta` box: their entries leave `iinf`, `iloc` and `iref`, their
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
- **No screen, no CLI, no installer.** The Android module exists and builds — an APK with **zero
  runtime permissions**, checked by a gate that fails the day a permission appears — but the file
  picker, the per-batch confirmation and the two save modes are still open work. What there is, is a
  library with a front door (`Sanitizer.sanitize`) and its cold facade.

These three are open work and each one has its issue. The full list is in
[`odd/tasks/`](odd/tasks/), which is the project's execution record.

## Real state

The eight acceptance criteria of the engine, measured by `just qa-acceptance`:

- **7 PASS · 0 FAIL · 1 not proven**

The one that is not proven is the `stsz` coherence after surgery inside `mdat` — deliberately dropped
on 2026-12-09, with the cost measured. **A criterion that is not proven here is declared debt, not
disguised green**: the gate prints the reason next to it.

What is measured, and does not stay at the level of words:

| | Measure |
|---|---|
| Bounded memory | 1.06 GiB processed with a **64 MB** heap, with the 350 frames identical |
| Coverage | `:data-iso` 92 % instructions / 84 % branches · `:core` 88 % / 79 % |
| Suite | 249 tests, 0 failures |
| Fixtures | the ones the CI container generates and the host's are **the same bytes** |

The `:app` module — the Android app — **is in the tree since 2026-12-10**, and it builds: an APK
of 3.2 MB, with **zero runtime permissions**, and a gate that fails the day a permission appears. It
has **no screen yet**: the file picker, the per-batch confirmation and the two save modes are `A2`
to `A6`, and each has its own issue.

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
just test          # the JVM suite of :core and :data-iso — no Android SDK needed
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

`just fixtures` is a dependency of `just test`: without the fixtures, the suite goes red for a
reason that has nothing to do with the code.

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
| Android SDK | cmdline-tools 24.0, platform 36, build-tools 36.0.0 | build `:app` — and only `:app` |

`exiftool` is not in this machine's `PATH`: it lives at `/usr/bin/vendor_perl/exiftool`. All Gradle
goes through `tools/gw`, which is the one place where the JDK requirement the analysis accepts
lives. The Android SDK is a local dependency of `:app` only: `just test` and `just qa-fast` run
without it, but `just build` and `just qa` do not.

## How it is used, today

As a library. The front door is a function and a file:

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
