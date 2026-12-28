# MetaExorcist — Metadata Anonymisation Toolkit (Android, FOSS, zero permissions)
# Kotlin/JVM ISO-BMFF engine in :data-iso, plus the Android app that will consume it.
# Run `just` (or `just help`) to list recipes.

# `-eu -o pipefail` matters more than usual here: several recipes pipe ffmpeg,
# ffprobe and `rg` into `head`, and without pipefail the SIGPIPE from `head`
# looks like success while the upstream tool died mid-check.
set shell := ["bash", "-eu", "-o", "pipefail", "-c"]

# Absolute on purpose. Gradle runs tests with the MODULE directory as the working
# directory, so a relative path here would land in data-iso/build/qa while the
# recipes that read it looked in the repo root. The two never met, and an empty
# directory was then reported by the QA layers as if it were a verdict.
export QA_DIR := justfile_directory() / "build" / "qa"

# Fixtures are gitignored (`.gitignore` line 43) and regenerable, but they are
# also the ONLY input the test suite has. Losing them turns every test red for a
# reason that has nothing to do with the code.
export FIXTURES := "data-iso/src/test/resources/generated"

# Structural mat2 fields the format mandates (brands, timescale, track ID, dimensions); shared by
# `qa-oracle` and `qa-oracle-fields` so a rename cannot drift between the two recipes.
export STRUCTURAL := "^(MajorBrand|MinorVersion|CompatibleBrands|TimeScale|TrackID|TrackLayer|NextTrackID|PixelAspectRatio|Rotation|AverageBitrate|BufferSize|GraphicsMode|PreferredRate|MediaDataOffset|MediaDataSize|MediaHeaderVersion|MovieHeaderVersion|TrackHeaderVersion|HandlerDescription|HandlerType|CompressorID|MaxBitrate|Width|Height|nb_streams)$"

# Show all available recipes
default:
    @just --list --unsorted

# ===== Estado =====

# Show where the ODD feature record says the project stands
#
# Both readers have to survive a plan that does not prefix its IDs with `ISO-`. The checklist matches
# any backticked ID starting with a capital, which reaches `ISO-1.1` and `N1` alike while still
# skipping the bold rows of the verification tables. And every "Próximo paso" section is labelled
# with the file it came from, because one awk pass walks all the documents at once and a stale
# paragraph in any of them used to read as the current plan.
[group('state')]
[doc('Print the checklist and the next step from the ODD feature record.')]
odd:
    @echo "── Checklist ──"
    @rg '^\| `(ISO-[0-9.]+|[A-Z]+[0-9]+|TELEM)`' odd/tasks/*.md
    @echo ""
    @echo "── Next step ──"
    @awk '/^## Próximo paso/{print "\n[" FILENAME "]"; f=1; next} /^## /{f=0} f' odd/tasks/*.md

# Codegraph index state. Read before trusting any symbol lookup
[group('state')]
[doc('Show Codegraph index state. Re-read the re-index warning if it names an older engine.')]
codegraph:
    @codegraph status 2>&1 | head -20

# ===== Entorno =====

# Verify the toolchain this project's QA depends on, and say what is missing
#
# The dependencies are not decorative. exiftool is not on PATH on this machine
# (it lives at /usr/bin/vendor_perl/exiftool), and `mat2 --check-dependencies`
# reports its optional Exiftool and Ffmpeg backends. A QA layer whose oracle is
# silently missing still answers — it just answers about much less than it looks
# like it does, which is worse than not answering at all.
[group('environment')]
[doc('Verify the toolchain and every external QA oracle. Exits non-zero on a missing hard dependency.')]
doctor:
    @fail=0; \
    ok() { printf '  ✓ %-10s %s\n' "$1" "$2"; }; \
    missing() { printf '  ✗ %-10s MISSING — %s\n' "$1" "$2"; fail=1; }; \
    note() { printf '  · %-10s %s\n' "$1" "$2"; }; \
    echo "── JDK y Gradle ──"; \
    if command -v java >/dev/null; then ok java "$(java -version 2>&1 | head -1)"; else missing java "install jdk21-openjdk"; fi; \
    if [ -x ./gradlew ]; then ok gradlew "wrapper present"; else missing gradlew "./gradlew is missing"; fi; \
    echo "── Generators and oracles ──"; \
    if command -v ffmpeg >/dev/null; then ok ffmpeg "$(ffmpeg -version 2>&1 | head -1)"; else missing ffmpeg "generate-fixtures.sh and qa-playback need it"; fi; \
    if command -v ffprobe >/dev/null; then ok ffprobe "present"; else missing ffprobe "qa-playback needs it"; fi; \
    if command -v heif-enc >/dev/null; then ok heif-enc "$(heif-enc --version | head -1)"; else missing heif-enc "generate-fixtures.sh needs libheif"; fi; \
    if command -v heif-info >/dev/null; then ok heif-info "$(heif-info --version | head -1)"; else missing heif-info "generate-fixtures.sh needs libheif"; fi; \
    if command -v heif-dec >/dev/null; then ok heif-dec "$(heif-dec --version | head -1)"; else missing heif-dec "generate-fixtures.sh needs libheif"; fi; \
    if [ -x /usr/bin/vendor_perl/exiftool ]; then ok exiftool "$(/usr/bin/vendor_perl/exiftool -ver) (vendor path, NOT in PATH)"; \
    elif command -v exiftool >/dev/null; then ok exiftool "$(exiftool -ver)"; \
    else missing exiftool "it is NOT in the PATH on this machine; it is at /usr/bin/vendor_perl/exiftool"; fi; \
    if command -v mat2 >/dev/null; then ok mat2 "$(mat2 --version)"; else missing mat2 "qa-oracle needs it; without it there is no differential oracle"; fi; \
    echo "── Gate tools ──"; \
    if command -v python3 >/dev/null; then ok python3 "$(python3 --version 2>&1)"; else missing python3 "tools/*.py need it (fixtures, acceptance, coverage, qa-manifest)"; fi; \
    if command -v ruff >/dev/null; then ok ruff "$(ruff --version)"; else note ruff "qa-tools lints tools/ with it (only needed for qa/ci)"; fi; \
    if command -v ty >/dev/null; then ok ty "$(ty --version 2>&1 | head -1)"; else note ty "qa-tools type-checks tools/ with it (only needed for qa/ci)"; fi; \
    if command -v podman >/dev/null; then ok podman "$(podman --version)"; else note podman "only needed for just ci* recipes"; fi; \
    echo "── Android SDK (:app needs it; :core and :data-iso still do not) ──"; \
    sdk=""; mgr=""; pointer=""; \
    pointer=$(sed -n -E 's/^[[:space:]]*sdk\.dir([[:space:]]*[=:][[:space:]]*|[[:space:]]+)//p' local.properties 2>/dev/null | tail -1 || true); \
    for candidate in \
        "$pointer" \
        "${ANDROID_SDK_ROOT:-}" \
        "${ANDROID_HOME:-}" \
        "$HOME/.local/share/android-sdk"; do \
      [ -n "$candidate" ] || continue; \
      for m in "$candidate/cmdline-tools/latest/bin/sdkmanager" "$candidate"/cmdline-tools/*/bin/sdkmanager; do \
        if [ -x "$m" ]; then mgr="$m"; sdk="$candidate"; break 2; fi; \
      done; \
    done; \
    if [ -n "$mgr" ]; then \
      tools_root=$(dirname "$(dirname "$mgr")"); \
      sdk_rev=$(sed -n 's/^Pkg\.Revision=//p' "$tools_root/source.properties" 2>/dev/null | head -1 | tr -d '\r' || true); \
      ok sdk "cmdline-tools ${sdk_rev:-unknown} at ${sdk#"$HOME"/}"; \
      for pkg in platforms/android-36 build-tools/36.0.0 platform-tools; do \
        label=$(printf '%s' "$pkg" | tr '/' '-'); \
        if [ -f "$sdk/$pkg/source.properties" ]; then ok "$label" "installed"; \
        else missing "$label" "without it :app does not compile; run 'just sdk' to install it"; fi; \
      done; \
      echo "  · if you move the SDK, update sdk.dir in local.properties (it is gitignored)"; \
      echo "  · 'just sdk' installs the same SDK the CI image installs"; \
    elif [ -n "$pointer" ] && [ -d "$pointer" ]; then \
      missing sdk "the SDK directory in local.properties has no sdkmanager — run 'just sdk' to install it"; \
    else \
      missing sdk "it blocks :app and the V1 verification; run 'just sdk' to install it"; \
    fi; \
    echo ""; \
    if [ $fail -ne 0 ]; then echo "QA degraded: a hard toolchain dependency is missing."; exit 1; fi; \
    echo "Toolchain complete. :core and :data-iso run entirely without the SDK; the SDK is what builds :app."

