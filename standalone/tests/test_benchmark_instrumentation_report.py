"""Regression tests for exact Android instrumentation acceptance."""
import pathlib
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET


SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "scripts/check-instrumentation.py"
BROWSER = "ai.opencode.app.local.BrowserInstrumentedTest"
METHOD = "realSystemWebViewIsControlledThroughSameMcpAsAgent"


class InstrumentationReportTest(unittest.TestCase):
    def run_gate(self, rows, *flags):
        with tempfile.TemporaryDirectory() as path:
            suite = ET.Element("testsuite")
            for class_name, method, problem in rows:
                case = ET.SubElement(suite, "testcase", classname=class_name, name=method)
                if problem:
                    ET.SubElement(case, problem)
            ET.ElementTree(suite).write(pathlib.Path(path) / "TEST-avd.xml")
            return subprocess.run([sys.executable, "-O", str(SCRIPT), path, *flags],
                                  capture_output=True, text=True, timeout=5)

    def test_target_class_and_method_executed(self):
        self.assertEqual(0, self.run_gate([(BROWSER, METHOD, None)], "--class", BROWSER, "--method", METHOD).returncode)

    def test_a_different_or_skipped_case_does_not_satisfy_target(self):
        for rows in (
            [("AnotherTest", "smoke", None)],
            [(BROWSER, "otherMethod", None)],
            [("AnotherTest", "smoke", None), (BROWSER, METHOD, "skipped")],
        ):
            with self.subTest(rows=rows):
                self.assertNotEqual(0, self.run_gate(rows, "--class", BROWSER, "--method", METHOD).returncode)

    def test_optimized_python_still_rejects_errors_and_empty_reports(self):
        for rows in ([], [(BROWSER, METHOD, "failure")], [(BROWSER, METHOD, "error")]):
            with self.subTest(rows=rows):
                self.assertNotEqual(0, self.run_gate(rows).returncode)


if __name__ == "__main__":
    unittest.main()
