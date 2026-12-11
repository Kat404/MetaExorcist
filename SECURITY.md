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
chose to share it. That is the product's contract.

## What is NOT accepted, by design

These are decisions on record, not bugs:

- **The engine never decrypts and never re-encodes.** The media payload is copied byte for byte, so
  an encrypted track stays encrypted and a file that only played because of its DRM still plays.
- **RAW (CR2/NEF/ARW) is refused.** The engine recognises JPEG and ISO base media; a RAW file is an
  unknown format, it is rejected by name, and nothing is written.
- **Non-seekable sources are processed by the streaming route**, which never rewinds and therefore
  never needs a temporary copy of the media. The file door writes through a temporary file next to the
  destination, and that temporary is removed if the run fails.

## The gaps that are known, and are not decisions

- **DRM containers are not rejected yet.** The engine sanitizes the `moov` like any other file, and
  that removes the `udta` box — where some protections keep their parameters. A DRM-protected file
  may therefore stop playing after sanitization. **This is a known gap, not a decision**: it is
  tracked as one, and a file that stops playing is a reportable defect.
- **There is no screen yet.** The Android module exists and declares zero runtime permissions, but
  the file picker and the save flow do not. Until they do, the app is not the product yet.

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
