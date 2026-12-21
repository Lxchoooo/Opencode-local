#!/usr/bin/env bash
# Offline. Supply the original public APK, then optionally the signed optimized candidate.
set -euo pipefail
[[ $# == 1 || $# == 2 ]] || exit 2
here=$(cd "$(dirname "$0")" && pwd)
export APKSIGNER="${APKSIGNER:-apksigner}"
check() {
    local apk=$1 code=$2 version=$3 report
    bash "$here/verify-preview-signing.sh" "$apk"
    report=$(aapt2 dump badging "$apk")
    [[ $(grep '^package:' <<<"$report") == "package: name='ai.opencode.standalone.harness' versionCode='$code' versionName='$version' "* ]]
    [[ $(grep '^native-code:' <<<"$report") == "native-code: 'arm64-v8a'" ]]
    grep -q "^launchable-activity: name='ai.opencode.app.MainActivity'" <<<"$report"
    if grep -q '^application-debuggable' <<<"$report"; then exit 1; fi
    zipalign -c -P 16 4 "$apk"
    unzip -tq "$apk"
    python3 "$here/verify-apk-runtime.py" "$apk"
    sha256sum "$apk"
}
[[ $(sha256sum "$1" | cut -d' ' -f1) == 5ce8e963f62b943e2104c6d400ebe492f491469ec5ae5406481fff61080b9ebb ]]
check "$1" 88 0.8.8-harness-preview
if [[ $# == 2 ]]; then
    check "$2" 89 0.9.0
    launchers=$(aapt2 dump badging "$2" | grep -c '^launchable-activity:')
    [[ $launchers == 1 ]] || { echo "Expected exactly one launcher" >&2; exit 1; }
else
    echo "Baseline only. Candidate and installed update pending."
fi
