#!/usr/bin/env bash
# The installer's contract, executed. No network and no real SDK: the command-line tools are a stub
# and everything else is a temporary directory. The script runs from a COPY of itself, so the
# `local.properties` it writes is the scratch one and never the developer's.
set -uo pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# The installer's candidate list reads ANDROID_SDK_ROOT and ANDROID_HOME BEFORE the home default, so
# the harness clears them. An ambient SDK would win over the stub: the checksum case would never
# reach the checksum, and the test would write licences and packages into the developer's real SDK.
unset ANDROID_SDK_ROOT ANDROID_HOME

fail=0
ok() { printf '  ✓ %s\n' "$1"; }
bad() { printf '  ✗ %s\n' "$1"; fail=1; }
is() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 — esperado '$3', obtenido '$2'"; fi; }

# A scratch "repo": the installer works from ITS OWN root, so the copy gets its own local.properties.
new_repo() {
    local repo="$WORK/repo-$1"
    mkdir -p "$repo/tools"
    cp "$REPO/tools/install-android-sdk.sh" "$repo/tools/"
    printf '%s\n' "$repo"
}

# A stub sdkmanager: it records what it was asked and pretends to install.
stub_sdk() {  # $1 = sdk root, $2 = layout directory name, $3 = cmdline-tools revision (default 24.0)
    mkdir -p "$1/cmdline-tools/$2/bin"
    printf 'Pkg.Revision=%s\n' "${3:-24.0}" > "$1/cmdline-tools/$2/source.properties"
    cat > "$1/cmdline-tools/$2/bin/sdkmanager" <<'EOS'
#!/usr/bin/env bash
root="$(cd "$(dirname "$0")/../../.." && pwd)"
echo "$*" >> "$root/sdkmanager.log"
case "${1:-}" in
    --licenses) mkdir -p "$root/licenses"; touch "$root/licenses/android-sdk-license" ;;
    --version) echo "24.0" ;;
    *) [ -n "${STUB_INSTALLS_NOTHING:-}" ] && exit 0
       for p in platforms/android-36 build-tools/36.0.0 platform-tools; do
           mkdir -p "$root/$p"
           printf 'Pkg.Revision=1\n' > "$root/$p/source.properties"
       done ;;
esac
exit 0
EOS
    chmod +x "$1/cmdline-tools/$2/bin/sdkmanager"
}

stub_packages() {
    for p in platforms/android-36 build-tools/36.0.0 platform-tools; do
        mkdir -p "$1/$p"
        printf 'Pkg.Revision=1\n' > "$1/$p/source.properties"
    done
}

echo "── el instalador ──"

# 1. The licenses are accepted BEFORE the install, and in the reuse path too: the command-line tools
#    can already be there with a package missing, and sdkmanager installs nothing without them.
repo=$(new_repo reuse); sdk="$repo/sdk"
stub_sdk "$sdk" latest
printf 'sdk.dir=%s\n' "$sdk" > "$repo/local.properties"
out=$(cd "$repo" && bash tools/install-android-sdk.sh 2>&1); rc=$?
is "el resultado es 0" "$rc" "0"
case "$(sed -n 1p "$sdk/sdkmanager.log")" in
    --licenses*) ok "las licencias se aceptan primero" ;;
    *) bad "las licencias se aceptan primero" ;;
esac
case "$(sed -n 2p "$sdk/sdkmanager.log")" in
    *platforms*) ok "después instala los paquetes" ;;
    *) bad "después instala los paquetes" ;;
esac
if [ -f "$sdk/licenses/android-sdk-license" ]; then ok "las licencias quedan aceptadas"; else bad "las licencias quedan aceptadas"; fi
if [ -f "$sdk/platforms/android-36/source.properties" ]; then ok "los paquetes quedan instalados"; else bad "los paquetes quedan instalados"; fi

# 2. An SDK in a versioned layout, pointed at with a spaced key, is the SDK: nothing is downloaded,
#    the pointer is not touched, and the recipe says so.
repo=$(new_repo versioned); sdk="$repo/sdk"
stub_sdk "$sdk" 12.0
stub_packages "$sdk"
printf 'sdk.dir = %s\n' "$sdk" > "$repo/local.properties"
before=$(sha256sum "$repo/local.properties" | cut -d' ' -f1)
out=$(cd "$repo" && bash tools/install-android-sdk.sh 2>&1); rc=$?
is "el resultado es 0" "$rc" "0"
case "$out" in *"already installed"*) ok "reconoce el layout versionado y el puntero con espacios" ;; *) bad "reconoce el layout versionado y el puntero con espacios" ;; esac
case "$out" in *downloading*) bad "no descarga" ;; *) ok "no descarga" ;; esac
is "no toca local.properties" "$(sha256sum "$repo/local.properties" | cut -d' ' -f1)" "$before"

# 3. A pointer that changes is announced with its old value.
repo=$(new_repo announce); sdk="$repo/sdk"
stub_sdk "$sdk" latest
stub_packages "$sdk"
mkdir -p "$repo/empty"
printf 'sdk.dir=%s\n' "$repo/empty" > "$repo/local.properties"
home="$WORK/home-announce"; mkdir -p "$home"
stub_sdk "$home/.local/share/android-sdk" latest
stub_packages "$home/.local/share/android-sdk"
out=$(cd "$repo" && HOME="$home" bash tools/install-android-sdk.sh 2>&1)
case "$out" in *"sdk.dir was"*) ok "anuncia el puntero que cambia" ;; *) bad "anuncia el puntero que cambia" ;; esac
case "$out" in *downloading*) bad "no descarga un segundo SDK" ;; *) ok "no descarga un segundo SDK" ;; esac

