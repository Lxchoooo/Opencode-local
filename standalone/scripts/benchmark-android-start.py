#!/usr/bin/env python3
"""Record process-cold startup and app-UID PSS for the isolated Android APK."""
import argparse
import datetime
import json
import math
import pathlib
import re
import statistics
import subprocess
import sys
import time

PACKAGE = "ai.opencode.standalone.benchmark"
ACTIVITY = PACKAGE + "/ai.opencode.app.MainActivity"


def startup_ms(text):
    statuses = re.findall(r"^Status:[ \t]*(\S+)[ \t]*$", text, re.M)
    states = re.findall(r"^LaunchState:[ \t]*(\S+)[ \t]*$", text, re.M)
    activity = re.findall(r"^Activity:[ \t]*(\S+)[ \t]*$", text, re.M)
    totals = re.findall(r"^TotalTime:[ \t]*(\d+)[ \t]*$", text, re.M)
    if (statuses != ["ok"] or states not in ([], ["COLD"]) or activity != [ACTIVITY]
            or len(totals) != 1 or int(totals[0]) <= 0
            or re.search(r"^\s*(?:Error|Warning):", text, re.M)):
        raise ValueError("Android did not report a clean benchmark launch")
    return int(totals[0])


def process_ids(table, uid):
    lines = [line for line in table.splitlines() if line.strip()]
    if len(lines) < 2 or lines[0].split()[:2] != ["UID", "PID"]:
        raise ValueError("Malformed Android process table")
    pids = set()
    for line in lines[1:]:
        columns = line.split(None, 2)
        if len(columns) != 3 or any(not re.fullmatch(r"[0-9]+", item) for item in columns[:2]):
            raise ValueError("Expected numeric UID and PID")
        if int(columns[0]) == uid:
            pids.add(int(columns[1]))
    return sorted(pids)


def pss_kib(text, pid):
    totals = re.findall(r"^\s*TOTAL PSS:[ \t]*(\d+)\b", text, re.M)
    # -s --local also asks Android to emit details for native, non-app children.
    if not re.search(rf"\*\* MEMINFO in pid {pid} \[", text) or len(totals) != 1:
        return None
    return int(totals[0])


def summary(values):
    ordered = sorted(values)
    if not ordered:
        return None
    return {
        "samples": len(ordered), "median": statistics.median(ordered),
        "p95_nearest_rank": ordered[math.ceil(0.95 * len(ordered)) - 1],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Authorized device from adb devices")
    parser.add_argument("--build-ref", required=True, help="APK commit or build identifier")
    parser.add_argument("--output", type=pathlib.Path, required=True)
    parser.add_argument("--trials", type=int, choices=range(3, 31), default=5, metavar="3..30")
    parser.add_argument("--settle-seconds", type=float, default=5.0)
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9_.:\[\]%-]+", args.serial):
        parser.error("Invalid ADB device serial")
    if not re.fullmatch(r"[A-Za-z0-9_.:/-]{1,128}", args.build_ref):
        parser.error("Invalid build identifier")
    if not 0 <= args.settle_seconds <= 60:
        parser.error("Use a finite settle time from 0 to 60 seconds")
    if args.output.exists() or args.output.is_symlink() or not args.output.parent.is_dir():
        parser.error("Use a new output file in an existing directory")

    def adb(*cmd):
        result = subprocess.run(["adb", "-s", args.serial, *cmd], text=True,
                                capture_output=True, timeout=45, check=False)
        if result.returncode:
            raise ValueError(f"ADB {cmd[0]} failed (exit {result.returncode})")
        return result.stdout.replace("\r", "")

    def shell(*cmd):
        return adb("shell", *cmd)

    if adb("get-state").strip() != "device":
        raise ValueError("ADB device is not connected and authorized")
    user = shell("am", "get-current-user").strip()
    if not re.fullmatch(r"[0-9]+", user):
        raise ValueError("Could not determine active Android user")
    listing = shell("cmd", "package", "list", "packages", "--user", user, "-U", "--show-versioncode", PACKAGE)
    records = re.findall(rf"^package:{re.escape(PACKAGE)} versionCode:(\d+) uid:(\d+)[ \t]*$", listing, re.M)
    if len(records) != 1:
        raise ValueError("Could not verify installed benchmark package")
    version_code, uid = map(int, records[0])

    def app_pids():
        return process_ids(shell("ps", "-A", "-n", "-o", "UID,PID,NAME"), uid)

    report = {
        "schema": 1, "package": PACKAGE, "app_version_code": version_code,
        "build_ref_reported_by_operator": args.build_ref,
        "captured_at_utc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
        "device": {label: shell("getprop", prop).strip() for label, prop in (
            ("model", "ro.product.model"), ("sdk", "ro.build.version.sdk"), ("abi", "ro.product.cpu.abi"),
        )},
        "protocol": {
            "settle_seconds": args.settle_seconds,
            "startup": "process-cold; OS caches not cleared",
            "memory": "package UID only; excludes isolated renderers and system processes",
        },
        "trials": [],
    }
    for index in range(1, args.trials + 1):
        shell("am", "force-stop", "--user", user, PACKAGE)
        if app_pids():
            raise ValueError("Benchmark UID still has live processes after force-stop")
        elapsed = startup_ms(shell("am", "start-activity", "-W", "--user", user, "-n", ACTIVITY))
        time.sleep(args.settle_seconds)
        before = app_pids()
        pss = []
        for pid in before:
            try:
                pss.append(pss_kib(shell("dumpsys", "meminfo", "-s", "--local", str(pid)), pid))
            except (ValueError, subprocess.TimeoutExpired):
                pss.append(None)
        stable = before == app_pids()
        total = sum(pss) if stable and pss and all(p is not None for p in pss) else None
        report["trials"].append({
            "trial": index, "time_to_initial_display_ms": elapsed,
            "pss_kib_by_process": pss, "stable_process_set": stable, "pss_kib": total,
        })
    report["summary"] = {
        key: summary([trial[key] for trial in report["trials"] if trial[key] is not None])
        for key in ("time_to_initial_display_ms", "pss_kib")
    }

    with args.output.open("x", encoding="utf-8") as file:
        json.dump(report, file, indent=2)
        file.write("\n")
    print(args.output)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.TimeoutExpired) as error:
        sys.exit(f"Benchmark stopped: {error}")
