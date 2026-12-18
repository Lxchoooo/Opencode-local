"""Build and verify a new offline pair only. Never install, contact a device or generate a signer."""
import argparse
import json
from pathlib import Path
import re
import runpy
import secrets
import subprocess

root = Path(__file__).resolve().parents[2]
gate = runpy.run_path(str(Path(__file__).with_name("v11-ci-gate.py")))
require = gate["require"]


def build(tools, cert, ci_dependencies=False):
    require(re.fullmatch("[a-f0-9]{64}", cert), "Expected disposable certificate SHA-256")
    require((root / ".local/debug.keystore").is_file(), "Missing pre-provisioned disposable signer")
    out = root / "app/build/outputs/apk"
    folders = [out / "rustCheckpoint", out / "androidTest/rustCheckpoint"]
    require(not any(folder.exists() for folder in folders), "Use a fresh checkout")
    slot = f"p{10**17 + secrets.randbelow(9 * 10**17)}a1"
    gradle = ["bash", "standalone/scripts/gradle-ci.sh"] if ci_dependencies else ["./gradlew", "--offline"]
    subprocess.run([*gradle, "--no-build-cache", "-PstandaloneLocalPreview=false",
                    "-PstandaloneTestAbi=arm64-v8a", "-PstandaloneTestBuildType=rustCheckpoint",
                    f"-PstandaloneCheckpointSlot={slot}", ":app:assembleRustCheckpoint",
                    ":app:assembleRustCheckpointAndroidTest"], cwd=root, check=True)
    (app,), (test,) = [list(folder.glob("*.apk")) for folder in folders]
    preview = gate["arm_preview"](app, slot, tools, root / "work/rust-checkpoint-jni/arm64-v8a")
    pair = gate["pair"](app, test, "arm64-v8a", tools, gate["APP"] + "." + slot)
    require(preview == pair["apks"][0] and preview["signer"] == cert, "Wrong signing identity or APK")
    receipt = dict(slot=slot, cert=cert, appHash=preview["sha256"], testHash=pair["apks"][1]["sha256"],
                   app=preview["package"], test=pair["apks"][1]["package"])
    with (out / "arm17.json").open("x") as stream:
        json.dump(receipt, stream, indent=2)
    print("Verified pair and receipt in app/build/outputs/apk")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tools", type=Path, required=True)
    parser.add_argument("--cert", required=True)
    parser.add_argument("--ci-dependencies", action="store_true", help="Allow Gradle to fetch build dependencies")
    args = parser.parse_args()
    build(args.tools, args.cert, args.ci_dependencies)