# Install the Android SDK — the same one the CI image installs
#
# The host and the container have to install the SAME SDK. A host with a different one builds a
# different app than the gate does, and nobody notices: the gate is green and the app that shipped
# is not the app that was tested. So this recipe installs the same zip, with the same pinned
# SHA256, and the same packages as `Containerfile.ci` — and it checks them instead of assuming
# them.
#
# It is idempotent (a machine that already has the SDK does nothing) and it never asks anything:
# the licenses are accepted before the install, because `sdkmanager` asks for them.
[group('environment')]
[doc('Install the Android SDK the CI image installs. Same zip, same SHA256, same packages. Idempotent.')]
sdk:
    @./tools/install-android-sdk.sh

# Generate the synthetic fixtures (deterministic, self-verifying, gitignored)
#
# The script verifies every fixture it builds and exits non-zero if one does not
# add up, so a green run is evidence and not just an exit code. Two consecutive
# runs produce byte-identical files, which is what makes a fixture usable as an
# oracle at all. It costs real time (ffmpeg + exiftool), which is why it is NOT
# made a dependency of `test`.
[group('environment')]
[doc('Generate the synthetic fixtures. Deterministic and self-verifying. Costs real time.')]
fixtures:
    @./tools/generate-fixtures.sh

# Assert the fixtures are present, without regenerating them
#
# Separate from `fixtures` on purpose: making every `just test` pay for ffmpeg
# would train the reader to avoid testing. This gate is a second tall, so a
# missing fixture fails with "run `just fixtures`" instead of a parse error from
# deep inside JUnit.
[group('environment')]
[doc('Fail loudly when the generated fixtures are missing. Fast; a dependency of `test`.')]
fixtures-check:
    @if [ ! -d "$FIXTURES" ] || [ -z "$(ls -A "$FIXTURES" 2>/dev/null)" ]; then \
      echo "✗ fixtures missing — run 'just fixtures'"; exit 1; \
    fi; \
    printf '  ✓ %s fixtures present\n' "$(ls "$FIXTURES" | wc -l)"

# ===== Build & Check =====

# Assemble and test every module
#
# `:app` is in here because a module the build never touches is a module nobody notices is broken.
# That was the whole point of the `A1` blocker: `just build` was scoped to the two JVM modules, so
# the app could rot in the tree without a single red. `:app:assembleDebug` also needs the Android
# SDK, which `just doctor` now checks as a hard dependency.
[group('check')]
[doc('Assemble and test :core, :data-iso and :app.')]
build:
    @bash tools/gw :core:build :data-iso:build :app:assembleDebug :app:detekt :app:ktlintCheck

# Every Gradle check in every module
#
# Both modules are listed because a module whose checks the gate never runs is a module with no
# checks at all, as far as the gate is concerned. `:core` was missing here while `build` did run
# it, so the build and the gate disagreed about what "checked" means.
#
# `:app` now has detekt + ktlint too; it is still built by `just build`.
[group('check')]
[doc('Every Gradle check in :core, :data-iso and the app lint.')]
check:
    @bash tools/gw :core:check :data-iso:check :app:detekt :app:ktlintCheck

