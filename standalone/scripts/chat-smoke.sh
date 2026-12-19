#!/usr/bin/env bash
# Only the dedicated offline CI emulator. Emit markers, never the raw device log.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${GITHUB_REPOSITORY:-} == taldoshawn/Opencode-local &&
   ${GITHUB_REF:-} == refs/heads/codex/chat-performance-test && ${ANDROID_SERIAL:-} == emulator-5554 ]]
device=(adb -s "$ANDROID_SERIAL")
probe() {
  python3 standalone/scripts/v11-ci-gate.py avd --serial "$ANDROID_SERIAL" --api 35 >work/chat-device.json
  cmp work/start.json work/chat-device.json
  [[ $("${device[@]}" shell settings get global airplane_mode_on | tr -d '\r') == 1 ]]
}
probe
shopt -s nullglob
apk=(app/build/outputs/apk/benchmark/*.apk)
(( ${#apk[@]} == 1 ))
timeout 120s "${device[@]}" install -t "${apk[0]}"
pkg=ai.opencode.standalone.benchmark
component=$pkg/ai.opencode.app.ChatBenchmarkActivity
focused() {
  "${device[@]}" shell dumpsys window | grep -F 'mCurrentFocus=' | grep -F "$component" >/dev/null
}
wait_marker() {
  for _ in {1..120}; do
    if "${device[@]}" logcat -d --pid="$pid" -v raw -s ChatFixture:I | tr -d '\r' | grep -Fx "$1" >/dev/null; then
      focused
      return
    fi
    sleep 0.5
  done
  echo "::error::Missing fixture marker $1"
  exit 1
}
swipe() {
  focused
  "${device[@]}" shell input swipe 400 "$1" 400 "$2" 220
}
for scenario in pinned detached fling; do
  echo "Starting $scenario"
  timeout 60s "${device[@]}" shell am start -W -S -n "$component" --es scenario "$scenario" >/dev/null
  pid=$("${device[@]}" shell pidof "$pkg" | tr -d '\r')
  [[ $pid =~ ^[1-9][0-9]*$ ]]
  wait_marker "ready $scenario"
  if [[ $scenario == detached ]]; then
    swipe 550 1700
    sleep 0.6
    swipe 550 1700
  fi
  wait_marker "start $scenario"
  if [[ $scenario == fling ]]; then
    for direction in down down up up down down; do
      if [[ $direction == down ]]; then swipe 550 1700; else swipe 1700 550; fi
      sleep 1.7
    done
  fi
  wait_marker "done $scenario"
  echo "PASS functional chat $scenario"
done
probe
