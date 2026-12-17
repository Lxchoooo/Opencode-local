"""Integration fixture for benchmark-android-start.py; runs only against fake ADB."""
import json
import os
import pathlib
import subprocess
import sys
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "scripts/benchmark-android-start.py"
PACKAGE = "ai.opencode.standalone.benchmark"
FAKE = """#!/usr/bin/env python3
import json, os, sys
from pathlib import Path
assert sys.argv[1:3] == ["-s", "fixture:5555"]
cmd = sys.argv[3:]
root = Path(__file__).parent
with (root / "commands").open("a") as log:
    print(json.dumps(cmd), file=log)
package = "ai.opencode.standalone.benchmark"
mode = os.environ["BENCHMARK_TEST_MODE"]
running = root / "running"
measured = root / "measured"
if cmd == ["get-state"]:
    print("device")
elif cmd == ["shell", "am", "get-current-user"]:
    print("10")
elif cmd == ["shell", "cmd", "package", "list", "packages", "--user", "10", "-U",
             "--show-versioncode", package]:
    print("package:ai.opencode.standalone.recovery versionCode:12 uid:1010102")
    if mode != "absent":
        print(f"package:{package} versionCode:1002 uid:1010101")
elif cmd[:2] == ["shell", "getprop"]:
    print({"ro.product.model": "Fixture model", "ro.build.version.sdk": "37",
           "ro.product.cpu.abi": "arm64-v8a"}[cmd[2]])
elif cmd == ["shell", "am", "force-stop", "--user", "10", package]:
    running.unlink(missing_ok=True)
    measured.unlink(missing_ok=True)
elif cmd == ["shell", "ps", "-A", "-n", "-o", "UID,PID,NAME"]:
    print("USER PID NAME" if mode == "bad-table" else "UID PID NAME")
    print("1010102 199 ai.opencode.standalone.recovery")
    if running.exists() or mode == "not-stopped":
        print(f"1010101 190 {package}")
        if not (mode == "changing" and measured.exists()):
            print("1010101 191 libopencode.so")
elif cmd == ["shell", "am", "start-activity", "-W", "--user", "10", "-n",
             package + "/ai.opencode.app.MainActivity"]:
    running.touch()
    print("Status: ok")
    print("LaunchState: " + ("WARM" if mode == "warm" else "COLD"))
    print("Activity: " + package + ("/.Unexpected" if mode == "redirected" else "/ai.opencode.app.MainActivity"))
    print("TotalTime: " + ("0" if mode == "zero" else "537"))
elif cmd[:5] == ["shell", "dumpsys", "meminfo", "-s", "--local"]:
    measured.touch()
    pid = int(cmd[5])
    assert pid in [190, 191]
    if not (mode == "vanished" and pid == 191):
        print(f"** MEMINFO in pid {pid} [{'libopencode.so' if pid == 191 else package}] **")
        print(f"   TOTAL PSS: {1000 if pid == 190 else 400}  TOTAL RSS: 2000")
else:
    raise AssertionError(cmd)
"""


class AndroidStartupCliTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = pathlib.Path(temp.name)
        adb = self.root / "adb"
        adb.write_text(FAKE)
        adb.chmod(0o755)
        self.output = self.root / "report.json"

    def run_cli(self, mode="normal"):
        env = {**os.environ, "PATH": f"{self.root}{os.pathsep}{os.environ['PATH']}",
               "BENCHMARK_TEST_MODE": mode}
        return subprocess.run(
            [sys.executable, str(SCRIPT), "--serial", "fixture:5555",
             "--build-ref", "abc123", "--output", str(self.output),
             "--trials", "3", "--settle-seconds", "0"],
            env=env, capture_output=True, text=True, timeout=15,
        )

    def commands(self):
        path = self.root / "commands"
        return [json.loads(line) for line in path.read_text().splitlines()] if path.exists() else []

    def test_three_cold_launches_include_native_engine_pss_but_not_other_packages(self):
        result = self.run_cli()
        self.assertEqual(0, result.returncode, result.stderr)
        report = json.loads(self.output.read_text())
        self.assertEqual(PACKAGE, report["package"])
        self.assertEqual(1002, report["app_version_code"])
        self.assertEqual({"samples": 3, "median": 537, "p95_nearest_rank": 537},
                         report["summary"]["time_to_initial_display_ms"])
        self.assertEqual({"samples": 3, "median": 1400, "p95_nearest_rank": 1400}, report["summary"]["pss_kib"])
        self.assertNotIn("fixture:5555", self.output.read_text())
        self.assertEqual([["shell", "am", "force-stop", "--user", "10", PACKAGE]] * 3,
                         [cmd for cmd in self.commands() if "force-stop" in cmd])

    def test_does_not_touch_production_when_benchmark_is_absent(self):
        self.assertNotEqual(0, self.run_cli("absent").returncode)
        self.assertFalse(any("force-stop" in cmd for cmd in self.commands()))

    def test_rejects_unreliable_launches(self):
        for mode in ("warm", "redirected", "zero"):
            with self.subTest(mode=mode):
                self.assertNotEqual(0, self.run_cli(mode).returncode)
                self.assertFalse(self.output.exists())

    def test_does_not_launch_when_process_state_cannot_be_verified_idle(self):
        for mode in ("bad-table", "not-stopped"):
            with self.subTest(mode=mode):
                self.assertNotEqual(0, self.run_cli(mode).returncode)
                self.assertFalse(any("start-activity" in cmd for cmd in self.commands()))

    def test_incomplete_or_unstable_pss_is_not_reported_as_memory_savings(self):
        for mode in ("vanished", "changing"):
            with self.subTest(mode=mode):
                self.output.unlink(missing_ok=True)
                result = self.run_cli(mode)
                self.assertEqual(0, result.returncode, result.stderr)
                report = json.loads(self.output.read_text())
                self.assertIsNone(report["summary"]["pss_kib"])
                self.assertTrue(all(t["pss_kib"] is None for t in report["trials"]))

    def test_refuses_to_overwrite_report(self):
        self.output.write_text("previous")
        self.assertNotEqual(0, self.run_cli().returncode)
        self.assertEqual("previous", self.output.read_text())
        self.assertEqual([], self.commands())


if __name__ == "__main__":
    unittest.main()