# Rewrite the committed API dumps
#
# The public API of `:core` and `:data-iso` is frozen: `check` compares the code against the
# committed dump (`api/<module>.api`) and fails on an incompatible change. Rewriting the dump is a
# deliberate act, not a side effect of a build — the diff is read by a human, because "the API
# changed" is only news when somebody did not mean it.
[group('check')]
[doc('Rewrite the committed API dumps. Review the diff: it is the record of what consumers see.')]
api:
    @bash tools/gw :core:updateKotlinAbi :data-iso:updateKotlinAbi

# Clean build artifacts
#
# Deliberately NOT the fixtures: they are regenerable but they are also the test
# suite's only input, and wiping them here would make `just clean` break
# `just test` for a reason that has nothing to do with the build. That is what
# `clean-fixtures` is for, and keeping them apart is the whole point.
[group('check')]
[doc('Delete build artifacts. Leaves the fixtures alone.')]
clean:
    @rm -rf build .gradle core/build data-iso/build app/build
    @echo "✓ build artifacts gone · fixtures untouched"

# Remove the generated fixtures — the suite goes red until `just fixtures`
[group('check')]
[doc('Delete the generated fixtures. `just test` fails afterwards until `just fixtures` regenera them.')]
clean-fixtures:
    @echo "⚠  deleting the generated fixtures..."
    @rm -rf "$FIXTURES"
    @echo "  'just test' now fails loudly until 'just fixtures' regenera them."

# ===== Tests =====

# The JVM test suite for :core, :data-iso and the app's unit tests
#
# :core and :data-iso are pure Kotlin/JVM by design (decision D3b), so their suites
# run with no Android SDK at all; :app is an Android module and testDebugUnitTest
# needs the SDK. All three are listed because a module whose tests the gate never
# runs is a module with no tests at all, as far as the gate is concerned.
[group('test')]
[doc('Run the :core and :data-iso JVM suites, plus the unit tests of the app. Needs the fixtures and the Android SDK for :app.')]
test: fixtures-check
    @bash tools/gw :core:test :data-iso:test :app:testDebugUnitTest --console=plain

# Re-run the suite with no cached result
#
# Gradle reports UP-TO-DATE for a test task whose inputs did not change, and in
# the log that is indistinguishable from "the tests ran and passed". Every QA
# layer below re-runs, so a stale green can never be read as a fresh one.
[group('test')]
[doc('Re-run the JVM suites with --rerun-tasks, so no cached result can be reported as evidence.')]
test-fresh: fixtures-check
    @bash tools/gw :core:test :data-iso:test :app:testDebugUnitTest --rerun-tasks --console=plain

# One test class, fresh
[group('test')]
[doc('One test class in whichever module declares it, re-run. Usage: just test-one FormatDetectorTest')]
test-one class: fixtures-check
    @if rg -q "{{class}}" core/src/test 2>/dev/null; then \
      bash tools/gw :core:test --rerun-tasks --console=plain --tests "*.{{class}}"; \
    elif rg -q "{{class}}" data-iso/src/test 2>/dev/null; then \
      bash tools/gw :data-iso:test --rerun-tasks --console=plain --tests "*.{{class}}"; \
    elif rg -q "{{class}}" app/src/test 2>/dev/null; then \
      bash tools/gw :app:testDebugUnitTest --rerun-tasks --console=plain --tests "*.{{class}}"; \
    else echo "no module declares the class {{class}}"; exit 1; fi

# The installer's own contract, executed
#
# The SDK installer writes the developer's `local.properties`, moves their command-line tools aside
# and downloads 181 MB. None of that had a test, and the things it got wrong were found by hand,
# twice, by people reading it. This recipe runs the installer against a STUB of the command-line
# tools: no network, no real SDK, and the developer's own files are never touched.
[group('test')]
[doc('Run the SDK installer contract tests. No network, no real SDK, no touch of your files.')]
test-sdk:
    @bash tools/test-install-android-sdk.sh

# ===== QA externo =====

# Produce original + sanitized copies for the external layers to judge
#
# The engine is a library, not a CLI: there is no `metaexorcist clean` to shell out
# to. This copies a probe into the test source set, lets the JVM do the sanitizing,
# and removes the probe again, so nothing test-shaped survives. The module's own
# build file is left alone on purpose — a QA recipe has no business adding a Gradle
# task to the module it exists to test.
#
# Writes BOTH sides into $QA_DIR as `orig-*` and `clean-*`, so every layer below
# compares inside one directory instead of hunting for the original elsewhere.
[group('qa')]
[doc('Write orig-*/clean-* copies of every MP4 fixture into $QA_DIR for the external QA layers.')]
qa-files: fixtures-check
    @if [ -n "$(ls "$QA_DIR"/clean-*.mp4 2>/dev/null)" ] \
       && [ -z "$(find data-iso/src/main data-iso/src/test core/src/main core/src/test "$QA_DIR" tools/qa-probe.kt \
                          -newer "$(ls "$QA_DIR"/clean-*.mp4 | head -1)" -print -quit 2>/dev/null)" ]; then \
      echo "  ✓ QA is up to date (use 'just clean' to force the regeneration)"; exit 0; \
    fi; \
    mkdir -p "$QA_DIR"; \
    rm -f "$QA_DIR"/orig-*.mp4 "$QA_DIR"/clean-*.mp4; \
    PROBE=core/src/test/kotlin/com/metaexorcist/core/QaProbe.kt; \
    trap 'rm -f "$PROBE"' EXIT; \
    cp tools/qa-probe.kt "$PROBE"; \
    out=$(bash tools/gw :core:test --rerun-tasks --no-build-cache --console=plain --tests 'com.metaexorcist.core.QaProbe' 2>&1) \
      || { echo "$out"; exit 1; }; \
    if echo "$out" | rg -q 'FAILED'; then echo "$out" | rg -C3 'FAILED|^e:'; exit 1; fi; \
    if [ -z "$(ls "$QA_DIR"/clean-*.mp4 2>/dev/null)" ]; then \
      echo "✗ the probe produced no files in $QA_DIR — the verdict would be empty, not clean"; \
      echo "$out" | tail -12; exit 1; \
    fi; \
    ls -l "$QA_DIR" | awk 'NR>1 {printf "  %-28s %8s bytes\n", $9, $5}'

