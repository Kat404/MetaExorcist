#!/usr/bin/env python3
"""The app declares ZERO runtime permissions, and this script proves it.

Spec S2 of `odd/tasks/app-module.md`: the app reaches files through the Storage Access Framework, so
the user picks the file and the app never asks for `READ_EXTERNAL_STORAGE`. A permission in the
manifest would be the same kind of failure as metadata that survives sanitization — saying it was
cleaned when it was not.

The manifest is READ, not trusted. A promise nobody executes is a comment, and this one is about the
app's whole permission surface: the product's claim is that it asks for nothing.
"""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

# Where the app declares what it asks the system for.
MANIFEST = Path("app/src/main/AndroidManifest.xml")

# The Android namespace, which every element of the manifest carries.
ANDROID = "{http://schemas.android.com/apk/res/android}"

# Manifest-merger's namespace. `tools:node="remove"` deletes an entry inherited from a library
# instead of declaring it, so a removal is not a permission the app asks for.
TOOLS = "{http://schemas.android.com/tools}"

# Every tag that asks the system for something. The `sdk-23` variant is the same ask with a lower
# API floor, and it counts the same.
PERMISSION_TAGS = ("uses-permission", "uses-permission-sdk-23")


def declared_permissions(manifest: Path) -> list[str]:
    """Every permission the manifest declares, in the order they appear."""
    names = []
    for element in ET.parse(manifest).iter():
        if element.tag.replace(ANDROID, "") not in PERMISSION_TAGS:
            continue
        if element.get(f"{TOOLS}node") == "remove":
            continue
        name = element.get(f"{ANDROID}name")
        if name:
            names.append(name)
    return names


def main() -> int:
    """Fail if the app declares any permission at all."""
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
    print("✓ cero permisos en runtime — el manifest no declara ninguno")
    return 0


if __name__ == "__main__":
    sys.exit(main())
