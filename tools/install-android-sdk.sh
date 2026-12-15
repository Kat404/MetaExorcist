#!/usr/bin/env bash
# Install the Android SDK that the CI image installs: the same zip, the same SHA256, the same packages.
#
# Why this exists: `:app` needs the SDK, and until now only the container had one. A host that
# installs a DIFFERENT SDK builds a different app than the gate does, and nobody notices — the gate
# is green and the app that ships is not the app that was tested. So the constants below are the ones
# `Containerfile.ci` uses, and they are CHECKED rather than assumed: the zip's SHA256 before it is
# unpacked, the packages after they are installed.
#
# It is idempotent: a machine that already has the pinned SDK does nothing and says so. It never
# asks anything: the licenses are accepted BEFORE installing for legacy compatibility, although
# command-line tools 24.0 made the option a no-op while its Android CLI delegate handles the terms.
#
# It writes inside the SDK directory and inside `local.properties` (which is gitignored). The
# Android CLI that 24.0's sdkmanager wrapper downloads on first use is pointed at a temporary HOME
# inside the SDK work directory, so it never lands in ~/.android, and that directory is removed with
# the work directory on exit.
set -euo pipefail

cd "$(dirname "$0")/.."

# ── The same SDK the CI image installs ──────────────────────────────────────
BUILD=17093898                                # the cmdline-tools build, which is the 24.0
CMDLINE_TOOLS_REVISION=24.0                   # the revision that build unpacks to
ZIP_NAME="commandlinetools-linux-${BUILD}_latest.zip"
ZIP_URL="https://dl.google.com/android/repository/${ZIP_NAME}"
ZIP_SHA256=c71a5ad028f8cd0ed744b0876beb0007f93d082a7ba3e215685bb2b6420da9d3
PACKAGES=("platform-tools" "platforms;android-36" "build-tools;36.0.0")

say() { printf '  %s\n' "$*"; }

# A path that came from a file or from the environment is printed to a terminal: control characters
# would let it rewrite the very line that reports what happened.
printable() { printf '%s' "$1" | tr -d '\000-\010\013-\037\177'; }

need() {
    command -v "$1" >/dev/null 2>&1 || {
        echo "✗ '$1' is missing — $2"
        exit 2
    }
}

work=""
tmp=""
staging=""
upgrade_backup=""
new_packages=""
package_backups=""
keep_work=0
cleanup() {
    local status=$? path backup
    if [ "$status" -ne 0 ] && [ -n "$upgrade_backup" ] &&
        { [ -d "$upgrade_backup" ] || [ -L "$upgrade_backup" ]; }; then
        if rm -rf "$SDK_ROOT/cmdline-tools/latest" && mv "$upgrade_backup" "$SDK_ROOT/cmdline-tools/latest"; then
            upgrade_backup=""
        else
            keep_work=1
            echo "WARNING: could not restore the previous command-line tools; backup kept at $upgrade_backup" >&2
        fi
    fi
    if [ "$status" -ne 0 ] && [ -n "$new_packages" ]; then
        while IFS= read -r path; do
            [ -n "$path" ] && rm -rf "$SDK_ROOT/$path"
        done <<< "$new_packages"
    fi
    if [ "$status" -ne 0 ] && [ -n "$package_backups" ]; then
        while IFS='|' read -r path backup; do
            if [ -n "$path" ] && [ -n "$backup" ] && [ -e "$backup" -o -L "$backup" ]; then
                rm -rf "$SDK_ROOT/$path"
                if ! mv "$backup" "$SDK_ROOT/$path"; then
                    keep_work=1
                    echo "WARNING: could not restore package $path; backup kept at $backup" >&2
                fi
            fi
        done <<< "$package_backups"
    fi
    [ -n "$staging" ] && rm -rf "$staging"
    [ -n "$work" ] && [ "$keep_work" -eq 0 ] && rm -rf "$work"
    [ -n "$tmp" ] && rm -f "$tmp"
    return 0
}
trap cleanup EXIT