# Do the sanitized files still decode, frame by frame?
#
# The strongest single signal this project has, and the one nothing else can
# substitute for. `framemd5` is an independent implementation: if our output hashes
# to the same per-frame digests as the original, the MEDIA did not change by one
# bit. A round-trip test only proves our code agrees with itself; this proves the
# file agrees with a decoder nobody here wrote.
#
# Answers: "did sanitizing damage the video?" — no other layer answers that.
[group('qa')]
[doc('Compare framemd5 of orig-* vs clean-*: the decoded media must be bit-identical.')]
qa-playback: qa-files
    @fail=0; \
    for clean in "$QA_DIR"/clean-*.mp4; do \
      [ -e "$clean" ] || continue; \
      orig=${clean/clean-/orig-}; \
      [ -e "$orig" ] || { printf '  ? %s sin original de referencia\n' "$(basename "$clean")"; continue; }; \
      a=$(ffmpeg -v error -i "$orig"  -f framemd5 - 2>/dev/null | rg -v '^#|^$' | md5sum | cut -d' ' -f1); \
      b=$(ffmpeg -v error -i "$clean" -f framemd5 - 2>/dev/null | rg -v '^#|^$' | md5sum | cut -d' ' -f1); \
      err=$(ffmpeg -v error -i "$clean" -f null - 2>&1 | head -1); \
      if [ -n "$a" ] && [ "$a" = "$b" ] && [ -z "$err" ]; then \
        printf '  ✓ %-24s frames identical to the original (%s)\n' "$(basename "$clean")" "${b:0:12}"; \
      else \
        printf '  ✗ %-24s %s\n' "$(basename "$clean")" "${err:-the frames differ: the media changed}"; fail=1; \
      fi; \
    done; exit $fail

# Does an independent metadata reader still find anything identifying?
#
# exiftool is a separate implementation from ours, so what it reports is evidence
# rather than a restatement. It lives at a vendor path, not on PATH, which is why
# the path is spelled out instead of assumed.
[group('qa')]
[doc('exiftool view of every clean-* file: which identity fields are gone.')]
qa-metadata: qa-files
    @EXIFTOOL=/usr/bin/vendor_perl/exiftool; [ -x "$EXIFTOOL" ] || EXIFTOOL=exiftool; \
    for clean in "$QA_DIR"/clean-*.mp4; do \
      [ -e "$clean" ] || continue; \
      printf '  ── %s\n' "$(basename "$clean")"; \
      out=$($EXIFTOOL -s -G1 -Make -Model -CreateDate -Title -Comment -GPS:all "$clean" 2>/dev/null); \
      if [ -z "$out" ]; then echo "     (exiftool no reporta campos de identidad)"; else echo "$out" | sed 's/^/     /'; fi; \
    done

# Differential oracle: what does mat2 remove that we still keep?
#
# This is the layer that found the `CompressorName` defect. `mat2 -s` reads the file
# without modifying it and lists what it considers harmful; the residue in OUR
# output is what we still expose. A tool that cannot survive a field-by-field
# comparison with another anonymiser has no business claiming to anonymise.
#
# The structural fields the format mandates (brands, timescale, track ID, frame
# dimensions) are filtered out of the verdict: the spec requires them and they
# identify nothing. `CompressorName` is deliberately NOT in that list — it is the
# encoder that made the file, it is exactly what ISO-1.4b exists to remove, and
# putting it on the allowlist would bless the defect this gate was built to catch.
# The residue is the INTERSECTION of both field sets minus that allowlist: what the
# original had and we still have. Computing it the other way round, as fields only
# in ours, yields an empty set for a completely unsanitized file and passes it.
# The gate fails loudly if mat2 lost its Exiftool backend, because then its verdict
# covers far less than it appears to.
#
# Answers: "what did we miss?" — no other layer can.
#
# It is BLIND to one thing on purpose: GPS inside an mdat SEI NAL. mat2 does not
# report it at all, so it cannot be the oracle for ISO-1.9. `qa-sei` is that one.
[group('qa')]
[doc('Differential oracle: field-by-field mat2 -s diff of orig-* vs clean-*. Needs mat2 + exiftool.')]
qa-oracle: qa-files
    @command -v mat2 >/dev/null || { echo "  ✗ mat2 is missing: no differential oracle"; exit 1; }; \
    mat2 --check-dependencies | rg -q 'Exiftool:[[:space:]]+yes' \
      || { echo "  ✗ mat2 without the Exiftool backend: its verdict covers less than it appears to"; exit 1; }; \
    res=0; \
    for clean in "$QA_DIR"/clean-*.mp4; do \
      [ -e "$clean" ] || continue; \
      orig=${clean/clean-/orig-}; \
      [ -e "$orig" ] || continue; \
      before=$(mat2 -s "$orig"  2>/dev/null | rg -o '^[[:space:]]+[A-Za-z]+' | tr -d ' ' | sort -u); \
      after=$(mat2 -s "$clean" 2>/dev/null | rg -o '^[[:space:]]+[A-Za-z]+' | tr -d ' ' | sort -u); \
      left=$(comm -12 <(echo "$before") <(echo "$after") | rg -v "$STRUCTURAL" || true); \
      if [ -z "$left" ]; then printf '  ✓ %-24s sin campo identificativo\n' "$(basename "$clean")"; \
      else printf '  ✗ %-24s still exposes: %s\n' "$(basename "$clean")" "$(echo "$left" | tr '\n' ' ')"; res=1; fi; \
    done; exit $res

