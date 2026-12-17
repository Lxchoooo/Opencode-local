#!/usr/bin/env python3
"""Collect offline One Picker graphics/PSS evidence from the isolated benchmark APK."""

import argparse
import datetime as dt
import json
import pathlib
import re
import runpy
import subprocess
import sys
import time
import uuid

startup = runpy.run_path(str(pathlib.Path(__file__).with_name("benchmark-android-start.py")))
PACKAGE = startup["PACKAGE"]
ACTIVITY = f"{PACKAGE}/ai.opencode.app.PickerBenchmarkActivity"
LOG_TAG = "OpenCodePickerBench"
FRAME_KEYS = {
    "frames": "Total frames rendered:",
    "janky_frames": "Janky frames:",
    "p50_ms": "50th percentile:",
    "p95_ms": "95th percentile:",
    "p99_ms": "99th percentile:",
}


def graphics(text, min_frames):
    stats = {}
    if not re.search(r"^\*\* Graphics info for pid \d+ \[" + re.escape(PACKAGE) + r"\] \*\*", text, re.M):
        raise ValueError("Graphics output does not identify the fixture process")
    for key, label in FRAME_KEYS.items():
        tail = r"ms" if key.endswith("_ms") else (r"\s+\([0-9.]+%\)" if key == "janky_frames" else "")
        numbers = re.findall(r"^\s*" + re.escape(label) + r"\s*(\d+)" + tail + r"[ \t]*$", text, re.M)
        if len(numbers) != 1:
            raise ValueError(f"Expected one valid Android graphics field: {label}")
        stats[key] = int(numbers[0])
    if (stats["frames"] < min_frames or stats["janky_frames"] > stats["frames"]
            or not 0 < stats["p50_ms"] <= stats["p95_ms"] <= stats["p99_ms"]):
        raise ValueError("Insufficient or inconsistent frame evidence; verify animation and scroll positions")
    stats["jank_pct"] = round(100 * stats["janky_frames"] / stats["frames"], 3)
    return stats


def portrait_size(text):
    sizes = dict(re.findall(r"^(Physical|Override) size: (\d+x\d+)[ \t]*$", text, re.M))
    width, height = map(int, sizes.get("Override", sizes.get("Physical", "0x0")).split("x"))
    if not 300 <= width < height <= 8192:
        raise ValueError("Use a supported phone display in portrait orientation")
    return width, height


def focus_is_fixture(text):
    lines = [line for line in text.splitlines() if "mCurrentFocus=" in line]
    return len(lines) == 1 and re.search(
        rf"\s{re.escape(PACKAGE)}/(?:ai\.opencode\.app\.)?\.?PickerBenchmarkActivity[ }}]",
        lines[0],
    ) is not None


