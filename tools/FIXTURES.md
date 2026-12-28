# Fixture provenance rule

The default is synthetic: the fixture scripts under `tools/` generate disposable files from
FFmpeg, libheif and exiftool, and `data-iso/src/test/resources/generated/` is gitignored.

A **real camera file** may be committed only when its provenance is recorded next to it (or in the
ODD document that introduces it):

1. **Who took it** — name or handle of the person who captured the file.
2. **Under what license it enters the repository** — a license that allows redistribution and
   derivative works (for example CC0-1.0, CC-BY-4.0 with attribution, MIT, BSD-2/3-Clause,
   Apache-2.0, or The Unlicense). "Found online" or "from a forum" is not a license.
3. **Any restriction** — attribution text, no-endorsement clauses, or a note that the device/brand
   cannot be named. If no license allows redistribution, do not commit the file; synthesize an
   equivalent fixture instead.

Third-party files (sample media from another project, a dataset, a fixture from a bug report) need
the same recorded provenance and a license compatible with redistribution.

This rule applies to every fixture script in `tools/` and to any media added under a test source
set. It does not apply to the generated synthetic fixtures, whose provenance is the script itself.