# SEI GPS zero floor
#
# The GPS inside an H.264/HEVC SEI of `mdat` is neutralized in place with the same length (#112), so
# sample sizes and chunk offsets stay identical. This layer measures NMEA statements per file and
# FAILS if any survives in the output; the old ceiling ("never more than the input") is kept as the
# first guard so a regression that grows the hole is named for what it is.
[group('qa')]
[doc('SEI floor zero: fails if any NMEA statement inside mdat survives sanitization.')]
qa-sei: qa-files
    @fail=0; checked=0; \
    for orig in "$QA_DIR"/orig-*.mp4; do \
      [ -e "$orig" ] || continue; \
      name=$(basename "$orig" | sed 's/^orig-//'); \
      clean="$QA_DIR/clean-$name"; \
      [ -e "$clean" ] || continue; \
      checked=$((checked + 1)); \
      grep_rc=0; before=$(grep -cE 'G[PN][A-Z]{3},' "$orig" 2>/dev/null) || grep_rc=$?; \
      if [ "$grep_rc" -gt 1 ]; then printf '  ✗ %s: could not read the input for NMEA counting\n' "$name"; fail=1; continue; fi; \
      grep_rc=0; after=$(grep -cE 'G[PN][A-Z]{3},' "$clean" 2>/dev/null) || grep_rc=$?; \
      if [ "$grep_rc" -gt 1 ]; then printf '  ✗ %s: could not read the output for NMEA counting\n' "$name"; fail=1; continue; fi; \
      before=${before:-0}; after=${after:-0}; \
      if [ "$after" -gt "$before" ]; then \
        printf '  ✗ %s: the SEI hole has GROWN — %s NMEA statements in the input, %s in the output\n' "$name" "$before" "$after"; \
        fail=1; \
      elif [ "$after" -gt 0 ]; then \
        printf '  ✗ %s: %s NMEA statement(s) survive in the output (input had %s)\n' "$name" "$after" "$before"; \
        fail=1; \
      else \
        printf '  ✓ %s: %s NMEA statement(s) in the input, 0 in the output — SEI GPS neutralized in place\n' "$name" "$before"; \
      fi; \
    done; \
    if [ "$checked" -eq 0 ]; then echo "  ✗ no orig/clean pairs were checked — the SEI floor would pass over nothing"; exit 1; fi; \
    echo ""; \
    echo "  · SEI user_data messages carrying GPS are neutralized in place (same length); sample sizes and chunk offsets stay identical."; \
    if [ $fail -ne 0 ]; then exit 1; fi

# The lint of tools/, which decides whether the QA meters are trustworthy
#
# `tools/` holds the fixture generator and the QA meters: the infrastructure that decides whether the
# engine is correct. Its quality was checked with ruff and ty, but BY HAND, which meant it depended
# on whoever was paying attention. The day the rule was added, ruff found 11 live findings in
# `tools/`. Observed, not foreseen.
#
# All three have to answer clean. A finding here is a finding in the tools that measure everything
# else, so it is a gate and not a note. Their own unit tests run here too.
[group('qa')]
[doc('Lint of tools/ with ruff and ty plus the gate-script unit tests. Fails on a finding.')]
qa-tools:
    @ruff check tools/
    @ruff format --check tools/
    @ty check tools/
    @python3 -c 'import sys, unittest; r = unittest.TextTestRunner().run(unittest.TestLoader().discover("tools", pattern="test_*.py")); sys.exit(0 if r.wasSuccessful() and r.testsRun > 0 else 1)'

# Coverage of every module, per class and total
#
# The report task needs --rerun-tasks too, not just `test`: with a stale exec on disk Gradle
# considers the report up to date and skips it, which reads as "no measurement" rather than "no
# report". The number comes from the HTML footer because JaCoCo's default output has no CSV and
# asking Gradle 9 for one does not resolve.
#
# Both modules are measured, each with its own floor: a floor that only applies to one module is
# not a floor, it is a module with a floor.
[group('qa')]
[doc('Instruction and branch coverage of every module, with the module named. Needs the fixtures.')]
coverage: fixtures-check
    @out=$(bash tools/gw :core:test :data-iso:test :core:koverXmlReport :data-iso:koverXmlReport :core:koverVerify :data-iso:koverVerify --rerun-tasks --console=plain 2>&1) \
      || { echo "$out" | tail -60; exit 1; }
    @python3 tools/coverage.py

# Fresh suites + coverage in one Gradle invocation for the container gate.
#
# `test-fresh` and `coverage` both reran `:core:test`/`:data-iso:test`; in `ci-gate` that paid for
# the same suites twice. This recipe keeps the app tests and the fresh coverage proof in one run.
[group('qa')]
[doc('Fresh tests of all modules plus coverage verify/report, in one Gradle run. For ci-gate.')]
ci-coverage: fixtures-check
    @out=$(bash tools/gw :core:test :data-iso:test :app:testDebugUnitTest :core:koverXmlReport :data-iso:koverXmlReport :core:koverVerify :data-iso:koverVerify --rerun-tasks --console=plain 2>&1) \
      || { echo "$out" | tail -60; exit 1; }
    @python3 tools/coverage.py

# Which acceptance criteria are actually proven right now
#
# A criterion with no working proof prints NO PROBADO with its reason. It is never dropped and
# never assumed green: an acceptance list that cannot say "not proven" is a wish list. Exit code is
# non-zero only on a real FAIL, because a declared debt is not a broken build.
[group('qa')]
[doc('Map every acceptance criterion to the command that proves it: PASS, FAIL or NO PROBADO with its reason. Pass `--include-large` to measure criterion 8 here too.')]
qa-acceptance *args: qa-files
    @python3 tools/acceptance.py {{args}}

