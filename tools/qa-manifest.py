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

# What the Android plugin actually merges into each APK. They only exist after a build, and the
# `qa-manifest` recipe generates both before this script runs, so both packaged surfaces are checked.
MERGED_MANIFESTS = {
    "debug": Path(
        "app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"
    ),
    "release": Path(
        "app/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml"
    ),
}

# The Android namespace, which every element of the manifest carries.
ANDROID = "{http://schemas.android.com/apk/res/android}"

# Manifest-merger's namespace. `tools:node="remove"` deletes an entry inherited from a library
# instead of declaring it, so an unscoped removal is not a permission the app asks for.
TOOLS = "{http://schemas.android.com/tools}"

# Every tag that asks the system for something or defines a permission surface: a `<permission>`
# definition also appears in the APK's permission dump, so it counts the same as a use.
PERMISSION_TAGS = ("permission", "uses-permission", "uses-permission-sdk-23")

# Recovery records in SharedPreferences hold SAF URIs and display names. Auto Backup would upload
# them (or carry them to another device), so backup must stay disabled and both rule formats must
# exclude every app domain.
RES_XML = Path("app/src/main/res/xml")
BACKUP_RULES = {
    "dataExtractionRules": "data_extraction_rules.xml",
    "fullBackupContent": "backup_rules.xml",
}
BACKUP_DOMAINS = (
    "root",
    "file",
    "database",
    "sharedpref",
    "external",
    "device_root",
    "device_file",
    "device_database",
    "device_sharedpref",
)


def backup_problems(manifest: Path) -> list[str]:
    """Problems with the backup-disable contract, or an empty list when it holds."""
    application = next(
        element for element in ET.parse(manifest).iter() if element.tag == "application"
    )
    problems = []
    if application.get(f"{ANDROID}allowBackup") != "false":
        problems.append("android:allowBackup is not false")
    for attribute, file_name in BACKUP_RULES.items():
        expected = f"@xml/{Path(file_name).stem}"
        actual = application.get(f"{ANDROID}{attribute}")
        if actual != expected:
            problems.append(f"android:{attribute} is {actual!r}, expected {expected!r}")
            continue
        rules = RES_XML / file_name
        if not rules.is_file():
            problems.append(f"missing {rules}")
            continue
        root = ET.parse(rules).getroot()
        sections = (
            [root.find("cloud-backup"), root.find("device-transfer")]
            if root.tag == "data-extraction-rules"
            else [root]
        )
        for section in sections:
            if section is None:
                problems.append(f"{file_name} is missing a backup section")
                continue
            excluded = {
                element.get("domain")
                for element in section.findall("exclude")
                if element.get("path") == "."
            }
            missing = [domain for domain in BACKUP_DOMAINS if domain not in excluded]
            if missing:
                problems.append(f"{file_name} does not exclude: {', '.join(missing)}")
    return problems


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
        if element.tag.replace(ANDROID, "") not in PERMISSION_TAGS:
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
    for variant, merged_manifest in MERGED_MANIFESTS.items():
        if not merged_manifest.exists():
            print(
                f"✗ {merged_manifest} no existe — la puerta comprueba los manifests fusionados "
                "debug y release; ejecuta `just qa-manifest` o `just build` antes"
            )
            return 1
        surviving = merged_permissions(merged_manifest)
        if surviving:
            print(
                f"✗ {len(surviving)} permiso(s) sobreviven en el manifest fusionado {variant} del APK:"
            )
            for name in surviving:
                print(f"    · {name}")
            return 1
    backup = backup_problems(MANIFEST)
    if backup:
        print("✗ el backup automático no está desactivado del todo:")
        for problem in backup:
            print(f"    · {problem}")
        return 1
    print(
        "✓ cero permisos en runtime — la fuente no declara y los manifests fusionados debug y "
        "release no contienen ninguno"
    )
    print(
        "✓ backup automático desactivado — allowBackup=false y todos los dominios excluidos"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
