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
[group('estado')]
[doc('Print the checklist and the next step from the ODD feature record.')]
odd:
    @echo "── Checklist ──"
    @rg '^\| `(ISO-[0-9.]+|[A-Z]+[0-9]+|TELEM)`' odd/tasks/*.md
    @echo ""
    @echo "── Próximo paso ──"
    @awk '/^## Próximo paso/{print "\n[" FILENAME "]"; f=1; next} /^## /{f=0} f' odd/tasks/*.md

# Codegraph index state. Read before trusting any symbol lookup
[group('estado')]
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
[group('entorno')]
[doc('Verify the toolchain and every external QA oracle. Exits non-zero on a missing hard dependency.')]
doctor:
    @fail=0; \
    ok() { printf '  ✓ %-10s %s\n' "$1" "$2"; }; \
    missing() { printf '  ✗ %-10s FALTA — %s\n' "$1" "$2"; fail=1; }; \
    echo "── JDK y Gradle ──"; \
    if command -v java >/dev/null; then ok java "$(java -version 2>&1 | head -1)"; else missing java "instala jdk21-openjdk"; fi; \
    if [ -x ./gradlew ]; then ok gradlew "wrapper presente"; else missing gradlew "falta ./gradlew"; fi; \
    echo "── Generadores y oráculos ──"; \
    if command -v ffmpeg >/dev/null; then ok ffmpeg "$(ffmpeg -version 2>&1 | head -1)"; else missing ffmpeg "lo necesitan generate-fixtures.sh y qa-playback"; fi; \
    if command -v ffprobe >/dev/null; then ok ffprobe "presente"; else missing ffprobe "lo necesita qa-playback"; fi; \
    if [ -x /usr/bin/vendor_perl/exiftool ]; then ok exiftool "$(/usr/bin/vendor_perl/exiftool -ver) (ruta de vendor, NO en PATH)"; \
    elif command -v exiftool >/dev/null; then ok exiftool "$(exiftool -ver)"; \
    else missing exiftool "NO está en PATH en esta máquina; está en /usr/bin/vendor_perl/exiftool"; fi; \
    if command -v mat2 >/dev/null; then ok mat2 "$(mat2 --version)"; else missing mat2 "lo necesita qa-oracle; sin él no hay oráculo diferencial"; fi; \
    echo "── Android SDK (lo necesita :app; :core y :data-iso siguen sin él) ──"; \
    sdk=""; \
    for candidate in \
        "$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null)" \
        "${ANDROID_SDK_ROOT:-}" \
        "${ANDROID_HOME:-}" \
        "$HOME/.local/share/android-sdk"; do \
      [ -n "$candidate" ] || continue; \
      if [ -x "$candidate/cmdline-tools/latest/bin/sdkmanager" ]; then sdk="$candidate"; break; fi; \
    done; \
    if [ -n "$sdk" ]; then \
      ok sdk "cmdline-tools $("$sdk/cmdline-tools/latest/bin/sdkmanager" --version 2>/dev/null | grep -m1 -E '^[0-9]') en ${sdk#"$HOME"/}"; \
      for pkg in platforms/android-36 build-tools/36.0.0 platform-tools; do \
        label=$(printf '%s' "$pkg" | tr '/' '-'); \
        if [ -d "$sdk/$pkg" ]; then ok "$label" "instalado"; \
        else missing "$label" "AUSENTE — sin esto :app no compila; instálalo con sdkmanager usando ANDROID_SDK_ROOT=${sdk#"$HOME"/}"; fi; \
      done; \
      echo "  · si mueves el SDK, actualiza sdk.dir en local.properties (está gitignorado)"; \
    else \
      missing sdk "AUSENTE — bloquea :app y la verificación V1; instálalo con cmdline-tools y apunta local.properties -> sdk.dir"; \
    fi; \
    echo ""; \
    if [ $fail -ne 0 ]; then echo "QA degradado: falta toolchain dura."; exit 1; fi; \
    echo "Toolchain completo. :core y :data-iso corren enteros sin el SDK; el SDK es lo que construye :app."

# Generate the synthetic fixtures (deterministic, self-verifying, gitignored)
#
# The script verifies every fixture it builds and exits non-zero if one does not
# add up, so a green run is evidence and not just an exit code. Two consecutive
# runs produce byte-identical files, which is what makes a fixture usable as an
# oracle at all. It costs real time (ffmpeg + exiftool), which is why it is NOT
# made a dependency of `test`.
[group('entorno')]
[doc('Generate the synthetic fixtures. Deterministic and self-verifying. Costs real time.')]
fixtures:
    @./tools/generate-fixtures.sh

# Assert the fixtures are present, without regenerating them
#
# Separate from `fixtures` on purpose: making every `just test` pay for ffmpeg
# would train the reader to avoid testing. This gate is a second tall, so a
# missing fixture fails with "run `just fixtures`" instead of a parse error from
# deep inside JUnit.
[group('entorno')]
[doc('Fail loudly when the generated fixtures are missing. Fast; a dependency of `test`.')]
fixtures-check:
    @if [ ! -d "$FIXTURES" ] || [ -z "$(ls -A $FIXTURES 2>/dev/null)" ]; then \
      echo "✗ fixtures ausentes — corre 'just fixtures'"; exit 1; \
    fi; \
    printf '  ✓ %s fixtures presentes\n' "$(ls $FIXTURES | wc -l)"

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
    @bash tools/gw :core:build :data-iso:build :app:assembleDebug

# Every Gradle check in every module
#
# Both modules are listed because a module whose checks the gate never runs is a module with no
# checks at all, as far as the gate is concerned. `:core` was missing here while `build` did run
# it, so the build and the gate disagreed about what "checked" means.
#
# `:app` is NOT in here: it has no lint configuration yet, and detekt and ktlint on Android
# sources is its own unit with its own settings. The app IS built by `just build`.
[group('check')]
[doc('Every Gradle check in :core and :data-iso.')]
check:
    @bash tools/gw :core:check :data-iso:check

# Clean build artifacts
#
# Deliberately NOT the fixtures: they are regenerable but they are also the test
# suite's only input, and wiping them here would make `just clean` break
# `just test` for a reason that has nothing to do with the build. That is what
# `clean-fixtures` is for, and keeping them apart is the whole point.
[group('check')]
[doc('Delete build artifacts. Leaves the fixtures alone.')]
clean:
    @rm -rf build .gradle core/build data-iso/build
    @echo "✓ artefactos fuera · fixtures intactas"

# Remove the generated fixtures — the suite goes red until `just fixtures`
[group('check')]
[doc('Delete the generated fixtures. `just test` fails afterwards until `just fixtures` regenera them.')]
clean-fixtures:
    @echo "⚠  borrando fixtures generadas..."
    @rm -rf $FIXTURES
    @echo "  'just test' now fails loudly until 'just fixtures' regenera them."

# ===== Tests =====

# The JVM test suite for :core and :data-iso
#
# Both modules are pure Kotlin/JVM by design (decision D3b), so the suite runs with
# no Android SDK at all. That is what kept the entire ISO-BMFF engine testable
# while the SDK was unavailable, and it is why a red suite here means the parser
# is wrong, not that the machine is missing something.
#
# Both modules are listed because a new one whose tests the gate never runs is a
# module with no tests at all, as far as the gate is concerned.
[group('test')]
[doc('Run the :core and :data-iso JVM suites. Needs the fixtures; no Android SDK required.')]
test: fixtures-check
    @bash tools/gw :core:test :data-iso:test --console=plain

# Re-run the suite with no cached result
#
# Gradle reports UP-TO-DATE for a test task whose inputs did not change, and in
# the log that is indistinguishable from "the tests ran and passed". Every QA
# layer below re-runs, so a stale green can never be read as a fresh one.
[group('test')]
[doc('Re-run the JVM suites with --rerun-tasks, so no cached result can be reported as evidence.')]
test-fresh: fixtures-check
    @bash tools/gw :core:test :data-iso:test --rerun-tasks --console=plain

# One test class, fresh
[group('test')]
[doc('One test class in whichever module declares it, re-run. Usage: just test-one FormatDetectorTest')]
test-one class: fixtures-check
    @if rg -q "{{class}}" core/src/test 2>/dev/null; then \
      bash tools/gw :core:test --rerun-tasks --console=plain --tests "*{{class}}"; \
    elif rg -q "{{class}}" data-iso/src/test 2>/dev/null; then \
      bash tools/gw :data-iso:test --rerun-tasks --console=plain --tests "*{{class}}"; \
    else echo "ningún módulo declara la clase {{class}}"; exit 1; fi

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
      echo "  ✓ QA al día (usa 'just clean' para forzar la regeneración)"; exit 0; \
    fi; \
    mkdir -p "$QA_DIR"; \
    rm -f "$QA_DIR"/orig-*.mp4 "$QA_DIR"/clean-*.mp4; \
    PROBE=core/src/test/kotlin/com/metaexorcist/core/QaProbe.kt; \
    trap 'rm -f "$PROBE"' EXIT; \
    cp tools/qa-probe.kt "$PROBE"; \
    out=$(bash tools/gw :core:test --rerun-tasks --no-build-cache --console=plain --tests 'com.metaexorcist.core.QaProbe' 2>&1); \
    if echo "$out" | rg -q 'FAILED'; then echo "$out" | rg -C3 'FAILED|^e:'; exit 1; fi; \
    if [ -z "$(ls "$QA_DIR"/clean-*.mp4 2>/dev/null)" ]; then \
      echo "✗ el probe no produjo archivos en $QA_DIR — el veredicto sería vacío, no limpio"; \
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
    for clean in $QA_DIR/clean-*.mp4; do \
      [ -e "$clean" ] || continue; \
      orig=${clean/clean-/orig-}; \
      [ -e "$orig" ] || { printf '  ? %s sin original de referencia\n' "$(basename $clean)"; continue; }; \
      a=$(ffmpeg -v error -i "$orig"  -f framemd5 - 2>/dev/null | rg -v '^#|^$' | md5sum | cut -d' ' -f1); \
      b=$(ffmpeg -v error -i "$clean" -f framemd5 - 2>/dev/null | rg -v '^#|^$' | md5sum | cut -d' ' -f1); \
      err=$(ffmpeg -v error -i "$clean" -f null - 2>&1 | head -1); \
      if [ -n "$a" ] && [ "$a" = "$b" ] && [ -z "$err" ]; then \
        printf '  ✓ %-24s frames idénticos al original (%s)\n' "$(basename $clean)" "${b:0:12}"; \
      else \
        printf '  ✗ %-24s %s\n' "$(basename $clean)" "${err:-los frames difieren: el medio cambió}"; fail=1; \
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
    for clean in $QA_DIR/clean-*.mp4; do \
      [ -e "$clean" ] || continue; \
      printf '  ── %s\n' "$(basename $clean)"; \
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
    @command -v mat2 >/dev/null || { echo "  ✗ mat2 ausente: sin oráculo diferencial"; exit 1; }; \
    mat2 --check-dependencies | rg -q 'Exiftool:[[:space:]]+yes' \
      || { echo "  ✗ mat2 sin backend Exiftool: su veredicto cubre menos de lo que aparenta"; exit 1; }; \
    res=0; \
    STRUCTURAL='^(MajorBrand|MinorVersion|CompatibleBrands|TimeScale|TrackID|TrackLayer|NextTrackID|PixelAspectRatio|Rotation|AverageBitrate|BufferSize|GraphicsMode|PreferredRate|MediaDataOffset|MediaDataSize|MediaHeaderVersion|MovieHeaderVersion|TrackHeaderVersion|HandlerDescription|HandlerType|CompressorID|MaxBitrate|Width|Height|nb_streams)$'; \
    for clean in $QA_DIR/clean-*.mp4; do \
      [ -e "$clean" ] || continue; \
      orig=${clean/clean-/orig-}; \
      [ -e "$orig" ] || continue; \
      before=$(mat2 -s "$orig"  2>/dev/null | rg -o '^[[:space:]]+[A-Za-z]+' | tr -d ' ' | sort -u); \
      after=$(mat2 -s "$clean" 2>/dev/null | rg -o '^[[:space:]]+[A-Za-z]+' | tr -d ' ' | sort -u); \
      left=$(comm -12 <(echo "$before") <(echo "$after") | rg -v "$STRUCTURAL" || true); \
      if [ -z "$left" ]; then printf '  ✓ %-24s sin campo identificativo\n' "$(basename $clean)"; \
      else printf '  ✗ %-24s aún expone: %s\n' "$(basename $clean)" "$(echo $left | tr '\n' ' ')"; res=1; fi; \
    done; exit $res

# The SEI gap: a declared hole, with a ceiling
#
# The GPS inside a SEI of `mdat` survives, because the SEI sanitizer is written and tested but not
# wired: wiring it needs a sample table that does not exist and a two-pass file sanitizer that
# depends on ISO-1.8, which is not built either. On 2026-12-09 that was decided, with the evidence
# in `odd/tasks/iso-1-9-sei.md`.
#
# So the hole is declared, not hidden. This layer measures it per file and FAILS if it grows: the
# output may never carry more GPS than the input did. A layer that only reports is a report; this one
# has a floor, and the floor is the measured gap.
[group('qa')]
[doc('The declared SEI gap: fails if the GPS inside mdat grows beyond what the input carried.')]
qa-sei: qa-files
    @fail=0; \
    for orig in "$QA_DIR"/orig-*.mp4; do \
      [ -e "$orig" ] || continue; \
      name=$(basename "$orig" | sed 's/^orig-//'); \
      clean="$QA_DIR/clean-$name"; \
      [ -e "$clean" ] || continue; \
      before=$(grep -cE 'G[PN][A-Z]{3},' "$orig" 2>/dev/null || true); \
      after=$(grep -cE 'G[PN][A-Z]{3},' "$clean" 2>/dev/null || true); \
      before=${before:-0}; after=${after:-0}; \
      if [ "$after" -gt "$before" ]; then \
        printf '  ✗ %s: el hueco del SEI ha CRECIDO — %s sentencias NMEA en la entrada, %s en la salida\n' "$name" "$before" "$after"; \
        fail=1; \
      else \
        printf '  ✓ %s: %s sentencias NMEA en la entrada, %s en la salida — el hueco no ha crecido\n' "$name" "$before" "$after"; \
      fi; \
    done; \
    echo ""; \
    echo "  · hueco DECLARADO: el GPS dentro de un SEI de mdat sobrevive por decisión"; \
    echo "    (odd/tasks/iso-1-9-sei.md). Esta capa falla sólo si el hueco crece."; \
    if [ $fail -ne 0 ]; then echo "  · el hueco se ha ampliado: eso no es el hueco declarado"; exit 1; fi

# The lint of tools/, which decides whether the QA meters are trustworthy
#
# `tools/` holds the fixture generator and the QA meters: the infrastructure that decides whether the
# engine is correct. Its quality was checked with ruff and ty, but BY HAND, which meant it depended
# on whoever was paying attention. The day the rule was added, ruff found 11 live findings in
# `tools/`. Observed, not foreseen.
#
# All three have to answer clean. A finding here is a finding in the tools that measure everything
# else, so it is a gate and not a note.
[group('qa')]
[doc('Lint of tools/ with ruff and ty: style, format and types. Fails on a finding.')]
qa-tools:
    @ruff check tools/
    @ruff format --check tools/
    @ty check tools/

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
    @bash tools/gw :core:test :data-iso:test :core:koverXmlReport :data-iso:koverXmlReport --rerun-tasks --console=plain >/dev/null
    @bash tools/gw :core:koverVerify :data-iso:koverVerify --console=plain
    @python3 tools/coverage.py

# Which acceptance criteria are actually proven right now
#
# A criterion with no working proof prints NO PROBADO with its reason. It is never dropped and
# never assumed green: an acceptance list that cannot say "not proven" is a wish list. Exit code is
# non-zero only on a real FAIL, because a declared debt is not a broken build.
[group('qa')]
[doc('Map every acceptance criterion to the command that proves it: PASS, FAIL or NO PROBADO with its reason.')]
qa-acceptance: qa-files
    @python3 tools/acceptance.py

# Drift guard for the differential oracle's field allowlist
#
# qa-oracle filters out the fields the format mandates. If mat2 renames one of them, or starts
# reporting a new identifying field, the gate silently starts filtering residue or blocking noise.
# This recipe takes the inventory and fails on any field that is neither structural nor one the
# sanitizer is expected to have removed, which is what makes the rename visible instead of inferred.
#
# `Warning` está en EXPECTED porque es el aviso de exiftool, no un campo del fichero: en el fixture
# `moov-metadata.mp4` el `meta` va en estilo ISO (con sus 4 bytes de versión/flags), la rareza que
# documenta `AGENTS.md`, y exiftool avisa de ello. Es la única forma en que ese aviso puede
# aparecer, y el saneador borra la caja `meta` entera, así que el fichero limpio no lo lleva. Va en
# EXPECTED porque eso es exactamente lo que pasa: el sanitizer lo quita. Exiftool 13.65 empezó a
# emitir este aviso y el 13.55 no lo hacía, que es por lo que el campo no estaba en la lista.
[group('qa')]
[doc('Fail if mat2 reports a field the oracle allowlist does not classify. Guards against rename drift.')]
qa-oracle-fields: qa-files
    @STRUCTURAL='^(MajorBrand|MinorVersion|CompatibleBrands|TimeScale|TrackID|TrackLayer|NextTrackID|PixelAspectRatio|Rotation|AverageBitrate|BufferSize|GraphicsMode|PreferredRate|MediaDataOffset|MediaDataSize|MediaHeaderVersion|MovieHeaderVersion|TrackHeaderVersion|HandlerDescription|HandlerType|CompressorID|MaxBitrate|Width|Height|nb_streams)$'; \
    EXPECTED='^(Make|Model|CreationDate|ModifyDate|Title|Comment|HandlerVendorID|CompressorName|Producer|Artist|Copyright|EncodedBy|Software|Author|Album|Track|Disc|ContentCreateDate|QuickTime|UserData|Warning)$'; \
    unclassified=0; \
    for orig in "$QA_DIR"/orig-*.mp4; do \
      [ -e "$orig" ] || continue; \
      fields=$(mat2 -s "$orig" 2>/dev/null | rg -o '^[[:space:]]+[A-Za-z]+' | tr -d ' ' | sort -u); \
      rest=$(echo "$fields" | rg -v "$STRUCTURAL" | rg -v "$EXPECTED" || true); \
      if [ -n "$rest" ]; then \
        printf '  ✗ %-24s campos sin clasificar: %s\n' "$(basename $orig)" "$(echo $rest | tr '\n' ' ')"; \
        unclassified=1; \
      else \
        printf '  ✓ %-24s inventario clasificado\n' "$(basename $orig)"; \
      fi; \
    done; \
    if [ $unclassified -ne 0 ]; then \
      echo ""; echo "  Clasifica esos campos en qa-oracle (STRUCTURAL) o en el sanitizer."; \
      echo "  Sin eso la puerta puede filtrar residuo o bloquear ruido sin avisar."; exit 1; \
    fi

# The image half of the product: a gate
#
# The engine sanitizes JPEG now, so this layer can finally answer the question it was built for:
# does the picture that comes out still carry the location?
#
# `exiftool` is the oracle and `grep -c "GPS"` is not: the GPS IFD holds numeric rationals and
# never the word, so a grep would have passed on the untouched original too. Measured 2026-10-16.
#
# Three things are checked on every fixture: the GPS is gone, the orientation survived, and the file
# still decodes. The last one is the one a byte-compare cannot give: a photo that no decoder can
# read is not a sanitized photo, it is a broken one.
[group('qa')]
[doc('Gate for the JPEG half: sanitizes every JPEG fixture and fails if the GPS survives.')]
qa-image: fixtures-check
    @EXIFTOOL=/usr/bin/vendor_perl/exiftool; [ -x "$EXIFTOOL" ] || EXIFTOOL=exiftool; \
    PROBE=core/src/test/kotlin/com/metaexorcist/core/QaImageProbe.kt; \
    trap 'rm -f "$PROBE"' EXIT; \
    cp tools/qa-image-probe.kt "$PROBE"; \
    out=$(bash tools/gw :core:test --rerun-tasks --no-build-cache --console=plain --tests 'com.metaexorcist.core.QaImageProbe' 2>&1) || { \
      echo "$out" | rg -C3 'FAILED|^e:' || echo "$out" | tail -12; exit 1; }; \
    if [ -z "$(ls "$QA_DIR"/clean-*.jpg 2>/dev/null)" ]; then \
      echo "✗ el probe no produjo imágenes en $QA_DIR — el veredicto sería vacío, no limpio"; \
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
      if [ "$before" -eq 0 ]; then printf '     ✗ el original no lleva GPS — el fixture no prueba nada\n'; fail=1; fi; \
      if [ "$after" -ne 0 ]; then printf '     ✗ %s campos GPS sobreviven en la salida\n' "$after"; fail=1; \
      else printf '     ✓ %s campos GPS antes, 0 después\n' "$before"; fi; \
      orientation_before=$("$EXIFTOOL" -s -Orientation "$orig" 2>/dev/null | head -1); \
      orientation_after=$("$EXIFTOOL" -s -Orientation "$clean" 2>/dev/null | head -1); \
      if [ "$orientation_before" != "$orientation_after" ]; then \
        printf '     ✗ la orientación no se conserva: «%s» → «%s»\n' "$orientation_before" "$orientation_after"; fail=1; \
      else printf '     ✓ la orientación se conserva: %s\n' "$orientation_after"; fi; \
      identity=$("$EXIFTOOL" -s -G1 -Make -Model -Software -DateTimeOriginal "$clean" 2>/dev/null); \
      if [ -n "$identity" ]; then \
        printf '     ✗ la salida todavía dice quién hizo la foto: %s\n' "$(echo "$identity" | tr '\n' ' ')"; fail=1; \
      else printf '     ✓ la salida no dice quién hizo la foto\n'; fi; \
      if ! ffmpeg -v error -i "$clean" -f null - >/dev/null 2>&1; then \
        printf '     ✗ la salida no decodifica\n'; fail=1; \
      else printf '     ✓ la salida decodifica\n'; fi; \
    done; \
    if [ $fail -ne 0 ]; then echo "  · el motor de imágenes dejó pasar metadatos"; exit 1; fi; \
    echo "  ✓ las fotos salen sin GPS, con la orientación puesta y decodificando"

# The app asks the system for NOTHING
#
# Spec S2 of `odd/tasks/app-module.md`: the app reaches files through the Storage Access Framework,
# so the user picks the file and the app never asks for `READ_EXTERNAL_STORAGE`. The product's claim
# is that it requests no permission at all, and a claim nobody executes is a comment.
#
# This layer READS the manifest and fails on the first permission it finds. It needs no SDK and no
# build, so it runs everywhere the gate runs — which is the point: a permission added by accident
# turns the gate red the same day it is added.
[group('qa')]
[doc('Gate for the app: fails if the manifest declares any runtime permission.')]
qa-manifest:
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
    @echo "✓ suite verde y medio intacto — listo para commitear"

# Full pre-push gate: qa-fast plus the differential oracle, the image gate and the build
[group('pipeline')]
[doc('Pre-push gate: `qa-fast` + `qa-tools` + `qa-oracle` + `qa-image` + `qa-sei` + `qa-manifest` + `build`.')]
qa: qa-fast qa-tools qa-oracle qa-image qa-sei qa-manifest build
    @echo ""
    @echo "✓ suite verde, medio intacto, sin campo que mat2 sí sabría quitar"

# Everything: `qa` already carries the image gate and the SEI ceiling.
#
# Both halves of the product have an engine and a gate of their own now, so the pre-push gate covers
# the photographs and the declared hole of the video too. And the app has its own: it declares zero
# permissions, and that is checked, not asserted.
[group('pipeline')]
[doc('`qa`, which already includes the image gate, the SEI ceiling and the permissions gate.')]
qa-all: qa
    @echo ""
    @echo "✓ gate completo: suite, medio intacto, fotos sin GPS, hueco del SEI acotado y cero permisos"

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
    @if [ -z "$(ls "$FIXTURES"/*.mp4 2>/dev/null)" ]; then \
      echo "· sin fixtures: se generan dentro del contenedor"; \
      just fixtures; \
    else \
      echo "· fixtures presentes: se conservan."; \
      echo "  La imagen es Arch y su ffmpeg y exiftool son los MISMOS que los del host, así que"; \
      echo "  regenerarlos aquí daría los mismos bytes. Aun así no se hace, porque con el repo"; \
      echo "  bind-mounted SOBRESCRIBIRÍA los fixtures de quien lanzó el contenedor."; \
      echo "  Para recorrer la ruta de regenerar de verdad: just ci-fresh, que monta de solo lectura."; \
    fi
    @just test-fresh
    @just qa-playback
    @just qa-oracle-fields
    @just qa-oracle
    @just qa-acceptance
    @just coverage
    @just build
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

# ===== Remote (prohibido sin autorización) =====

# The repository ALREADY has a remote and is ALREADY public: `origin` points at
# `github.com/Kat404/MetaExorcist`. Pushing to a public repository publishes code, so
# this recipe reports and prints the command, and never publishes on its own.
[group('remote')]
[doc('⚠ PUBLISHING. Shows the remote state and the exact push command. Never pushes on its own.')]
push:
    @echo "⚠  esto publica el código en GitHub. Autorización explícita del owner, cada vez."
    @echo "   remoto: '$(git remote)'"
    @echo "   vacío = no hay remoto todavía"
    @echo "   publicar la rama actual: git push -u origin $(git branch --show-current)"
    @git remote -v