# Drift guard for the differential oracle's field allowlist
#
# qa-oracle filters out the fields the format mandates. If mat2 renames one of them, or starts
# reporting a new identifying field, the gate silently starts filtering residue or blocking noise.
# This recipe takes the inventory and fails on any field that is neither structural nor one the
# sanitizer is expected to have removed, which is what makes the rename visible instead of inferred.
#
# `Warning` is in EXPECTED because it is exiftool's notice, not a field of the file: in the
# `moov-metadata.mp4` fixture the `meta` is written in ISO style (with its 4 bytes of version/flags),
# the quirk that `AGENTS.md` documents, and exiftool warns about it. That is the only way the notice
# can appear, and the sanitizer removes the whole `meta` box, so the clean file does not carry it. It
# is in EXPECTED because that is exactly what happens: the sanitizer removes it. Exiftool 13.65
# (and every version since) started emitting this notice and 13.55 did not, which is why the field
# was not on the list. `MetaFormat` is the sample-entry format mat2 reports for the telemetry fixture's
# `gpmd` track; TELEM excises the track, so the field disappears from the clean file.
[group('qa')]
[doc('Fail if mat2 reports a field the oracle allowlist does not classify. Guards against rename drift.')]
qa-oracle-fields: qa-files
    @EXPECTED='^(Make|Model|CreationDate|ModifyDate|Title|Comment|HandlerVendorID|CompressorName|Producer|Artist|Copyright|EncodedBy|Software|Author|Album|Track|Disc|ContentCreateDate|QuickTime|UserData|Warning|MetaFormat)$'; \
    unclassified=0; \
    for orig in "$QA_DIR"/orig-*.mp4; do \
      [ -e "$orig" ] || continue; \
      fields=$(mat2 -s "$orig" 2>/dev/null | rg -o '^[[:space:]]+[A-Za-z]+' | tr -d ' ' | sort -u); \
      rest=$(echo "$fields" | rg -v "$STRUCTURAL" | rg -v "$EXPECTED" || true); \
      if [ -n "$rest" ]; then \
        printf '  ✗ %-24s fields not classified: %s\n' "$(basename "$orig")" "$(echo "$rest" | tr '\n' ' ')"; \
        unclassified=1; \
      else \
        printf '  ✓ %-24s inventario clasificado\n' "$(basename "$orig")"; \
      fi; \
    done; \
    if [ $unclassified -ne 0 ]; then \
      echo ""; echo "  Classify those fields in qa-oracle (STRUCTURAL) or in the sanitizer."; \
      echo "  Without that the gate can leak residue or block noise without saying so."; exit 1; \
    fi

# The image half of the product: a gate for JPEG and HEIC
#
# The engine sanitizes JPEG and HEIC now, so this layer can answer the question it was built for:
# does the picture that comes out still carry the location or the camera identity?
#
# `exiftool` is the oracle and `grep -c "GPS"` is not: the GPS IFD holds numeric rationals and
# never the word, so a grep would have passed on the untouched original too. Measured 2026-10-16.
#
# For JPEG: the GPS is gone, the orientation survived and the file still decodes. For HEIC:
# exiftool sees no Make/Model/GPS/XMP and `heif-dec` still decodes the photo.
[group('qa')]
[doc('Gate for JPEG and HEIC: sanitizes every photo fixture and fails if identity or GPS survives.')]
qa-image: fixtures-check
    @EXIFTOOL=/usr/bin/vendor_perl/exiftool; [ -x "$EXIFTOOL" ] || EXIFTOOL=exiftool; \
    PROBE=core/src/test/kotlin/com/metaexorcist/core/QaImageProbe.kt; \
    HEIC_PROBE=core/src/test/kotlin/com/metaexorcist/core/QaHeicProbe.kt; \
    trap 'rm -f "$PROBE" "$HEIC_PROBE"' EXIT; \
    cp tools/qa-image-probe.kt "$PROBE"; \
    cp tools/qa-heic-probe.kt "$HEIC_PROBE"; \
    out=$(bash tools/gw :core:test --rerun-tasks --no-build-cache --console=plain --tests 'com.metaexorcist.core.QaImageProbe' --tests 'com.metaexorcist.core.QaHeicProbe' 2>&1) || { \
      echo "$out" | rg -C3 'FAILED|^e:' || echo "$out" | tail -12; exit 1; }; \
    if [ -z "$(ls "$QA_DIR"/clean-*.jpg 2>/dev/null)" ]; then \
      echo "✗ the probe produced no JPEG images in $QA_DIR — the verdict would be empty, not clean"; \
      echo "$out" | tail -12; exit 1; \
    fi; \
    if [ -z "$(ls "$QA_DIR"/clean-*.heic 2>/dev/null)" ]; then \
      echo "✗ the probe produced no HEIC images in $QA_DIR — the verdict would be empty, not clean"; \
      echo "$out" | tail -12; exit 1; \
    fi; \
    fail=0; \
    for orig in "$QA_DIR"/orig-*.jpg; do \
      [ -e "$orig" ] || continue; \
      name=$(basename "$orig" | sed 's/^orig-//'); \
      clean="$QA_DIR/clean-$name"; \
      printf '  ── %s\n' "$name"; \
      before=$("$EXIFTOOL" -s -G1 -GPS:all "$orig" 2>/dev/null | wc -l); \
      after=$("$EXIFTOOL" -s -G1 -GPS:all "$clean" 2>/dev/null | wc -l); \
      if [ "$before" -eq 0 ]; then printf '     ✗ the original carries no GPS — the fixture proves nothing\n'; fail=1; fi; \
      if [ "$after" -ne 0 ]; then printf '     ✗ %s GPS fields survive in the output\n' "$after"; fail=1; \
      else printf '     ✓ %s GPS fields before, 0 after\n' "$before"; fi; \
      orientation_before=$("$EXIFTOOL" -s -Orientation "$orig" 2>/dev/null | head -1); \
      orientation_after=$("$EXIFTOOL" -s -Orientation "$clean" 2>/dev/null | head -1); \
      if [ "$orientation_before" != "$orientation_after" ]; then \
        printf '     ✗ the orientation is not preserved: «%s» → «%s»\n' "$orientation_before" "$orientation_after"; fail=1; \
      else printf '     ✓ the orientation is preserved: %s\n' "$orientation_after"; fi; \
      identity=$("$EXIFTOOL" -s -G1 -Make -Model -Software -DateTimeOriginal "$clean" 2>/dev/null); \
      if [ -n "$identity" ]; then \
        printf '     ✗ the output still says who took the photo: %s\n' "$(echo "$identity" | tr '\n' ' ')"; fail=1; \
      else printf '     ✓ the output does not say who took the photo\n'; fi; \
      if ! ffmpeg -v error -i "$clean" -f null - >/dev/null 2>&1; then \
        printf '     ✗ the output does not decode\n'; fail=1; \
      else printf '     ✓ the output decodes\n'; fi; \
    done; \
    for orig in "$QA_DIR"/orig-*.heic; do \
      [ -e "$orig" ] || continue; \
      name=$(basename "$orig" | sed 's/^orig-//'); \
      clean="$QA_DIR/clean-$name"; \
      printf '  ── %s\n' "$name"; \
      before=$("$EXIFTOOL" -s -G1 -Make -Model -Software -DateTimeOriginal -GPS:all -XMP:all "$orig" 2>/dev/null | wc -l); \
      after=$("$EXIFTOOL" -s -G1 -Make -Model -Software -DateTimeOriginal -GPS:all -XMP:all "$clean" 2>/dev/null | wc -l); \
      if [ "$before" -eq 0 ]; then printf '     ✗ the original carries no identity/GPS/XMP — the fixture proves nothing\n'; fail=1; fi; \
      if [ "$after" -ne 0 ]; then printf '     ✗ %s identity/GPS/XMP fields survive in the output\n' "$after"; fail=1; \
      else printf '     ✓ %s identity/GPS/XMP fields before, 0 after\n' "$before"; fi; \
      decoded="$QA_DIR/decoded-${name%.heic}.y4m"; \
      if ! heif-dec -q 50 -o "$decoded" "$clean" >/dev/null 2>&1; then \
        printf '     ✗ the output does not decode\n'; fail=1; \
      else printf '     ✓ the output decodes\n'; fi; \
      rm -f "$decoded"; \
    done; \
    if [ $fail -ne 0 ]; then echo "  · the image engine let metadata through"; exit 1; fi; \
    echo "  ✓ the photos come out without GPS/identity, JPEG orientation set and decoding"