def collect(args):
    def adb(*cmd):
        result = subprocess.run(["adb", "-s", args.serial, *cmd], text=True, capture_output=True,
                                check=False, timeout=45)
        if result.returncode:
            raise ValueError(f"ADB {cmd[0]} failed (exit {result.returncode})")
        return result.stdout.replace("\r", "")

    def shell(*cmd):
        return adb("shell", *cmd)

    def require_focus():
        # Read only WindowManager focus, never capture a screenshot or UI text.
        if not focus_is_fixture(shell("dumpsys window windows | grep mCurrentFocus=")):
            raise ValueError("Benchmark fixture is not the focused window; screen locked or an overlay is open")

    if adb("get-state").strip() != "device":
        raise ValueError("ADB device is not connected or authorized")
    user = shell("am", "get-current-user").strip()
    if not re.fullmatch(r"[0-9]+", user):
        raise ValueError("Could not determine the active Android user")
    listing = shell("cmd", "package", "list", "packages", "--user", user, "-U", "--show-versioncode", PACKAGE)
    records = re.findall(rf"^package:{re.escape(PACKAGE)} versionCode:(\d+) uid:(\d+)[ \t]*$", listing, re.M)
    if len(records) != 1:
        raise ValueError("Could not verify the installed benchmark APK")
    version_code, uid = map(int, records[0])
    width, height = portrait_size(shell("wm", "size"))
    x = str(width // 2)
    open_y = str(round(height * 0.88))
    top_y, bottom_y = (str(round(height * fraction)) for fraction in (0.48, 0.78))

    def app_pids():
        return startup["process_ids"](shell("ps", "-A", "-n", "-o", "UID,PID,NAME"), uid)

    def pss_sample():
        before = app_pids()
        process_samples = [startup["pss_kib"](shell("dumpsys", "meminfo", "-s", "--local", str(pid)), pid)
                           for pid in before]
        if not process_samples or before != app_pids() or any(v is None for v in process_samples):
            raise ValueError("Fixture processes changed or did not return PSS")
        return sum(process_samples)

    report = {
        "schema": 1, "scenario": "offline-one-picker-v1",
        "package": PACKAGE, "app_version_code": version_code, "apk_sha256_reported_by_operator": args.apk_sha256,
        "build_ref_reported_by_operator": args.build_ref,
        "captured_at_utc": dt.datetime.now(dt.timezone.utc).isoformat(),
        "device": {label: shell("getprop", prop).strip() for label, prop in (
            ("model", "ro.product.model"), ("sdk", "ro.build.version.sdk"), ("abi", "ro.product.cpu.abi"),
        )},
        "conditions": {
            "display_px": [width, height], "refresh_hz_reported_by_operator": args.refresh_hz,
            "radio_state": "offline, reported by operator",
            "font_scale_setting": shell("settings", "get", "system", "font_scale").strip(),
            "animation_scale_settings": {
                key: shell("settings", "get", "global", key).strip() for key in
                ("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
            },
        },
        "protocol": {
            "fixture_models": 320,
            "graphics": "Android gfxinfo aggregate per phase; not an actual FPS measurement",
            "memory": "point sample of package UID PSS, not peak",
            "startup": "fixture screen settled 2 seconds; process stopped between trials",
            "gesture": "6 alternating 250 ms swipes, x=50%, y=78% to 48%",
        },
        "trials": [],
    }
    for index in range(1, args.trials + 1):
        shell("am", "force-stop", "--user", user, PACKAGE)
        if app_pids():
            raise ValueError("Benchmark UID still has live processes after force-stop")
        nonce = uuid.uuid4().hex
        launch = shell("am", "start-activity", "-W", "--user", user, "-n", ACTIVITY, "--es", "trial", nonce)
        if re.findall(r"^Status:\s*(\S+)", launch, re.M) != ["ok"] or re.search(r"^Error:", launch, re.M):
            raise ValueError("The isolated picker benchmark activity did not launch")
        time.sleep(2)
        require_focus()
        closed_pss = pss_sample()
        shell("dumpsys", "gfxinfo", PACKAGE, "reset")
        require_focus()
        shell("input", "tap", x, open_y)
        time.sleep(1)
        require_focus()
        pids = app_pids()
        if len(pids) != 1:
            raise ValueError("Expected exactly one live process in the offline picker fixture")
        marker = adb("logcat", "-d", "-v", "brief", "--pid=" + str(pids[0]), "-s", LOG_TAG + ":I", "*:S")
        if not re.search(rf"^[^\n]*: opened:{nonce}[ \t]*$", marker, re.M):
            raise ValueError("The expected tap did not open the offline picker")
        open_frames = graphics(shell("dumpsys", "gfxinfo", PACKAGE), min_frames=5)

        shell("dumpsys", "gfxinfo", PACKAGE, "reset")
        for gesture in range(6):
            require_focus()
            start, end = (bottom_y, top_y) if gesture % 2 == 0 else (top_y, bottom_y)
            shell("input", "swipe", x, start, x, end, "250")
        time.sleep(0.75)
        require_focus()
        scroll_frames = graphics(shell("dumpsys", "gfxinfo", PACKAGE), min_frames=20)
        open_pss = pss_sample()
        report["trials"].append({
            "trial": index, "open": open_frames, "scroll": scroll_frames,
            "closed_pss_kib": closed_pss, "open_after_scroll_pss_kib": open_pss,
        })

    report["summary"] = {
        phase: {key: startup["summary"]([trial[phase][key] for trial in report["trials"]])
                for key in ("frames", "jank_pct", "p50_ms", "p95_ms", "p99_ms")}
        for phase in ("open", "scroll")
    }
    for key in ("closed_pss_kib", "open_after_scroll_pss_kib"):
        report["summary"][key] = startup["summary"]([trial[key] for trial in report["trials"]])
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Explicit authorized device from adb devices")
    parser.add_argument("--build-ref", required=True)
    parser.add_argument("--apk-sha256", required=True, help="Verified SHA-256 of the installed APK")
    parser.add_argument("--refresh-hz", type=int, choices=(60, 90, 120, 144, 165), required=True)
    parser.add_argument("--offline", action="store_true",
                        help="Confirm that the device is offline, use USB ADB; no radio changes are made")
    parser.add_argument("--trials", type=int, choices=range(3, 31), default=5, metavar="3..30")
    parser.add_argument("--output", type=pathlib.Path, required=True)
    args = parser.parse_args()
    if not args.offline:
        parser.error("Confirm offline conditions with --offline")
    if not re.fullmatch(r"[A-Za-z0-9_.:\[\]%-]+", args.serial):
        parser.error("Invalid ADB serial")
    if not re.fullmatch(r"[A-Za-z0-9_.:/-]{1,128}", args.build_ref) or not re.fullmatch(r"[a-f0-9]{64}", args.apk_sha256):
        parser.error("Provide a valid build identifier and lowercase SHA-256")
    if args.output.exists() or args.output.is_symlink() or not args.output.parent.is_dir():
        parser.error("Use a new output file in an existing directory")
    report = collect(args)
    with args.output.open("x", encoding="utf-8") as file:
        json.dump(report, file, indent=2)
        file.write("\n")
    print(args.output)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.TimeoutExpired) as error:
        sys.exit(f"Picker benchmark stopped: {error}")