# ── The parity with the CI image is checked, not asserted ────────────────────
# The checksum below has to be the one the image uses for the command-line tools. If the two drift,
# the host installs one SDK and the gate installs another, and the only symptom is a green gate over
# an app nobody tested. The checksum is read from the line that follows the download URL, so a second
# checksum in that file cannot be mistaken for this one.
if [ -f Containerfile.ci ]; then
    ci_sha=$(grep -A3 'commandlinetools-linux' Containerfile.ci | grep -oE '[0-9a-f]{64}' | head -1 || true)
    if [ -z "$ci_sha" ]; then
        say "WARNING: the SHA256 of the command-line tools could not be read from Containerfile.ci —"
        say "  the parity with the gate is NOT checked on this machine"
    elif [ "$ci_sha" != "$ZIP_SHA256" ]; then
        echo "✗ the SHA256 of the command-line tools in Containerfile.ci is not the one in this script"
        echo "  — the host and the gate would install different SDKs. They have to agree."
        exit 1
    fi
else
    say "WARNING: Containerfile.ci is not here — the parity with the gate is NOT checked on this machine"
fi

# ── The developer's SDK pointer ─────────────────────────────────────────────
# Gradle reads `local.properties` as a Java properties file, where `sdk.dir = <path>`,
# `sdk.dir : <path>` and a leading space are all the same key. The reader and the writer have to
# agree on WHICH lines are that key: if the writer deletes a key the reader cannot see, the pointer
# is replaced without anybody being told.
sdk_dir_of() {
    # `|| true` on purpose: an unreadable file simply means "no pointer found here". The write path
    # is the one that has to know the file cannot be read, and it checks that with awk.
    #
    # The separator is the one java.util.Properties uses: `=`, `:` or whitespace. LAST match wins,
    # because that is what a Java properties file does: a file with two `sdk.dir` keys is read with
    # the second one, and the recipe has to resolve the same SDK the build does.
    sed -n -E 's/^[[:space:]]*sdk\.dir([[:space:]]*[=:][[:space:]]*|[[:space:]]+)//p' local.properties 2>/dev/null | tail -1 || true
}

# ── Where the SDK is ────────────────────────────────────────────────────────
# The same order `just doctor` reads, because the two have to agree: the build reads `sdk.dir` from
# local.properties and falls back to the environment, so the SDK has to live where the build looks.
sdk_candidates() {
    printf '%s\n' \
        "$(sdk_dir_of)" \
        "${ANDROID_SDK_ROOT:-}" \
        "${ANDROID_HOME:-}" \
        "$HOME/.local/share/android-sdk"
}

