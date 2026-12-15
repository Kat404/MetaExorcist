#!/usr/bin/env python3
"""The app declares ZERO runtime permissions, and this script proves it.

Spec S2 of `odd/tasks/app-module.md`: the app reaches files through the Storage Access Framework, so
the user picks the file and the app never asks for `READ_EXTERNAL_STORAGE`. A permission in the
manifest would be the same kind of failure as metadata that survives sanitization — saying it was
cleaned when it was not.

The manifest is READ, not trusted. A promise nobody executes is a comment, and this one is about the
app's whole permission surface: the product's claim is that it asks for nothing.

Two manifests are checked. The source manifest is where the app declares its surface; its
`tools:node="remove"` directives delete library entries instead of declaring them, but a
`tools:selector`-scoped removal cannot prove that another library does not re-add the same
permission, so only an unscoped removal is ignored. The **merged** manifest produced by the Android
plugin is what actually goes into the APK, and it must contain no permission element at all.
"""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

# Where the app declares what it asks the system for.
MANIFEST = Path("app/src/main/AndroidManifest.xml")

# What the Android plugin actually merges into the APK. It only exists after a build, and the gate
# runs `just build` before this script so the check is over the packaged surface, not a source wish.
MERGED_MANIFEST = Path(
    "app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"
)

# The Android namespace, which every element of the manifest carries.
ANDROID = "{http://schemas.android.com/apk/res/android}"

# Manifest-merger's namespace. `tools:node="remove"` deletes an entry inherited from a library
# instead of declaring it, so an unscoped removal is not a permission the app asks for.
TOOLS = "{http://schemas.android.com/tools}"

# Every tag that asks the system for something. The `sdk-23` variant is the same ask with a lower
# API floor, and it counts the same.
PERMISSION_TAGS = ("uses-permission", "uses-permission-sdk-23")

# What can survive in a merged manifest: a `<permission>` definition also appears in the APK's
# permission dump, so it counts as a surface the app exposes.
MERGED_PERMISSION_TAGS = ("permission", *PERMISSION_TAGS)


def declared_permissions(manifest: Path) -> list[str]:
    """Every permission the source manifest declares, in the order they appear."""
    names = []
    for element in ET.parse(manifest).iter():
        if element.tag.replace(ANDROID, "") not in PERMISSION_TAGS:
            continue
        # Only an unscoped removal can be ignored: with tools:selector another library may declare
        # the same permission and the merger would keep it. Treating it as a declaration fails the
        # gate instead of reporting a zero it cannot prove.
        if (
            element.get(f"{TOOLS}node") == "remove"
            and element.get(f"{TOOLS}selector") is None
        ):
            continue
        name = element.get(f"{ANDROID}name")
        if name:
            names.append(name)
    return names


def merged_permissions(manifest: Path) -> list[str]:
    """Every permission element present in the merged manifest, definitions included."""
    names = []
    for element in ET.parse(manifest).iter():
        if element.tag.replace(ANDROID, "") not in MERGED_PERMISSION_TAGS:
            continue
        name = element.get(f"{ANDROID}name")
        if name:
            names.append(name)
    return names


def main() -> int:
    """Fail if the source declares or the merged manifest contains any permission at all."""
    if not MANIFEST.exists():
        print(
            f"✗ {MANIFEST} no existe — ahí es donde la app declara su superficie de permisos"
        )
        return 1
    permissions = declared_permissions(MANIFEST)
    if permissions:
        print(
            f"✗ {len(permissions)} permiso(s) declarados — la app se declara CERO permisos en runtime:"
        )
        for name in permissions:
            print(f"    · {name}")
        return 1
    if not MERGED_MANIFEST.exists():
        print(
            f"✗ {MERGED_MANIFEST} no existe — ejecuta `just build` antes: la puerta comprueba el "
            "manifest fusionado del APK, no solo la fuente"
        )
        return 1
    surviving = merged_permissions(MERGED_MANIFEST)
    if surviving:
        print(
            f"✗ {len(surviving)} permiso(s) sobreviven en el manifest fusionado del APK:"
        )
        for name in surviving:
            print(f"    · {name}")
        return 1
    print(
        "✓ cero permisos en runtime — la fuente no declara y el manifest fusionado no contiene "
        "ninguno"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