# The app asks the system for NOTHING
#
# Spec S2 of `odd/tasks/app-module.md`: the app reaches files through the Storage Access Framework,
# so the user picks the file and the app never asks for `READ_EXTERNAL_STORAGE`. The product's claim
# is that it requests no permission at all, and a claim nobody executes is a comment.
#
# This layer READS the source manifest and the merged manifests the Android plugin produces for the
# debug and release APKs, and fails on the first permission it finds in any of them. It generates
# both merged manifests first so it works standalone; a permission added by accident, inherited from
# a library, or present only in release turns the gate red the same day it is added.
[group('qa')]
[doc('Gate for the app: fails if the manifest declares or the debug/release merged manifests contain any permission.')]
qa-manifest:
    @bash tools/gw :app:processDebugMainManifest :app:processReleaseMainManifest --console=plain
    @python3 tools/qa-manifest.py

# Lint. Reports honestly why it cannot run here instead of pretending it passed
#
# detekt derives --jvm-target from the JVM running Gradle. `java` on this host is 27, a value detekt
# rejects, and the task-level override does not survive the Kotlin plugin's own configuration under
# Gradle 9. ktlint additionally could not fetch kotlin-compiler-embeddable (60 MB) inside a 8m30s
# window. Both run in the CI image, which pins JDK 21 — a target detekt accepts.
#
# detekt runs as `detektMain` + `detektTest` of each module, NOT as the plugin's `detekt`: only the
# per-source-set tasks resolve types, and without types some rules cannot fire at all.
[group('qa')]
[doc('Run detekt with type resolution, and ktlint. Explains itself if the host JVM is a target detekt rejects. The CI image runs it for real.')]
lint:
    @bash tools/lint.sh

# Acceptance criterion 8: a gigabyte, with a heap far too small to hold it
#
# The engine promises it never materializes `mdat`. That promise lived in a KDoc for four ISO units
# and nobody had measured it. This generates a lossless 1080p noise file over a gigabyte - noise is
# incompressible, so it takes three seconds instead of ten minutes - and runs the engine inside a JVM
# capped at 64 MB. Finishing at all is half the proof; the framemd5 comparison is the other half.
[group('qa')]
[doc('Criterion 8: sanitize a 1 GiB file with a 64 MB heap and compare frames.')]
qa-large:
    @python3 tools/qa-largefile.py

# ===== Pipelines =====

# Fast pre-commit gate: the JVM suite plus the external playback check
#
# This is the recipe that actually answers "is the media intact". `test` alone
# cannot: a round-trip test passes just as happily on a file no decoder can read.
[group('pipeline')]
[doc('Pre-commit gate: `test` + `qa-playback`. Proves the suite passes AND the media is intact.')]
qa-fast: test qa-playback
    @echo ""
    @echo "✓ suite green and media intact — ready to commit"

# Full pre-push gate: qa-fast plus the differential oracle, the field allowlist guard, the image gate
# and the build. `build` runs BEFORE `qa-manifest`: the permissions gate checks the merged manifest
# the Android plugin produces, not only the source manifest, so the APK surface has to exist when it
# runs.
[group('pipeline')]
[doc('Pre-push gate: `qa-fast` + `qa-tools` + `test-sdk` + `qa-oracle-fields` + `qa-oracle` + `qa-image` + `qa-sei` + `build` + `qa-manifest`.')]
qa: qa-fast qa-tools test-sdk qa-oracle-fields qa-oracle qa-image qa-sei build qa-manifest
    @echo ""
    @echo "✓ suite green, media intact, no field that mat2 would know how to remove"

