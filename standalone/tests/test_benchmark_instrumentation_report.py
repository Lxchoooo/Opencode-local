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
    def run_gate(self, rows, *flags, counters=None, serials=()):
        with tempfile.TemporaryDirectory() as path:
            root = ET.Element("testsuites", counters or {})
            suite = ET.SubElement(root, "testsuite")
            properties = ET.SubElement(suite, "properties")
            for serial in serials:
                ET.SubElement(properties, "property", name="device", value=serial)
            for class_name, method, problem in rows:
                case = ET.SubElement(suite, "testcase", classname=class_name, name=method)
                if problem:
                    ET.SubElement(case, problem)
            ET.ElementTree(root).write(pathlib.Path(path) / "TEST-avd.xml")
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

    def test_exact_mode_rejects_duplicate_extra_or_skipped_cases(self):
        good = (BROWSER, METHOD, None)
        flags = ("--class", BROWSER, "--method", METHOD, "--exact-count", "1")
        self.assertEqual(0, self.run_gate([good], *flags).returncode)
        for other in (good, ("AnotherTest", "smoke", None), ("AnotherTest", "smoke", "skipped")):
            with self.subTest(other=other):
                self.assertNotEqual(0, self.run_gate([good, other], *flags).returncode)

    def test_aggregate_counters_cannot_hide_runner_failure(self):
        rows = [(BROWSER, METHOD, None)]
        clean = {"tests": "1", "failures": "0", "errors": "0", "skipped": "0"}
        self.assertEqual(0, self.run_gate(rows, counters=clean).returncode)
        for attribute, value in (("tests", "2"), ("failures", "1"), ("errors", "1"), ("skipped", "-1")):
            with self.subTest(attribute=attribute):
                self.assertNotEqual(0, self.run_gate(rows, counters=dict(clean, **{attribute: value})).returncode)

    def test_device_requirement_rejects_wrong_or_missing_provenance(self):
        rows = [(BROWSER, METHOD, None)]
        serial = "emulator-5554"
        self.assertEqual(0, self.run_gate(rows, "--device", serial, serials=(serial,)).returncode)
        for serials in ((), ("emulator-5556",), (serial, serial)):
            with self.subTest(serials=serials):
                self.assertNotEqual(0, self.run_gate(rows, "--device", serial, serials=serials).returncode)

    def test_optimized_python_still_rejects_errors_and_empty_reports(self):
        for rows in ([], [(BROWSER, METHOD, "failure")], [(BROWSER, METHOD, "error")]):
            with self.subTest(rows=rows):
                self.assertNotEqual(0, self.run_gate(rows).returncode)


if __name__ == "__main__":
    unittest.main()
