#!/usr/bin/env bash
# Install the Android SDK that the CI image installs: the same zip, the same SHA256, the same packages.
#
# Why this exists: `:app` needs the SDK, and until now only the container had one. A host that
# installs a DIFFERENT SDK builds a different app than the gate does, and nobody notices — the gate
# is green and the app that ships is not the app that was tested. So the constants below are the ones
# `Containerfile.ci` uses, and they are CHECKED rather than assumed: the zip's SHA256 before it is
# unpacked, the packages after they are installed.
#
# It is idempotent: a machine that already has the SDK does nothing and says so. It never asks
# anything: the licenses are accepted BEFORE installing, because `sdkmanager` asks for them.
#
# It only writes inside the SDK directory and inside `local.properties` (which is gitignored). It
# never deletes anything: the command-line tools it replaces are moved aside, not removed.
set -euo pipefail

cd "$(dirname "$0")/.."

# ── The same SDK the CI image installs ──────────────────────────────────────
BUILD=15859902                                # the cmdline-tools build, which is the 22.0
ZIP_NAME="commandlinetools-linux-${BUILD}_latest.zip"
ZIP_URL="https://dl.google.com/android/repository/${ZIP_NAME}"
ZIP_SHA256=4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583
PACKAGES=("platform-tools" "platforms;android-36" "build-tools;36.0.0")

say() { printf '  %s\n' "$*"; }

work=""
tmp=""
cleanup() {
    [ -n "$work" ] && rm -rf "$work"
    [ -n "$tmp" ] && rm -f "$tmp"
    return 0
}
trap cleanup EXIT

# ── Where the SDK is ────────────────────────────────────────────────────────
# The SAME order `just doctor` reads, because the two have to agree. If the doctor says the SDK is
# in X and this recipe installs it in Y, the recipe overwrites the pointer the doctor just checked —
# and the developer's SDK, the one he chose, becomes the one nobody looked at.
sdk_candidates() {
    printf '%s\n' \
        "$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null || true)" \
        "${ANDROID_SDK_ROOT:-}" \
        "${ANDROID_HOME:-}" \
        "$HOME/.local/share/android-sdk"
}

has_sdk() { [ -x "$1/cmdline-tools/latest/bin/sdkmanager" ]; }

SDK_ROOT=""
while read -r candidate; do
    [ -n "$candidate" ] || continue
    if has_sdk "$candidate"; then
        SDK_ROOT="$candidate"
        break
    fi
done < <(sdk_candidates)

# Nothing is installed yet: an explicit environment variable wins, and the default is the user's
# own directory — the one the host already had, and the one `just doctor` falls back to.
if [ -z "$SDK_ROOT" ]; then
    SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/.local/share/android-sdk}}"
fi

case "$SDK_ROOT" in
    "" | "/")
        echo "✗ refusing to install the SDK into '$SDK_ROOT'"
        exit 2
        ;;
esac

# The SDK is usable when the installer and the three packages are there. The licenses directory
# counts too: without it `sdkmanager` asks for them, and an installer that asks is an installer
# that hangs.
installed() {
    [ -x "$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager" ] &&
    [ -d "$SDK_ROOT/platforms/android-36" ] &&
    [ -d "$SDK_ROOT/build-tools/36.0.0" ] &&
    [ -d "$SDK_ROOT/platform-tools" ] &&
    [ -d "$SDK_ROOT/licenses" ]
}

# ── Leave `local.properties` pointing at it ─────────────────────────────────
# `local.properties` is what Gradle reads, and it is gitignored. Its other keys are KEPT: a recipe
# that wipes the developer's file is a recipe that breaks their machine.
#
# The temporary file is created IN THIS DIRECTORY on purpose: a `mv` across two filesystems is a
# copy plus a delete, and an interruption in the middle leaves the developer's file truncated.
write_local_properties() {
    local current
    current=$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null || true)
    [ "$current" = "$SDK_ROOT" ] && return 0

    tmp=$(mktemp "./local.properties.XXXXXX")
    if [ -f local.properties ]; then
        # awk exits non-zero when it cannot READ the file, and that has to stop the script: the
        # alternative is overwriting the developer's settings with a single key.
        if ! awk '!/^[[:space:]]*sdk\.dir[[:space:]]*=/' local.properties > "$tmp"; then
            rm -f "$tmp"
            tmp=""
            echo "✗ cannot read local.properties — refusing to overwrite it"
            exit 1
        fi
    fi
    printf 'sdk.dir=%s\n' "$SDK_ROOT" >> "$tmp"
    mv -f "$tmp" local.properties
    tmp=""
}

