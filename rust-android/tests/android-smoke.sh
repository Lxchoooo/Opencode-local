#!/usr/bin/env bash
set -euo pipefail
mkdir -p rust-android/device-evidence
adb install "$RUNNER_TEMP/emulator-only.apk"
adb logcat -c
adb shell am start -W -n ai.opencode.local.rust/ai.opencode.rust.MainActivity
sleep 3
adb shell uiautomator dump /sdcard/opencode-rust.xml
adb pull /sdcard/opencode-rust.xml rust-android/device-evidence/portrait.xml
python3 - <<'PY'
from pathlib import Path
import xml.etree.ElementTree as ET
root=ET.fromstring(Path('rust-android/device-evidence/portrait.xml').read_text())
nodes=list(root.iter('node'))
assert any(n.get('text')=='OpenCode Local Rust' for n in nodes), 'Native Rust UI did not render'
assert any(n.get('class')=='android.widget.EditText' for n in nodes), 'Native text input absent'
PY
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