# An installed SDK is recognised in ANY of the standard layouts: the canonical `cmdline-tools/latest`
# that the CI image uses, and the versioned `cmdline-tools/<version>` that unpacking the archive by
# hand leaves behind. Counting only one of them as "installed" would download a second SDK.
sdkmanager_of() {
    local root="$1" candidate
    if [ -x "$root/cmdline-tools/latest/bin/sdkmanager" ]; then
        printf '%s\n' "$root/cmdline-tools/latest/bin/sdkmanager"
        return 0
    fi
    for candidate in "$root"/cmdline-tools/*/bin/sdkmanager; do
        if [ -x "$candidate" ]; then
            printf '%s\n' "$candidate"
            return 0
        fi
    done
    return 1
}

# A package is there when it has its `source.properties`: a directory that a half-finished install
# left behind is not a package.
package_ok() { [ -f "$1/$2/source.properties" ]; }

# The pinned revision of the installed command-line tools, read from source.properties rather than
# from `sdkmanager --version`: in 24.0 that runs the Android CLI delegate (a 184 MB download into
# HOME on first use) and reports the delegate's version, not the command-line tools' revision.
cmdline_tools_revision_of() {
    local mgr="$1" props rev
    props="$(dirname "$(dirname "$mgr")")/source.properties"
    [ -f "$props" ] || return 1
    rev=$(sed -n 's/^Pkg\.Revision=//p' "$props" 2>/dev/null | head -1 | tr -d '\r')
    [ -n "$rev" ] || return 1
    printf '%s\n' "$rev"
}

SDK_ROOT=""
SDKMANAGER=""
while read -r candidate; do
    [ -n "$candidate" ] || continue
    if mgr=$(sdkmanager_of "$candidate"); then
        SDK_ROOT="$candidate"
        SDKMANAGER="$mgr"
        break
    fi
done < <(sdk_candidates)

# Nothing holds an SDK yet. The developer's own pointer wins whenever its directory EXISTS: the SDK
# goes where the build looks, and the pointer is not touched.
if [ -z "$SDK_ROOT" ]; then
    configured=$(sdk_dir_of)
    if [ -n "$configured" ] && [ -d "$configured" ]; then
        SDK_ROOT="$configured"
    else
        SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/.local/share/android-sdk}}"
    fi
fi

case "$SDK_ROOT" in
    "" | "/")
        echo "✗ refusing to install the SDK into '$SDK_ROOT'"
        exit 2
        ;;
esac

# The SDK is usable when the pinned command-line tools and the three packages are there. An old
# command-line-tools revision is not "installed": it has to be upgraded even if every package exists.
installed() {
    local mgr rev
    mgr=$(sdkmanager_of "$SDK_ROOT") || return 1
    rev=$(cmdline_tools_revision_of "$mgr" || true)
    [ "$rev" = "$CMDLINE_TOOLS_REVISION" ] &&
    package_ok "$SDK_ROOT" platforms/android-36 &&
    package_ok "$SDK_ROOT" build-tools/36.0.0 &&
    package_ok "$SDK_ROOT" platform-tools
}

# ── Leave `local.properties` pointing at it ─────────────────────────────────
# `local.properties` is what Gradle reads, and it is gitignored. Its other keys are KEPT: a recipe
# that wipes the developer's file is a recipe that breaks their machine.
#
# The temporary file is created IN THE SAME DIRECTORY as the file it replaces on purpose: a `mv`
# across two filesystems is a copy plus a delete, and an interruption in the middle leaves the
# developer's file truncated.
write_local_properties() {
    local current target
    current=$(sdk_dir_of)
    [ "$current" = "$SDK_ROOT" ] && return 0

    # A symlinked file is written THROUGH the link: replacing the link itself would detach the
    # developer's shared configuration from its target.
    target="local.properties"
    if [ -L local.properties ]; then
        target=$(realpath local.properties)
    fi

    tmp=$(mktemp "$(dirname "$target")/.local.properties.XXXXXX")
    if [ -f "$target" ]; then
        # awk exits non-zero when it cannot READ the file, and that has to stop the script: the
        # alternative is overwriting the developer's settings with a single key.
        if ! awk '!/^[[:space:]]*sdk\.dir([[:space:]]*[=:]|[[:space:]])/' "$target" > "$tmp"; then
            rm -f "$tmp"
            tmp=""
            echo "✗ cannot read $target — refusing to overwrite it"
            exit 1
        fi
        # The mode of the developer's file is kept: `mktemp` creates 600, and a properties file that
        # was 644 does not have to become 600.
        chmod --reference="$target" "$tmp" 2>/dev/null || true
    fi
    # A backslash is an escape in the properties format, so it has to be escaped on the way in.
    printf 'sdk.dir=%s\n' "$(printf '%s' "$SDK_ROOT" | sed 's/\\/\\\\/g')" >> "$tmp"
    mv -f "$tmp" "$target"
    tmp=""

    # A pointer that changes is printed with its old value: a substitution the operator cannot see
    # is a substitution they cannot undo.
    if [ -n "$current" ]; then
        say "sdk.dir was '$(printable "$current")' — it now points at '$(printable "$SDK_ROOT")'"
    else
        say "local.properties -> sdk.dir=$(printable "$SDK_ROOT")"
    fi
}

echo "── Android SDK ──"

if installed; then
    say "already installed at $(printable "${SDK_ROOT/#$HOME/\~}") — nothing to do"
else
    need timeout "the install steps are bounded with timeout"

    # The work directory lives INSIDE the SDK root on purpose: the same filesystem turns the moves
    # below into renames — atomic, and nothing half-written — and a small TMPDIR (a tmpfs is a common
    # one) cannot hold a 172 MB archive. It also holds the temporary HOME for the Android CLI that
    # 24.0's sdkmanager downloads on first use, so that download never lands in ~/.android.
    mkdir -p "$SDK_ROOT" 2>/dev/null || {
        echo "✗ cannot create '$SDK_ROOT' — the SDK has to live in a directory you can write to"
        echo "  (point ANDROID_SDK_ROOT at a writable one)"
        exit 2
    }
    if [ ! -w "$SDK_ROOT" ]; then
        echo "✗ '$SDK_ROOT' is not writable — the SDK has to live in a directory you can write to"
        echo "  (point ANDROID_SDK_ROOT at a writable one)"
        exit 2
    fi
    work=$(mktemp -d "$SDK_ROOT/.install-XXXXXX")
    mkdir -p "$work/home/.android"

    if [ -z "$SDKMANAGER" ]; then
        SDKMANAGER=$(sdkmanager_of "$SDK_ROOT" || true)
    fi

    current_rev=""
    if [ -n "$SDKMANAGER" ]; then
        current_rev=$(cmdline_tools_revision_of "$SDKMANAGER" || true)
    fi

    if [ -n "$SDKMANAGER" ] && [ "$current_rev" = "$CMDLINE_TOOLS_REVISION" ]; then
        # The pinned command-line tools are there but something else is missing. Re-downloading
        # 172 MB to fix a missing package would be absurd, so they are reused.
        say "reusing the command-line tools already at $(printable "${SDK_ROOT/#$HOME/\~}")"
    else
        if [ -n "$SDKMANAGER" ]; then
            say "upgrading command-line tools from ${current_rev:-unknown} to $CMDLINE_TOOLS_REVISION"
        fi
        need curl "the command-line tools are downloaded with curl"
        need unzip "the command-line tools are unpacked with unzip"
        need sha256sum "the SHA256 of the archive is checked with sha256sum"

        # The zip lying in the repo root is used when it is there: it is 172 MB and it is already on
        # the disk, so copying it somewhere else would be pure waste. It is NOT a requirement — a
        # clean machine has no repo, so it downloads it.
        if [ -f "./$ZIP_NAME" ]; then
            zip="./$ZIP_NAME"
            say "using the zip already in the repo root"
        else
            zip="$work/$ZIP_NAME"
            say "downloading $ZIP_URL"
            curl -fsSL --retry 3 --retry-delay 2 --connect-timeout 30 --max-time 1800 -o "$zip" "$ZIP_URL"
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
        # Run package setup from the staged 24.0 tools while the old `latest` stays in place: a
        # failed upgrade must leave the prior SDK usable and retryable. The swap happens only after
        # the package command succeeds.
        staging="$work/unpacked/cmdline-tools"
        SDKMANAGER="$staging/bin/sdkmanager"
    fi

    # The licenses are accepted BEFORE installing, and in BOTH paths. The command-line tools can
    # already be there with a package missing, and `sdkmanager` refuses to install a package whose
    # license is not accepted — it reads the answer from stdin, and with no answer it installs
    # nothing and still exits zero.
    # Only install packages that are missing: an upgrade of complete tools must not mutate existing
    # packages before the swap, so a rollback can restore the previous SDK exactly. Paths created
    # during a failed run are removed by cleanup.
    missing_packages=()
    backup_index=0
    for pkg in "${PACKAGES[@]}"; do
        pkg_path="${pkg//;/\/}"
        if package_ok "$SDK_ROOT" "$pkg_path"; then
            continue
        fi
        missing_packages+=("$pkg")
        if [ -e "$SDK_ROOT/$pkg_path" ] || [ -L "$SDK_ROOT/$pkg_path" ]; then
            # A pre-existing incomplete package is repaired, not deleted on failure: move it aside
            # and restore it from cleanup if the license or package step fails.
            backup="$work/package-backup-$backup_index"
            backup_index=$((backup_index + 1))
            mv "$SDK_ROOT/$pkg_path" "$backup"
            package_backups="${package_backups}${pkg_path}|${backup}"$'\n'
        else
            new_packages="${new_packages}${pkg_path}"$'\n'
        fi
    done

    say "accepting the licenses"
    # 24.0 reports that `--licenses` is no longer needed and exits before its Android CLI delegate,
    # so this is a no-op kept for compatibility with older pinned tools. `yes` dies of SIGPIPE the
    # moment `sdkmanager` stops reading, and with `pipefail` that SIGPIPE would look like a failed
    # license step. Pipefail is off for this one command, so the exit code that counts —
    # sdkmanager's — is the one that is checked.
    # ANDROID_USER_HOME keeps the 24.0 bootstrap inside the work directory even if the caller
    # exported that variable pointing elsewhere; HOME alone is not enough.
    set +o pipefail
    yes | HOME="$work/home" ANDROID_USER_HOME="$work/home/.android" timeout 300 "$SDKMANAGER" \
        --licenses --sdk_root="$SDK_ROOT" > /dev/null || lic=$?
    set -o pipefail
    if [ "${lic:-0}" -ne 0 ]; then
        echo "✗ the licenses could not be accepted — the packages will not be installed"
        exit 1
    fi

    if [ "${#missing_packages[@]}" -gt 0 ]; then
        say "installing: ${missing_packages[*]}"
        # stdin is /dev/null: the licenses were accepted above, so `sdkmanager` has nothing to ask. If it
        # asks anyway, it reads EOF and fails loudly instead of hanging the recipe on a question.
        # HOME and ANDROID_USER_HOME are temporary ones created with the work directory, so the
        # Android CLI delegate that 24.0 downloads on first use stays inside the SDK work directory.
        if ! HOME="$work/home" ANDROID_USER_HOME="$work/home/.android" timeout 3600 "$SDKMANAGER" \
            "${missing_packages[@]}" --sdk_root="$SDK_ROOT" < /dev/null; then
            echo "✗ the packages could not be installed — the previous SDK tools were left in place"
            echo "  (re-run 'just sdk' to retry the upgrade; the previous tools remain usable until it succeeds)"
            exit 1
        fi
    else
        say "packages already present — keeping them"
    fi

    if [ -n "$staging" ]; then
        # Package setup succeeded: now replace the old tools, keeping the previous ones in the work
        # directory until the whole script succeeds so cleanup can restore them on a later failure.
        if [ -d "$SDK_ROOT/cmdline-tools/latest" ] || [ -L "$SDK_ROOT/cmdline-tools/latest" ]; then
            mv "$SDK_ROOT/cmdline-tools/latest" "$work/old-latest"
            upgrade_backup="$work/old-latest"
        fi
        if ! mv "$staging" "$SDK_ROOT/cmdline-tools/latest"; then
            echo "✗ the command-line tools could not be installed"
            exit 1
        fi
        staging=""
        SDKMANAGER="$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager"
    fi
fi

# ── Verify what was installed ───────────────────────────────────────────────
for pkg in platforms/android-36 build-tools/36.0.0 platform-tools; do
    if ! package_ok "$SDK_ROOT" "$pkg"; then
        echo "✗ $pkg is missing after the install — the SDK is not usable"
        exit 1
    fi
done

# The command-line tools that ended up installed have to be the pinned ones, or the host builds a
# different app than the gate does.
installed_rev=$(cmdline_tools_revision_of "$SDKMANAGER" || true)
if [ -n "$installed_rev" ] && [ "$installed_rev" != "$CMDLINE_TOOLS_REVISION" ]; then
    say "WARNING: the command-line tools installed are $installed_rev, and the CI image installs $CMDLINE_TOOLS_REVISION"
fi

write_local_properties

for pkg in cmdline-tools/latest platforms/android-36 build-tools/36.0.0 platform-tools; do
    props="$SDK_ROOT/$pkg/source.properties"
    [ -f "$props" ] || continue
    rev=$(grep -m1 '^Pkg.Revision' "$props" | cut -d= -f2)
    api=$(grep -m1 '^AndroidVersion.ApiLevel' "$props" | cut -d= -f2 || true)
    if [ -n "$api" ]; then say "$pkg — revision $rev, API $api"; else say "$pkg — revision $rev"; fi
done
say "local.properties -> sdk.dir=$(printable "$SDK_ROOT")"
echo "✓ the Android SDK is ready: bash tools/gw :app:assembleDebug"
