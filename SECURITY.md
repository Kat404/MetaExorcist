# Security Policy — MetaExorcist

## Scope

MetaExorcist processes media files that can carry sensitive personal data: GPS location, the device,
the moment of capture and the software that made it.

Privacy vulnerabilities have a higher severity than other kinds of software defect: a bug that leaks
metadata into logs, into a cache or into an intermediate file **is the main failure of the product**,
not a collateral bug.

## What to report

| Severity | Example | Response window |
|---|---|---|
| **Critical** | Metadata survives sanitization and is visible | 48 h |
| **Critical** | The app opens the network without permission, or declares `INTERNET` | 48 h |
| **High** | The app writes outside its sandbox, or leaves readable temporaries | 7 days |
| **High** | Loss or corruption of the original file | 7 days |
| Medium | An unsupported format is processed halfway without saying so | 30 days |
| Low | A visual or accessibility regression | 60 days |

A file that comes out of MetaExorcist **still** carrying GPS is a critical bug, even when the user
chose to share it. That is the product's contract, including GPS hidden inside an H.264/HEVC SEI
NAL in `mdat`: the GPS-bearing SEI payload is neutralized in place with the same length while the
message's type/size fields and framing stay valid, so sample sizes and chunk offsets stay identical.
AVC/HEVC sample entries are resolved from each chunk's active description; a missing configuration
or an actual external data reference is refused rather than reported clean.

## What is NOT accepted, by design

These are decisions on record, not bugs:

- **The engine never decrypts and never re-encodes.** The media payload is copied byte for byte, so
  an encrypted track stays encrypted and a file that only played because of its DRM still plays.
- **RAW (CR2/NEF/ARW) is refused.** The engine recognises JPEG and ISO base media; a RAW file is an
  unknown format, it is rejected by name, and nothing is written.
- **The streaming route spools only when it must.** It never rewinds; when `mdat` precedes `moov`
  (or `meta` in HEIC) it writes the unreplayable stretch to a temporary file in the JVM temp
  directory with owner-only POSIX permissions, deletes it in `finally`/`deleteOnExit`, and an abrupt
  process death can leave one for the OS temp cleanup (accepted limitation recorded in
  `odd/tasks/heic-iso-1-7.md`). The file door writes through a temporary file next to the
  destination, and that temporary is removed if the run fails.

## The gaps that are known, and are not decisions

- **DRM containers are not rejected yet.** The engine sanitizes the `moov` like any other file, and
  that removes the `udta` box — where some protections keep their parameters. A DRM-protected file
  may therefore stop playing after sanitization. **This is a known gap, not a decision**: it is
  tracked as one, and a file that stops playing is a reportable defect.
- **Real-device SAF behavior is still being verified.** The Android app has the SAF picker, the
  per-batch confirmation, the two save modes, recovery notices, zero runtime permissions and Auto
  Backup disabled; real-provider and device-level edge cases are tracked in issue #21.

## How to report

**GitHub Security Advisories** (the *Security* tab → *Report a vulnerability*), not a public issue.

That channel is still valid in a public repository, and it is the only one that is: a public issue
about a metadata leak *is* the leak, published. GitHub's private advisories give a private link you
can share with whoever needs to see it, without it existing for everyone else.

Include:

1. The file format and its size.
2. The MetaExorcist and Android versions.
3. **The exact bytes** that sanitization removed, if you can share them.
4. What you expected and what you got.

A report with the bytes of the leak is worth more than any description. If the fixture is synthetic
and you generated it with `tools/generate-fixtures.sh`, attach it to the report.

## In the app

Showing the metadata report **before and after** requires explicit user interaction (`tap-to-reveal`,
decision F6). Showing it by default would be a leak through the screenshot.
