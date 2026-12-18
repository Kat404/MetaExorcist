"""Negative and positive tests for the gate scripts that decide PASS/FAIL/NO PROBADO.

The scripts are imported by path because their filenames contain a hyphen (`qa-manifest.py`,
`acceptance.py`). A broken detector or parser must fail here, not silently print a green line.
"""

import importlib.util
import tempfile
import textwrap
import unittest
from pathlib import Path

TOOLS = Path(__file__).resolve().parent


def load_script(name: str):
    spec = importlib.util.spec_from_file_location(
        name.replace("-", "_"), TOOLS / f"{name}.py"
    )
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class QaManifestTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.mod = load_script("qa-manifest")

    def test_declared_permissions_counts_real_uses_and_scoped_removals(self):
        manifest = textwrap.dedent(
            """\
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                      xmlns:tools="http://schemas.android.com/tools">
                <uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE"/>
                <uses-permission android:name="android.permission.CAMERA" tools:node="remove"/>
                <uses-permission android:name="android.permission.INTERNET"
                                 tools:node="remove" tools:selector="x"/>
            </manifest>
            """
        )
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "AndroidManifest.xml"
            path.write_text(manifest)
            names = self.mod.declared_permissions(path)

        self.assertEqual(
            names,
            ["android.permission.READ_EXTERNAL_STORAGE", "android.permission.INTERNET"],
        )

    def test_backup_contract_accepts_complete_rules_and_rejects_a_missing_domain(self):
        manifest = textwrap.dedent(
            """\
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application android:allowBackup="false"
                             android:dataExtractionRules="@xml/data_extraction_rules"
                             android:fullBackupContent="@xml/backup_rules"/>
            </manifest>
            """
        )
        domains = self.mod.BACKUP_DOMAINS
        excludes = "\n".join(f'<exclude domain="{d}" path="."/>' for d in domains)
        rules = textwrap.dedent(
            f"""\
            <data-extraction-rules>
                <cloud-backup>{excludes}</cloud-backup>
                <device-transfer>{excludes}</device-transfer>
            </data-extraction-rules>
            """
        )
        legacy = f"<full-backup-content>{excludes}</full-backup-content>"
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            app_manifest = root / "AndroidManifest.xml"
            app_manifest.write_text(manifest)
            res_xml = root / "res/xml"
            res_xml.mkdir(parents=True)
            (res_xml / "data_extraction_rules.xml").write_text(rules)
            (res_xml / "backup_rules.xml").write_text(legacy)
            self.mod.MANIFEST = app_manifest
            self.mod.RES_XML = res_xml
            self.assertEqual(self.mod.backup_problems(app_manifest), [])

            broken = rules.replace(f'<exclude domain="{domains[0]}" path="."/>', "", 1)
            (res_xml / "data_extraction_rules.xml").write_text(broken)
            problems = self.mod.backup_problems(app_manifest)

        self.assertTrue(any(domains[0] in p for p in problems), problems)


class AcceptanceClassificationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.mod = load_script("acceptance")

    class Proc:
        def __init__(self, returncode: int, stdout: str):
            self.returncode = returncode
            self.stdout = stdout

    def test_a_gradle_failure_before_tests_is_no_probado(self):
        ok, note = self.mod.classify_gradle_test(
            self.Proc(1, "Could not resolve junit\n429 Too Many Requests\n"),
            "round-trip",
        )
        self.assertIsNone(ok)
        self.assertTrue(note.startswith("NO PROBADO"), note)

    def test_tests_that_ran_and_failed_are_fail(self):
        ok, note = self.mod.classify_gradle_test(
            self.Proc(1, "Test > foo() FAILED\n1 tests completed, 1 failed\n"),
            "round-trip",
        )
        self.assertIs(ok, False)
        self.assertIn("FAILED", note)

    def test_tests_that_passed_are_pass(self):
        ok, note = self.mod.classify_gradle_test(
            self.Proc(0, "Test > foo() PASSED\n"), "round-trip"
        )
        self.assertIs(ok, True)
        self.assertIn("pruebas de round-trip pasaron", note)


class CoverageTotalsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.mod = load_script("coverage")

    def test_percentage_of_nothing_is_zero(self):
        self.assertEqual(self.mod.percentage(0, 0), 0.0)
        self.assertEqual(self.mod.percentage(1, 4), 25.0)

    def test_totals_read_class_counters_without_double_counting_methods(self):
        xml = textwrap.dedent(
            """\
            <report>
              <package name="a">
                <class name="A">
                  <counter type="INSTRUCTION" missed="1" covered="9"/>
                  <counter type="BRANCH" missed="0" covered="2"/>
                  <method name="m">
                    <counter type="INSTRUCTION" missed="1" covered="9"/>
                  </method>
                </class>
              </package>
            </report>
            """
        )
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "report.xml"
            report.write_text(xml)
            totals = self.mod.totals_of(report)
            classes = self.mod.classes_of(report)

        self.assertEqual(classes, 1)
        self.assertEqual(totals["INSTRUCTION"], (1, 9))
        self.assertEqual(totals["BRANCH"], (0, 2))

    def test_missing_or_broken_report_is_none(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertIsNone(self.mod.totals_of(Path(tmp) / "missing.xml"))
            broken = Path(tmp) / "broken.xml"
            broken.write_text("<report>")
            self.assertIsNone(self.mod.totals_of(broken))


if __name__ == "__main__":
    unittest.main()
