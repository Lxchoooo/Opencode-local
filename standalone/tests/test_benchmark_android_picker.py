#!/usr/bin/env python3
"""Exercise the collector with deterministic graphics, focus and memory replies."""

import argparse
import pathlib
import runpy
import subprocess
import unittest
from unittest.mock import patch

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "scripts" / "benchmark-android-picker.py"
MOD = runpy.run_path(str(SCRIPT))
PACKAGE = MOD["PACKAGE"]
ACTIVITY = MOD["ACTIVITY"]
NONCE = "1234567890abcdef" * 2


def graphics_dump(frames=50, jank=5, package=PACKAGE):
    return f"""
Applications Graphics Acceleration Info:
** Graphics info for pid 8120 [{package}] **
Total frames rendered: {frames}
Janky frames: {jank} (10.0%)
Janky frames (legacy): 24 (48.0%)
50th percentile: 9ms
95th percentile: 24ms
99th percentile: 30ms
GPU 50th percentile: 4ms
"""


class SimulatedDevice:
    def __init__(self, lose_focus=False, omit_marker=False):
        self.started = False
        self.graphics_phase = 0
        self.launches = 0
        self.taps = []
        self.swipes = []
        self.lose_focus = lose_focus
        self.omit_marker = omit_marker

    def run(self, argv, **_):
        assert argv[:3] == ["adb", "-s", "MOTO_FIXTURE"]
        command = argv[3:]
        if command[0] == "shell":
            command = command[1:]
        key = tuple(command)
        if key == ("get-state",):
            output = "device"
        elif key == ("am", "get-current-user"):
            output = "0"
        elif key == ("cmd", "package", "list", "packages", "--user", "0", "-U", "--show-versioncode", PACKAGE):
            output = f"package:{PACKAGE} versionCode:12 uid:10410"
        elif key == ("ps", "-A", "-n", "-o", "UID,PID,NAME"):
            output = "UID PID NAME\n1000 595 system_server\n"
            if self.started:
                output += f"10410 8120 {PACKAGE}\n"
        elif key == ("am", "force-stop", "--user", "0", PACKAGE):
            self.started, self.graphics_phase = False, 0
            output = ""
        elif key == ("am", "start-activity", "-W", "--user", "0", "-n", ACTIVITY, "--es", "trial", NONCE):
            self.started = True
            self.launches += 1
            output = f"Status: ok\nActivity: {ACTIVITY}\n"
        elif key == ("wm", "size"):
            output = "Physical size: 720x1600\nOverride size: 720x1560\n"
        elif key == ("dumpsys window windows | grep mCurrentFocus=",):
            target = "other/.Unrelated" if self.lose_focus else ACTIVITY
            output = f"mCurrentFocus=Window{{fe41ea1 u0 {target}}}\n"
        elif key == ("dumpsys", "meminfo", "-s", "--local", "8120"):
            pss = 109_000 if self.graphics_phase == 2 else 102_000
            output = f"** MEMINFO in pid 8120 [{PACKAGE}] **\n TOTAL PSS: {pss} TOTAL SWAP PSS: 0\n"
        elif key == ("dumpsys", "gfxinfo", PACKAGE, "reset"):
            self.graphics_phase += 1
            output = ""
        elif key == ("dumpsys", "gfxinfo", PACKAGE):
            output = graphics_dump() if self.graphics_phase == 1 else graphics_dump(frames=100, jank=10)
        elif key == ("logcat", "-d", "-v", "brief", "--pid=8120", "-s", MOD["LOG_TAG"] + ":I", "*:S"):
            output = "" if self.omit_marker else f"I/{MOD['LOG_TAG']}( 8120): opened:{NONCE}\n"
        elif key[:2] == ("input", "tap"):
            self.taps.append(key[2:])
            output = ""
        elif key[:2] == ("input", "swipe"):
            self.swipes.append(key[2:])
            output = ""
        elif key[0] == "settings":
            output = "1.0"
        elif key[0] == "getprop":
            output = {
                "ro.product.model": "Moto fixture",
                "ro.build.version.sdk": "37",
                "ro.product.cpu.abi": "arm64-v8a",
            }[key[1]]
        else:
            raise AssertionError(f"Unrecognized or unsafe simulated command: {argv}")
        return subprocess.CompletedProcess(argv, 0, output, "")


def collect(device):
    args = argparse.Namespace(serial="MOTO_FIXTURE", build_ref="preview", apk_sha256="a" * 64,
                              refresh_hz=120, trials=3)
    with patch("subprocess.run", side_effect=device.run), patch("time.sleep"), patch("uuid.uuid4") as uuid:
        uuid.return_value.hex = NONCE
        return MOD["collect"](args)


class PickerBenchmarkTests(unittest.TestCase):
    def test_all_trials_account_for_open_scroll_and_pss_separately(self):
        device = SimulatedDevice()
        report = collect(device)
        self.assertEqual(3, device.launches)
        self.assertEqual([("360", "1373")] * 3, device.taps)
        self.assertEqual(18, len(device.swipes))
        self.assertEqual(("360", "1217", "360", "749", "250"), device.swipes[0])
        self.assertEqual(("360", "749", "360", "1217", "250"), device.swipes[1])
        self.assertEqual(50, report["summary"]["open"]["frames"]["median"])
        self.assertEqual(100, report["summary"]["scroll"]["frames"]["median"])
        self.assertEqual(10.0, report["summary"]["scroll"]["jank_pct"]["median"])
        self.assertEqual(102_000, report["summary"]["closed_pss_kib"]["median"])
        self.assertEqual(109_000, report["summary"]["open_after_scroll_pss_kib"]["median"])
        self.assertNotIn("MOTO_FIXTURE", str(report))

    def test_foreground_guard_blocks_before_input(self):
        device = SimulatedDevice(lose_focus=True)
        with self.assertRaisesRegex(ValueError, "not the focused window"):
            collect(device)
        self.assertEqual([], device.taps)
        self.assertEqual([], device.swipes)

    def test_no_swipe_without_positive_picker_open_proof(self):
        device = SimulatedDevice(omit_marker=True)
        with self.assertRaisesRegex(ValueError, "did not open"):
            collect(device)
        self.assertEqual(1, len(device.taps))
        self.assertEqual([], device.swipes)

    def test_invalid_graphics_are_never_reported_as_zero_jank(self):
        graphics = MOD["graphics"]
        for bad in (
            graphics_dump(frames=3),
            graphics_dump(jank=55),
            graphics_dump(package="wrong.app"),
            graphics_dump().replace("99th percentile: 30ms", ""),
            graphics_dump() + "\n50th percentile: 7ms",
        ):
            with self.subTest(bad=bad):
                with self.assertRaises(ValueError):
                    graphics(bad, min_frames=5)

    def test_display_requires_portrait_and_focus_requires_exact_package(self):
        self.assertEqual((720, 1600), MOD["portrait_size"]("Physical size: 720x1600\n"))
        with self.assertRaises(ValueError):
            MOD["portrait_size"]("Physical size: 2000x1080")
        focus = MOD["focus_is_fixture"]
        self.assertTrue(focus(f"mCurrentFocus=Window{{abc u0 {PACKAGE}/.PickerBenchmarkActivity}}"))
        self.assertFalse(focus(f"mCurrentFocus=Window{{abc u0 not.{ACTIVITY}}}"))
        self.assertFalse(focus(f"mCurrentFocus=Window{{abc u0 {ACTIVITY}Malicious}}"))


if __name__ == "__main__":
    unittest.main()