# 4. An unreadable local.properties is a failure, and the file is not modified.
#
# `chmod 000` does not stop root from reading a file, and a container gate often runs as root, so
# this case is skipped there: the gate must not turn red for the uid it happens to run under.
if [ "$(id -u)" -eq 0 ]; then
    echo "  · the unreadable case is skipped: root reads a 000-mode file"
else
    repo=$(new_repo unreadable)
    printf 'foo=bar\nsdk.dir=/old/path\n' > "$repo/local.properties"
    home="$WORK/home-unreadable"; mkdir -p "$home"
    stub_sdk "$home/.local/share/android-sdk" latest
    stub_packages "$home/.local/share/android-sdk"
    before=$(sha256sum "$repo/local.properties" | cut -d' ' -f1)
    chmod 000 "$repo/local.properties"
    out=$(cd "$repo" && HOME="$home" bash tools/install-android-sdk.sh 2>&1); rc=$?
    chmod 644 "$repo/local.properties"
    if [ "$rc" -ne 0 ]; then ok "falla con el puntero ilegible"; else bad "falla con el puntero ilegible"; fi
    is "no modifica el fichero" "$(sha256sum "$repo/local.properties" | cut -d' ' -f1)" "$before"
fi

# 5. The case that started all of this: sdkmanager installs nothing and still exits zero. The
#    installer has to notice, because the SDK is not usable and the operator is told so.
repo=$(new_repo nothing); sdk="$repo/sdk"
stub_sdk "$sdk" latest
printf 'sdk.dir=%s\n' "$sdk" > "$repo/local.properties"
out=$(cd "$repo" && STUB_INSTALLS_NOTHING=1 bash tools/install-android-sdk.sh 2>&1); rc=$?
if [ "$rc" -ne 0 ]; then ok "falla cuando no se instala nada"; else bad "falla cuando no se instala nada"; fi
case "$out" in *"is missing after the install"*) ok "dice que falta el paquete" ;; *) bad "dice que falta el paquete" ;; esac

# 5. The checksum gate: a zip that is not the pinned one is refused, and nothing is unpacked.
repo=$(new_repo checksum)
printf 'this is not the archive' > "$repo/commandlinetools-linux-17093898_latest.zip"
home="$WORK/home-checksum"; mkdir -p "$home"
out=$(cd "$repo" && HOME="$home" bash tools/install-android-sdk.sh 2>&1); rc=$?
is "rechaza el zip" "$rc" "1"
case "$out" in *"does not match the pinned SHA256"*) ok "lo dice" ;; *) bad "lo dice" ;; esac
if [ -d "$home/.local/share/android-sdk/cmdline-tools" ]; then bad "no descomprime nada"; else ok "no descomprime nada"; fi

# 6. The doctor and the recipe look at the same SDK, and the doctor reads its revision from
#    source.properties instead of invoking sdkmanager (which in 24.0 would download Android CLI).
if command -v just >/dev/null 2>&1; then
    repo=$(new_repo doctor); sdk="$repo/sdk"
    stub_sdk "$sdk" latest
    stub_packages "$sdk"
    printf 'sdk.dir=%s\n' "$sdk" > "$repo/local.properties"
    cp "$REPO/justfile" "$repo/justfile"
    out=$(cd "$repo" && just doctor 2>&1 || true)
    case "$out" in *"✓ sdk"*"cmdline-tools 24.0"*) ok "el doctor ve el mismo SDK y la revisión 24.0" ;; *) bad "el doctor ve el mismo SDK y la revisión 24.0" ;; esac
    if [ ! -f "$sdk/sdkmanager.log" ]; then
        ok "el doctor no invoca sdkmanager"
    else
        bad "el doctor no invoca sdkmanager"
    fi
fi

# 7. An installed old cmdline-tools revision is not "already installed": it has to be replaced,
#    even with every package present. A wrong zip refuses the upgrade instead of claiming success.
repo=$(new_repo stale-tools); sdk="$repo/sdk"
stub_sdk "$sdk" latest 22.0
stub_packages "$sdk"
printf 'sdk.dir=%s\n' "$sdk" > "$repo/local.properties"
printf 'not the new archive' > "$repo/commandlinetools-linux-17093898_latest.zip"
home="$WORK/home-stale-tools"; mkdir -p "$home"
out=$(cd "$repo" && HOME="$home" bash tools/install-android-sdk.sh 2>&1); rc=$?
is "rechaza el zip incorrecto al actualizar" "$rc" "1"
case "$out" in *"upgrading command-line tools from 22.0 to 24.0"*) ok "detecta la revisión vieja y no la da por instalada" ;; *) bad "detecta la revisión vieja y no la da por instalada" ;; esac
case "$out" in *"does not match the pinned SHA256"*) ok "rechaza el zip incorrecto en la actualización" ;; *) bad "rechaza el zip incorrecto en la actualización" ;; esac
case "$out" in *"already installed"*) bad "no debería decir already installed" ;; *) ok "no se declara instalada en la actualización" ;; esac

echo
if [ "$fail" -eq 0 ]; then
    echo "✓ el contrato del instalador se cumple"
else
    echo "✗ el contrato del instalador NO se cumple"
fi
exit "$fail"
