"""Read-only checks for a synthetic v11 checkpoint pair and a disposable emulator."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import runpy
import struct
import subprocess
import time
import zipfile

RUNTIME = runpy.run_path(str(Path(__file__).with_name("verify-apk-runtime.py")))
APP = "ai.opencode.standalone.rustcheckpoint"
RUNNER = "androidx.test.runner.AndroidJUnitRunner"
TEST = "ai.opencode.app.local.RustCheckpointInstrumentedTest"
METHOD = "launcherBunRustSameBun"
# Only the offline test runtime is packaged by this branch. No release verification is implied.
FIXTURE = {"libopencode.so", "libocpty.so", "libocspake.so", "libgit.so", "librg.so"}
MACHINES = {"arm64-v8a": 183, "x86_64": 62}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def run(*args, timeout=60):
    return subprocess.run(args, check=True, capture_output=True, text=True, timeout=timeout).stdout.strip()


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def manifest(tree, test, app=APP):
    # Keep attributes scoped to their element. A target on a different node cannot satisfy this check.
    elements = []
    for line in tree.splitlines():
        match = re.match(r"\s*E: ([\w.-]+)", line)
        if match:
            elements.append((match[1], {}))
        attr = re.match(r'\s*A: (?:http://schemas.android.com/apk/res/android:)?(\w+)(?:\(0x[0-9a-f]+\))?="([^"]*)"', line)
        if attr and elements:
            elements[-1][1][attr[1]] = attr[2]
    package = app + (".test" if test else "")
    require(elements and elements[0][0] == "manifest" and elements[0][1].get("package") == package,
            f"Expected application ID {package}")
    runners = [(attrs.get("name"), attrs.get("targetPackage")) for tag, attrs in elements if tag == "instrumentation"]
    require(runners == ([(RUNNER, app)] if test else []), "Wrong instrumentation runner or target")
    if not test:
        activities = {attrs.get("name") for tag, attrs in elements if tag == "activity"}
        require({"ai.opencode.app.MainActivity", "ai.opencode.app.local.RustPreviewActivity"} <= activities,
                "Missing launcher or Rust activity")
    return package


def signer(output):
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})$", output, re.M)
    require(len(certs) == 1, "Expected exactly one signer")
    require("Verified using v2 scheme (APK Signature Scheme v2): true" in output.splitlines(), "Missing verified v2 signature")
    return certs[0].lower()


def test_markers(apk):
    # Reject a stale instrumentation APK before installation. Execution is verified separately.
    descriptor = ("L" + TEST.replace(".", "/") + ";").encode()
    method = METHOD.encode() + b"\0"
    for info in apk.infolist():
        if re.fullmatch(r"classes[0-9]*\.dex", info.filename):
            with apk.open(info) as stream:
                tail = b""
                found_class = found_method = False
                while block := stream.read(65536):
                    data = tail + block
                    found_class |= descriptor in data
                    found_method |= method in data
                    if found_class and found_method:
                        return
                    tail = data[-max(len(descriptor), len(method)):]
    raise ValueError("Missing round-trip instrumentation markers")


def payload(path, abi, test):
    with zipfile.ZipFile(path) as apk:
        names = apk.namelist()
        require(len(names) == len(set(names)), "Duplicate ZIP entry")
        require({"classes.dex", "AndroidManifest.xml"} <= set(names), "Missing code or manifest")
        prefix = f"lib/{abi}/"
        libraries = [n for n in names if n.startswith("lib/") and not n.endswith("/")]
        require(all(n.startswith(prefix) and "/" not in n[len(prefix):] and n.endswith(".so") for n in libraries),
                "Foreign ABI or invalid native entry")
        expected = {}
        if test:
            test_markers(apk)
        else:
            props = f"assets/standalone/runtime-{abi}.properties"
            require(props in names and apk.getinfo(props).file_size <= 4096, "Missing or oversized runtime manifest")
            for line in apk.read(props).decode("ascii").splitlines():
                name, _, digest = line.partition("=")
                require(name not in expected and re.fullmatch("[0-9a-f]{64}", digest), "Invalid runtime digest")
                expected[name] = digest
            require(set(expected) == FIXTURE, "Unexpected runtime library set")
            needed = set(expected) | {"libocrustmock.so", "libocrustcheckpoint.so"}
            require({prefix + name for name in needed} <= set(libraries), "Missing Bun or Rust binaries")
        digests = {}
        for entry in libraries:
            with apk.open(entry) as stream:
                RUNTIME["verify_elf"](stream, entry, MACHINES[abi])
                stream.seek(0)
                digest = hashlib.file_digest(stream, "sha256").hexdigest()
                name = entry[len(prefix):]
                if name in expected:
                    require(expected[name] == digest, f"Runtime digest mismatch for {name}")
                digests[name] = digest
        return digests


def pair(app, test, abi, tools, expected=APP):
    result = []
    for path, is_test in [(app, False), (test, True)]:
        before = sha(path)
        cert = signer(run(tools / "apksigner", "verify", "--verbose", "--print-certs", path))
        package = manifest(run(tools / "aapt2", "dump", "xmltree", path, "--file", "AndroidManifest.xml"), is_test, expected)
        run(tools / "zipalign", "-c", "-P", "16", "4", path)
        libraries = payload(path, abi, is_test)
        require(before == sha(path), "APK changed during verification")
        result.append(dict(package=package, sha256=before, signer=cert, native=libraries))
    require(result[0]["signer"] == result[1]["signer"], "Mismatched app/test signing certificates")
    return dict(abi=abi, apks=result)


def arm_preview(path, slot, tools, staged):
    require(re.fullmatch(r"p[1-9][0-9]{0,19}a[1-9][0-9]{0,8}", slot), "Invalid preview slot")
    package = f"{APP}.{slot}"
    before = sha(path)
    cert = signer(run(tools / "apksigner", "verify", "--verbose", "--print-certs", path))
    manifest(run(tools / "aapt2", "dump", "xmltree", path, "--file", "AndroidManifest.xml"), False, package)
    info = run(tools / "aapt2", "dump", "badging", path).splitlines()
    require("native-code: 'arm64-v8a'" in info, "Unexpected ARM64 badging")
    require("application-label:'OpenCode Local (Rust Preview)'" in info, "Unexpected preview label")
    run(tools / "zipalign", "-c", "-P", "16", "4", path)
    libraries = payload(path, "arm64-v8a", False)
    for name in ("libocrustcheckpoint.so", "libocrustmock.so"):
        require(libraries[name] == sha(staged / name), f"Staged binary mismatch: {name}")
    require(before == sha(path), "APK changed during verification")
    return dict(package=package, sha256=before, signer=cert, native=libraries)


def stable(shell, api, pause=time.sleep):
    require(shell("getprop", "ro.kernel.qemu") == "1" or shell("getprop", "ro.boot.qemu") == "1", "Not an emulator")
    require(shell("getprop", "ro.product.cpu.abi") == "x86_64", "Unexpected emulator ABI")
    require(shell("getprop", "ro.build.version.sdk") == str(api), "Wrong Android API")
    pid = shell("pidof", "system_server")
    require(re.fullmatch("[1-9][0-9]*", pid), "Expected one system_server PID")
    for index in range(3):
        if index:
            pause(5)
        require(shell("getprop", "sys.boot_completed") == "1", "Boot incomplete")
        for name in ("package", "activity"):
            require(shell("service", "check", name) == f"Service {name}: found", f"{name} unavailable")
        require(shell("cmd", "package", "path", "android").startswith("package:/"), "Package manager unresponsive")
        require(shell("am", "get-current-user") == "0", "Activity manager unavailable or secondary user")
        require(shell("pidof", "system_server") == pid, "system_server restarted")
    return dict(api=api, system_server=int(pid), samples=3)


def report(before, after, log):
    require(before == after and before.get("api") in (35, 37) and before.get("samples") == 3
            and type(before.get("system_server")) is int and before["system_server"] > 0
            and re.fullmatch(r"emulator-[0-9]+", before.get("serial", "")), "AVD changed or incomplete checks")
    lines = [line.strip() for line in log.splitlines()]
    require([line for line in lines if line.startswith("INSTRUMENTATION_STATUS_CODE:")] ==
            ["INSTRUMENTATION_STATUS_CODE: 1", "INSTRUMENTATION_STATUS_CODE: 0"], "Expected exactly one non-skipped test")
    for key, value in [("class", TEST), ("test", METHOD)]:
        prefix = f"INSTRUMENTATION_STATUS: {key}="
        require([line for line in lines if line.startswith(prefix)] == [prefix + value] * 2, "Unexpected test identity")
    require(lines.count("OK (1 test)") == 1 and lines[-1] == "INSTRUMENTATION_CODE: -1"
            and not any(line.startswith(("INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED", "FAILURES!!!",
                                        "INSTRUMENTATION_RESULT: shortMsg=")) for line in lines), "Incomplete instrumentation")
    return dict(**before, test=f"{TEST}#{METHOD}", log_sha256=hashlib.sha256(log.encode()).hexdigest())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest="mode", required=True)
    files = modes.add_parser("pair")
    files.add_argument("--tools", type=Path, required=True)
    files.add_argument("--abi", choices=MACHINES, required=True)
    files.add_argument("app", type=Path)
    files.add_argument("test", type=Path)
    arm = modes.add_parser("arm")
    arm.add_argument("--tools", type=Path, required=True)
    arm.add_argument("--staged", type=Path, required=True)
    arm.add_argument("--slot", required=True)
    arm.add_argument("app", type=Path)
    device = modes.add_parser("avd")
    device.add_argument("--serial", required=True)
    device.add_argument("--api", type=int, choices=[35, 37], required=True)
    evidence = modes.add_parser("report")
    for name in ("before", "after", "log"):
        evidence.add_argument(name, type=Path)
    args = parser.parse_args()
    if args.mode == "pair":
        result = pair(args.app, args.test, args.abi, args.tools)
    elif args.mode == "arm":
        result = arm_preview(args.app, args.slot, args.tools, args.staged)
    elif args.mode == "report":
        result = report(json.loads(args.before.read_text()), json.loads(args.after.read_text()), args.log.read_bytes().decode())
    else:
        require(re.fullmatch(r"emulator-[0-9]+", args.serial), "Specify an emulator serial")
        result = stable(lambda *cmd: run("adb", "-s", args.serial, "shell", *cmd, timeout=15), args.api)
        result["serial"] = args.serial
    print(json.dumps(result, sort_keys=True))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, zipfile.BadZipFile, struct.error, subprocess.SubprocessError) as error:
        raise SystemExit(str(error)) from error
