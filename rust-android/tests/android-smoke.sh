#!/usr/bin/env bash
set -euo pipefail
evidence=rust-android/device-evidence
mkdir -p "$evidence"
trap 'adb logcat -d -s AndroidRuntime > "$evidence/android-runtime.txt" || true' EXIT
adb install --no-incremental "$RUNNER_TEMP/emulator-only.apk"
adb logcat -c
ready=false
for attempt in 1 2 3; do
    adb shell am start -W -n ai.opencode.local.rust/ai.opencode.rust.MainActivity
    sleep 3
    adb shell uiautomator dump /sdcard/opencode-rust.xml
    adb pull /sdcard/opencode-rust.xml "$evidence/portrait.xml"
    outcome="$(python3 - "$evidence/portrait.xml" <<'PYCODE'
import sys
import xml.etree.ElementTree as ET

nodes = list(ET.parse(sys.argv[1]).iter("node"))
ours = [n for n in nodes if n.get("package") == "ai.opencode.local.rust"]
if (any(n.get("text") == "OpenCode Local Rust" for n in ours)
        and any(n.get("class") == "android.widget.EditText" for n in ours)):
    print("ready")
elif any(n.get("package") == "android" and n.get("resource-id") == "android:id/alertTitle"
         and n.get("text") == "Pixel Launcher isn't responding" for n in nodes):
    print("launcher-anr")
else:
    print("missing-app-ui")
PYCODE
    )"
    if [[ "$outcome" == ready ]]; then
        ready=true
        break
    fi
    if [[ "$outcome" != launcher-anr ]]; then
        echo "OpenCode Rust UI did not render."
        exit 1
    fi
    cp "$evidence/portrait.xml" "$evidence/launcher-anr-$attempt.xml"
    adb shell am force-stop com.google.android.apps.nexuslauncher
done
[[ "$ready" == true ]]
adb shell dumpsys meminfo ai.opencode.local.rust > rust-android/device-evidence/memory-idle-x86_64.txt
cat rust-android/device-evidence/memory-idle-x86_64.txt
adb shell getprop ro.build.version.sdk > rust-android/device-evidence/android-api.txt
adb shell getprop ro.product.cpu.abi > rust-android/device-evidence/abi.txt
adb exec-out screencap -p > rust-android/device-evidence/portrait.png
python3 rust-android/tests/android-actions.py
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 2
adb shell uiautomator dump /sdcard/opencode-rust-landscape.xml
adb pull /sdcard/opencode-rust-landscape.xml rust-android/device-evidence/landscape.xml
adb exec-out screencap -p > rust-android/device-evidence/landscape.png
adb shell dumpsys meminfo ai.opencode.local.rust > rust-android/device-evidence/memory-landscape-x86_64.txt
cat rust-android/device-evidence/memory-landscape-x86_64.txt
adb logcat -d -s AndroidRuntime > rust-android/device-evidence/android-runtime.txt
python3 - <<'PY'
from pathlib import Path
import xml.etree.ElementTree as ET
root=ET.fromstring(Path('rust-android/device-evidence/landscape.xml').read_text())
assert any(n.get('text')=='OpenCode Local Rust' for n in root.iter('node')), 'UI absent after rotation'
logs=Path('rust-android/device-evidence/android-runtime.txt').read_text()
assert 'FATAL EXCEPTION' not in logs, logs
PY
rm "$RUNNER_TEMP/emulator-only.apk"
