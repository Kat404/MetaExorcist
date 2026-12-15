#!/usr/bin/env bash
# Select the QA image for the gate: reuse the published image only when its SDK revision matches
# the checkout's pin, otherwise build it from this checkout. A mismatch must not let an old
# toolchain produce a green gate for a new SDK pin.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
IMAGE="ghcr.io/$(printf '%s' "${GITHUB_REPOSITORY:?GITHUB_REPOSITORY is not set}" | tr '[:upper:]' '[:lower:]'):ci"
expected_rev=$(sed -n 's/^CMDLINE_TOOLS_REVISION=\([^[:space:]]*\).*/\1/p' "$ROOT/tools/install-android-sdk.sh" | head -1)

build=0
if podman pull "$IMAGE"; then
    digest=$(podman image inspect --format '{{.Digest}}' "$IMAGE")
    published_rev=$(podman run --rm "$IMAGE" sed -n 's/^Pkg\.Revision=//p' \
        /opt/android-sdk/cmdline-tools/latest/source.properties 2>/dev/null | tr -d '\r' | head -1 || true)
    if [ -n "$expected_rev" ] && [ "$published_rev" = "$expected_rev" ]; then
        echo "The published image, by digest: $IMAGE@$digest (SDK $published_rev)"
        echo "image=$IMAGE@$digest" >> "${GITHUB_OUTPUT:?GITHUB_OUTPUT is not set}"
    else
        echo "::warning::The published QA image has SDK ${published_rev:-unknown}, checkout pins ${expected_rev:-unknown}; building it."
        build=1
    fi
else
    echo "::warning::No published QA image yet: building it, as the gate always did."
    build=1
fi

if [ "$build" -eq 1 ]; then
    mkdir -p "$HOME/.gradle"
    podman build \
        --build-arg GRADLE_CACHE=/cache/gradle \
        -v "$HOME/.gradle":/cache/gradle \
        -f "$ROOT/Containerfile.ci" -t "$IMAGE" "$ROOT"
    digest=$(podman image inspect --format '{{.Digest}}' "$IMAGE")
    echo "The built QA image: $IMAGE@$digest"
    echo "image=$IMAGE" >> "${GITHUB_OUTPUT:?GITHUB_OUTPUT is not set}"
fi