# Everything: `qa` already carries the image gate and the SEI ceiling.
#
# Both halves of the product have an engine and a gate of their own now, so the pre-push gate covers
# the photographs and the declared hole of the video too. And the app has its own: it declares zero
# permissions, and that is checked, not asserted.
[group('pipeline')]
[doc('`qa`, which already includes the image gate, the SEI ceiling and the permissions gate.')]
qa-all: qa
    @echo ""
    @echo "✓ whole gate: suite, media intact, photos without GPS, the SEI hole bounded and zero permissions"

# ===== CI (Podman) =====

# Build the QA image from Containerfile.ci
#
# `--userns=keep-id` on the run side is what keeps the bind-mounted artifacts owned by the caller
# instead of root. `-e HOME=/tmp` because the kept host UID may not exist inside the image's
# /etc/passwd, and Gradle and pip both need a HOME.
[group('ci')]
[doc('Build the metaexorcist-ci image. Needs network.')]
ci-build:
    @podman build -f Containerfile.ci -t metaexorcist-ci:latest .

# The gate, inside the image, on a clean state
#
# `clean-fixtures` first: the fixtures are gitignored, so a bind-mounted working tree carries
# whatever the host had, and a stale set would make the gate report on inputs that no longer match
# the code. Regenerating them inside the container is also the honest thing: they come from the
# script, not from a cache the runner happened to have.
[group('ci')]
[doc('Build the image, then run the whole gate inside it from clean fixtures. Needs network.')]
ci: ci-build
    @podman run --rm \
        --userns=keep-id \
        -v "$(pwd)":/repo \
        -w /repo \
        -e HOME=/tmp \
        metaexorcist-ci:latest \
        just ci-gate

# The gate the container runs: no network needed from here on
[group('ci')]
[doc('The in-container gate: doctor, tools lint, fixtures, suite, playback, oracle, image gate, SEI floor, permissions gate, acceptance, coverage, build. No network.')]
ci-gate:
    @just doctor
    @just qa-tools
    @just test-sdk
    @if [ -z "$(ls "$FIXTURES"/*.mp4 2>/dev/null)" ]; then \
      echo "· no fixtures: they are generated inside the container"; \
      just fixtures; \
    else \
      echo "· fixtures presentes: se conservan."; \
      echo "  The image is Arch and its ffmpeg and exiftool are the SAME ones as the host's, so"; \
      echo "  regenerating them here would give the same bytes. It is not done anyway, because with the repo"; \
      echo "  bind-mounted it would OVERWRITE the fixtures of whoever launched the container."; \
      echo "  To walk the real regeneration path: just ci-fresh, which mounts read-only."; \
    fi
    @just ci-coverage
    @just qa-playback
    @just qa-oracle-fields
    @just qa-oracle
    @just qa-acceptance
    @just build
    @just qa-manifest
    @echo ""
    @just qa-sei
    @echo ""
    @just qa-image
    @echo ""
    @echo "✓ gate completo en contenedor"

# Interactive shell inside the image. For debugging a gate failure
[group('ci')]
[doc('Interactive bash shell inside metaexorcist-ci.')]
ci-shell: ci-build
    @podman run --rm -it \
        --userns=keep-id \
        -v "$(pwd)":/repo \
        -w /repo \
        -e HOME=/tmp \
        metaexorcist-ci:latest \
        bash

# List what the image actually contains, so "it worked in CI" is checkable
[group('ci')]
[doc('Show the tool versions inside the image. Proves the oracles are the ones the gate needs.')]
ci-verify: ci-build
    @podman run --rm --userns=keep-id -v "$(pwd)":/repo -w /repo -e HOME=/tmp \
        metaexorcist-ci:latest \
        bash -lc 'java -version 2>&1 | head -1; ffmpeg -version | head -1; exiftool -ver; mat2 --version; mat2 --check-dependencies'

# The gate from a FRESH CLONE: no fixtures, generator as the only way in
#
# Mounts the repo READ-ONLY in /src; the container copies it to /work, deletes everything a fresh
# checkout would not have, and runs the whole gate from there — fixtures included. That last part is
# only possible now that the image is Arch: with Alpine the generator failed inside the container
# because ffmpeg was 6.1.1 against the host's 9.0.2. The host is not written to at all.
[group('ci')]
[doc('Run the whole gate inside the image from a simulated fresh clone, generating the fixtures.')]
ci-fresh: ci-build
    @podman run --rm \
        --userns=keep-id \
        -v "$(pwd)":/src:ro \
        -w / \
        -e HOME=/tmp \
        metaexorcist-ci:latest \
        bash /src/tools/ci-fresh.sh

# Interactive shell in the same simulated-clone setup, for debugging a fresh-clone failure
[group('ci')]
[doc('Interactive shell in the image with the repo mounted read-only at /src, for debugging ci-fresh.')]
ci-fresh-shell: ci-build
    @podman run --rm -it \
        --userns=keep-id \
        -v "$(pwd)":/src:ro \
        -w / \
        -e HOME=/tmp \
        metaexorcist-ci:latest \
        bash

# Remove the CI image
[group('ci')]
[doc('Remove the metaexorcist-ci image.')]
ci-clean:
    @podman rmi metaexorcist-ci:latest

# ===== Remote (forbidden without authorisation) =====

# The repository ALREADY has a remote and is ALREADY public: `origin` points at
# `github.com/Kat404/MetaExorcist`. Pushing to a public repository publishes code, so
# this recipe reports and prints the command, and never publishes on its own.
[group('remote')]
[doc('⚠ PUBLISHING. Shows the remote state and the exact push command. Never pushes on its own.')]
push:
    @echo "⚠  this publishes the code on GitHub. Explicit owner authorisation, every time."
    @echo "   remote: '$(git remote)'"
    @echo "   empty = there is no remote yet"
    @echo "   publish the current branch: git push -u origin $(git branch --show-current)"
    @git remote -v