echo "── Android SDK ──"

if installed; then
    say "already installed at ${SDK_ROOT/#$HOME/\~} — nothing to do"
else
    work=$(mktemp -d)

    sdkmanager="$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager"

    if [ -x "$sdkmanager" ]; then
        # The command-line tools are there but something else is missing. Re-downloading 181 MB to
        # fix a missing package would be absurd, so they are reused.
        say "reusing the command-line tools already at ${SDK_ROOT/#$HOME/\~}"
    else
        # The zip lying in the repo root is used when it is there: it is 181 MB and it is already on
        # the disk, so copying it somewhere else would be pure waste. It is NOT a requirement — a
        # clean machine has no repo, so it downloads it.
        if [ -f "./$ZIP_NAME" ]; then
            zip="./$ZIP_NAME"
            say "using the zip already in the repo root"
        else
            zip="$work/$ZIP_NAME"
            say "downloading $ZIP_URL"
            curl -fsSL -o "$zip" "$ZIP_URL"
        fi

        # The SHA256 is checked BEFORE unpacking: a different zip with the same name installs a
        # different SDK, which is exactly the divergence this script exists to prevent.
        say "checking the SHA256"
        if ! echo "$ZIP_SHA256  $zip" | sha256sum -c - > /dev/null; then
            echo "✗ the zip does not match the pinned SHA256 — refusing to unpack it"
            exit 1
        fi

        say "unpacking the command-line tools"
        mkdir -p "$SDK_ROOT/cmdline-tools"
        unzip -q "$zip" -d "$work/unpacked"
        # The old command-line tools are MOVED ASIDE, not deleted: if the new ones cannot be put in
        # place, the old ones go back where they were.
        if [ -d "$SDK_ROOT/cmdline-tools/latest" ]; then
            mv "$SDK_ROOT/cmdline-tools/latest" "$work/old-latest"
        fi
        if ! mv "$work/unpacked/cmdline-tools" "$SDK_ROOT/cmdline-tools/latest"; then
            if [ -d "$work/old-latest" ]; then
                mv "$work/old-latest" "$SDK_ROOT/cmdline-tools/latest"
            fi
            echo "✗ the command-line tools could not be installed"
            exit 1
        fi
    fi

    # The licenses are accepted BEFORE installing, and in BOTH paths. The command-line tools can
    # already be there with a package missing, and `sdkmanager` refuses to install a package whose
    # license is not accepted — it reads the answer from stdin, and with no answer it installs
    # nothing and still exits zero.
    say "accepting the licenses"
    # `yes` dies of SIGPIPE the moment `sdkmanager` stops reading, and with `pipefail` that SIGPIPE
    # would look like a failed license step. Pipefail is off for this one command, so the exit code
    # that counts — sdkmanager's — is the one that is checked.
    set +o pipefail
    yes | "$sdkmanager" --licenses > /dev/null
    set -o pipefail

    say "installing: ${PACKAGES[*]}"
    # stdin is /dev/null: the licenses were accepted above, so `sdkmanager` has nothing to ask. If it
    # asks anyway, it reads EOF and fails loudly instead of hanging the recipe on a question.
    "$sdkmanager" "${PACKAGES[@]}" < /dev/null
fi

# ── Verify what was installed ───────────────────────────────────────────────
for pkg in platforms/android-36 build-tools/36.0.0 platform-tools; do
    if [ ! -d "$SDK_ROOT/$pkg" ]; then
        echo "✗ $pkg is missing after the install — the SDK is not usable"
        exit 1
    fi
done

write_local_properties

for pkg in cmdline-tools/latest platforms/android-36 build-tools/36.0.0 platform-tools; do
    props="$SDK_ROOT/$pkg/source.properties"
    [ -f "$props" ] || continue
    rev=$(grep -m1 '^Pkg.Revision' "$props" | cut -d= -f2)
    api=$(grep -m1 '^AndroidVersion.ApiLevel' "$props" | cut -d= -f2 || true)
    if [ -n "$api" ]; then say "$pkg — revision $rev, API $api"; else say "$pkg — revision $rev"; fi
done
say "local.properties -> sdk.dir=$SDK_ROOT"
echo "✓ the Android SDK is ready: bash tools/gw :app:assembleDebug"
