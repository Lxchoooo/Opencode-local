#!/usr/bin/env bash
# Disposable Android builds. Artifact retention is restricted by the calling workflow.
set -euo pipefail
[[ ${GITHUB_REPOSITORY:-} == taldoshawn/Opencode-local ]]
chat=false
case "${GITHUB_REF:-}:$1" in
  refs/heads/codex/chat-performance-test:35|refs/heads/codex/chat-performance-test:arm64) chat=true ;;
  refs/heads/codex/v11-android-test:*) ;;
  *) exit 2 ;;
esac
case "$1" in
  preflight|37) api=37; image='system-images;android-37.1;google_apis_ps16k;x86_64'; gpu=swangle ;;
  35) api=35; image='system-images;android-35;google_apis;x86_64'; gpu=software ;;
  arm64|arm17-pair) api=0 ;;
  *) exit 2 ;;
esac
tools="$ANDROID_HOME/build-tools/36.0.0"
gate=standalone/scripts/v11-ci-gate.py
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$tools:$PATH"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
packages=('platforms;android-37.1' 'build-tools;36.0.0')
if [[ $1 != preflight ]]; then packages+=('ndk;27.2.12479018'); fi
if ((api)); then
  packages+=(platform-tools emulator "$image")
  sudo apt-get -o Acquire::Retries=2 update -qq
  sudo apt-get install -y --no-install-recommends libpulse0 acl
fi
if ((api == 37)); then
  alternative='system-images;android-37.1;google_apis;x86_64'
  timeout 120s sdkmanager --list >sdk-images.txt </dev/null
  if awk '{print $1}' sdk-images.txt | grep -Fx "$alternative" >/dev/null; then
    image=$alternative
    packages[-1]=$image
  else
    echo "::error::No alternate official API 37.1 image. The ps16k AVD lost system_server in run 50321762903."
    exit 1
  fi
  echo "API 37.1 image=$image renderer=$gpu"
fi
if ! timeout 15m sdkmanager "${packages[@]}" </dev/null 2>&1 | tee "$RUNNER_TEMP/sdk-install.log"; then
  grep -qF 'Error on ZipFile unknown archive' "$RUNNER_TEMP/sdk-install.log" || exit 1
  sleep 15
  # Retry only the official SDK download using a new temporary directory.
  scratch=$(mktemp -d)
  TMPDIR="$scratch" JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$scratch" timeout 15m sdkmanager "${packages[@]}" </dev/null
fi
test -s "$ANDROID_HOME/platforms/android-37.1/android.jar"
test -x "$tools/aapt2"
export ANDROID_JAR="$ANDROID_HOME/platforms/android-37.1/android.jar"
python3 -B standalone/tests/test_private_android_gate.py
mkdir -p work
boot_device() {
  test -s "$ANDROID_HOME/${image//;/\/}/source.properties"
  test -c /dev/kvm
  sudo setfacl -m "u:$(id -un):rw" /dev/kvm
  export ANDROID_SERIAL=emulator-5554
  export ANDROID_AVD_HOME="$RUNNER_TEMP/v11-avd"
  mkdir "$ANDROID_AVD_HOME"
  printf 'no\n' | timeout 90s avdmanager create avd --name v11 --device pixel_6 --package "$image" --path "$ANDROID_AVD_HOME/v11.avd"
  cfg="$ANDROID_AVD_HOME/v11.avd/config.ini"
  sed -i '/^disk\.dataPartition\.size[[:space:]]*=/d' "$cfg"
  printf '\ndisk.dataPartition.size=4096M\n' >> "$cfg"
  adb start-server
  [[ -z "$(adb devices | awk 'NR>1 && NF')" ]]
  graphics=()
  if ((api == 37)); then
    emulator -help-gpu >work/gpu-modes.txt 2>&1 || true
    grep -qw swangle work/gpu-modes.txt || { echo "::error::No confirmed swangle support"; exit 1; }
  fi
  if ((api == 37)); then graphics=(-memory 4096 -cores 2); fi
  emulator "${graphics[@]}" -avd v11 -port 5554 -accel on -no-window -no-audio -no-boot-anim -no-snapshot -gpu "$gpu" >work/emulator.log 2>&1 &
  emulator_pid=$!
  trap 'timeout 10s adb -s emulator-5554 emu kill >/dev/null 2>&1 || true; kill "$emulator_pid" 2>/dev/null || true' EXIT
  device=(adb -s "$ANDROID_SERIAL")
  timeout 180s "${device[@]}" wait-for-device
  timeout 480s "${device[@]}" shell 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done'
  probe=(python3 "$gate" avd --serial "$ANDROID_SERIAL" --api "$api")
  check_boot() {
    "${probe[@]}" >work/start.json || return 1
    if ((api == 37)); then
      sleep 50
      "${probe[@]}" >work/stable.json || return 1
      cmp work/start.json work/stable.json || return 1
    fi
  }
  if ! check_boot; then
    # Only emit known service states, PIDs and crash counts from the blank AVD.
    for sample in 1 2 3; do
      for name in package activity; do
        state=$(timeout 8s "${device[@]}" shell service check "$name" | tr -d '\r' || true)
        case "$state" in
          "Service $name: found"|"Service $name: not found") echo "$state" ;;
          *) echo "$name unexpected response" ;;
        esac
      done
      for process in system_server surfaceflinger; do
        pid=$(timeout 8s "${device[@]}" shell pidof "$process" | tr -d '\r' || true)
        if [[ $pid =~ ^[1-9][0-9]*$ ]]; then echo "$process=$pid"; else echo "$process unavailable"; fi
      done
      sleep 4
    done
    timeout 12s "${device[@]}" logcat -b crash -d -t 2000 >work/crash.log || true
    for marker in surfaceflinger system_server FatalSignal libvulkan OutOfMemoryError SIGABRT SIGSEGV; do
      echo "$marker count=$(grep -icF "$marker" work/crash.log || true)"
    done
    exit 1
  fi
  "${device[@]}" shell svc wifi disable
  "${device[@]}" shell svc data disable
  "${device[@]}" shell cmd connectivity airplane-mode enable
  # Keep this disposable AVD interactive throughout compilation, install and UI polling.
  "${device[@]}" shell settings put system screen_off_timeout 3600000
  "${device[@]}" shell svc power stayon true
  "${device[@]}" shell input keyevent KEYCODE_WAKEUP
  "${device[@]}" shell input keyevent 82
  release=$("${device[@]}" shell getprop ro.build.version.release | tr -d '\r')
  full=$("${device[@]}" shell getprop ro.build.version.sdk_full | tr -d '\r')
  [[ $api == 35 && ( $release == 15 || $release == 15.0 ) ||
     $api == 37 && ( $release == 17 || $release == 17.0 ) && $full == 37.1 ]]
  [[ "$(adb devices | awk 'NR>1 && NF {print $1, $2}')" == "$ANDROID_SERIAL device" ]]
  "${probe[@]}" >work/ready.json
  cmp work/start.json work/ready.json
  cat work/ready.json
  echo "Verified release=$release full=$full"
}
if [[ $1 == preflight ]]; then
  boot_device
  exit 0
fi
if ((api)); then abi=x86_64; target=x86_64-linux-android; else abi=arm64-v8a; target=aarch64-linux-android; fi
export ANDROID_ABI="$abi"
export OC_RUST_FETCH_DEPS=1
bash standalone/scripts/stage-rust-checkpoint.sh "$abi"
bash standalone/scripts/stage-rust-mock.sh "$abi"
export OPENCODE_SOURCE="$PWD/work/engine" GIT_SOURCE="$PWD/work/git" RIPGREP_SOURCE="$PWD/work/ripgrep"
export BORINGSSL_SOURCE="$PWD/work/boringssl" GOOGLETEST_SOURCE="$PWD/work/googletest"
export GO_EXECUTABLE
GO_EXECUTABLE=$(command -v go)
git init -q work/engine
git -C work/engine fetch --depth 1 "$(jq -r .engine.url standalone/SOURCES.lock.json)" "$(jq -r .engine.commit standalone/SOURCES.lock.json)"
git -C work/engine checkout --detach FETCH_HEAD
git clone -q --depth 1 --branch v2.52.0 https://github.com/git/git.git work/git
git clone -q --depth 1 --branch 15.1.0 https://github.com/BurntSushi/ripgrep.git work/ripgrep
git clone -q --depth 1 --branch android-13.0.0_r1 https://android.googlesource.com/platform/external/boringssl work/boringssl
git clone -q --depth 1 --branch release-1.11.0 https://github.com/google/googletest.git work/googletest
python3 -m pip install cmake==3.31.6 ninja==1.11.1.3
rustup toolchain install 1.91.1 --profile minimal --target "$target"
bash standalone/scripts/download-bun.sh "$PWD/work/bun"
export PATH="$PWD/work/bun/bun-linux-x64:$PATH"
export ANDROID_BUN="$PWD/work/bun/bun-linux-aarch64-android/bun"
if ((api)); then
  curl -fsSL --retry 2 https://github.com/oven-sh/bun/releases/download/bun-v1.4.4/bun-linux-x64-android-baseline.zip -o work/android-x64.zip
  echo 'a7ee2956033938c14a7fc10ce7cc0c755acd688340c2a218adc75ff6ca767ded  work/android-x64.zip' | sha256sum -c -
  unzip -q work/android-x64.zip -d work/bun
  export ANDROID_BUN="$PWD/work/bun/bun-linux-x64-android-baseline/bun"
fi
bash standalone/scripts/build-engine.sh
bash standalone/scripts/build-pty.sh
bash standalone/scripts/build-tools.sh
bash standalone/scripts/build-spake.sh
python3 standalone/scripts/stage-manifest.py "$abi"
cc -shared -fPIC -O2 -Wall -Wextra -Werror standalone/native/pty.c -o work/libocpty-host.so
python3 standalone/tests/test_pty.py "$PWD/work/libocpty-host.so"
rm -rf -- work/engine work/git work/ripgrep work/boringssl work/googletest work/bun
export OC_VERSION_NAME="rust-test-${GITHUB_SHA:0:12}"
mkdir -p .local
test ! -e .local/debug.keystore
keytool -genkeypair -keystore .local/debug.keystore -storepass android -keypass android -alias androiddebugkey -dname 'CN=Disposable Android Test' -keyalg RSA -keysize 2048 -validity 2
gradle=(bash standalone/scripts/gradle-ci.sh -PstandaloneLocalPreview=false "-PstandaloneTestAbi=$abi" -PstandaloneTestBuildType=rustCheckpoint)
shopt -s nullglob
if [[ $1 == arm17-pair ]]; then
  cert=$(keytool -exportcert -keystore .local/debug.keystore -storepass android -alias androiddebugkey | sha256sum | cut -d' ' -f1)
  python3 standalone/scripts/arm17-pair.py --ci-dependencies --tools "$tools" --cert "$cert"
  echo "Build-only verification: no device, no installation"
  cat app/build/outputs/apk/arm17.json
  exit 0
fi
if (( ! api )); then
  slot="p${GITHUB_RUN_ID}a${GITHUB_RUN_ATTEMPT}"
  if $chat; then gradle+=(-PstandaloneChatR8=true); fi
  "${gradle[@]}" "-PstandaloneCheckpointSlot=$slot" :app:assembleRustCheckpoint
  apps=(app/build/outputs/apk/rustCheckpoint/*.apk)
  (( ${#apps[@]} == 1 ))
  python3 "$gate" arm --slot "$slot" --tools "$tools" --staged "work/rust-checkpoint-jni/$abi" "${apps[0]}"
  if $chat; then
    test -s app/build/outputs/mapping/rustCheckpoint/mapping.txt
    unzip -tq "${apps[0]}" >/dev/null
    sha256sum "${apps[0]}" >work/arm64.sha256
  fi
  exit 0
fi
debug_checks() {
  bash standalone/scripts/gradle-ci.sh :server:testDebugUnitTest :feature:composer:testDebugUnitTest :feature:transcript:testDebugUnitTest \
    :feature:session:testDebugUnitTest :feature:drawer:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
}
if $chat; then
  "${gradle[@]}" :feature:media:testDebugUnitTest --tests ai.opencode.feature.media.DiffPageTest \
    :feature:transcript:testDebugUnitTest --tests '*TranscriptArrivalsTest' --tests '*TextFadeBudgetTest' \
    --tests '*MarkdownStreamTests.largeUnicodeTailSettlesAfterInterruptionAndReplacement' :app:assembleBenchmark
fi
"${gradle[@]}" :feature:composer:testDebugUnitTest --tests ai.opencode.feature.composer.modelpicker.OnePickerCatalogLayoutTests \
  :feature:transcript:testDebugUnitTest --tests ai.opencode.feature.transcript.rows.InlineRowsTests \
  :app:testRustCheckpointUnitTest --tests ai.opencode.app.local.RustCheckpointAdapterTests \
  --tests ai.opencode.app.local.LocalSessionTransferTests --tests ai.opencode.app.local.LocalSessionImportTests \
  :app:assembleRustCheckpoint :app:assembleRustCheckpointAndroidTest
apps=(app/build/outputs/apk/rustCheckpoint/*.apk)
tests=(app/build/outputs/apk/androidTest/rustCheckpoint/*.apk)
(( ${#apps[@]} == 1 && ${#tests[@]} == 1 ))
python3 "$gate" pair --tools "$tools" --abi "$abi" "${apps[0]}" "${tests[0]}"
for lib in libocrustcheckpoint.so libocrustmock.so; do
  unzip -p "${apps[0]}" "lib/$abi/$lib" | cmp - "work/rust-checkpoint-jni/$abi/$lib"
done
sha256sum "${apps[0]}" "${tests[0]}" >work/pair.sha256
boot_device
class=ai.opencode.app.local.RustCheckpointInstrumentedTest
results=app/build/outputs/androidTest-results
instrument() {
  local suite=$1 method=$2
  local filter="$class#$method"
  [[ ! -e "$results" && ! -e "work/reports/$suite/$method" ]]
  echo "Running $filter"
  "${probe[@]}" >work/current.json
  cmp work/start.json work/current.json
  timeout 30m ./gradlew --stacktrace -PstandaloneLocalPreview=false "-PstandaloneTestAbi=$abi" -PstandaloneTestBuildType=rustCheckpoint "-Pandroid.testInstrumentationRunnerArguments.class=$filter" \
    -Pandroid.testInstrumentationRunnerArguments.rustMock=true -Pandroid.testInstrumentationRunnerArguments.offlineRoundTrip=true \
    :app:connectedRustCheckpointAndroidTest --rerun >"work/$suite.log" 2>&1 || {
    echo "$suite gradle exit=$?"
    timeout 15s "${device[@]}" logcat -d -t 12000 >work/device.log || true
    python3 - "$results" "work/$suite.log" work/device.log <<'DIAG'
from pathlib import Path
import re, sys
xml = list(Path(sys.argv[1]).rglob("TEST-*.xml"))
print("XML reports", len(xml))
for source, paths in (("JUnit", xml), ("Gradle", [Path(sys.argv[2])]), ("AVD", [Path(sys.argv[3])])):
    data = "\n".join(p.read_text(errors="replace")[-4000000:] for p in paths)
    # Never publish device logs, assertion content, command lines, or user values.
    for marker in ("INSTALL_FAILED", "No tests found", "Process crashed", "Could not resolve", "Starting 1 tests", "No space left", "daemon disappeared", "FAILED", "Timed out", "TestRunner: started", "TestRunner: finished", "FATAL EXCEPTION", "UnsatisfiedLinkError", "Fatal signal", "Bun composer", "Send message", "Review draft", "Add attachment", "edited Bun draft", "visible Reply", "Requires a fresh disposable emulator", "Unable to find instrumentation"):
        if marker.lower() in data.lower():
            print(source, marker)
    for info in re.findall(r"awake=(?:true|false)|active=(?:app|system|permission|none|other)|UI-(?:count|fields)=[0-9]+|UI-tags=\[[a-zA-Z ,]{0,200}\]", data)[:5]:
        print(source, info)
    matches = re.findall(r"(?:BunReturnUi|RustCheckpointInstrumentedTest|BunRoundTrip|RustMockEngine|RustPreviewActivity|LocalEngineClient|RustArchiveImport)\.kt:[0-9]+|\b[A-Z][A-Za-z]{1,45}(?:Exception|Error)\b|:app:[a-zA-Z]+ FAILED|INSTALL_FAILED_[A-Z_]+",data)
    print(source, list(dict.fromkeys(matches))[:40])
DIAG
    "${probe[@]}" || true
    df -h "$PWD" | awk 'NR==2 {print "Free space", $4}'
    echo "::error::$suite instrumentation failed"
    exit 1
  }
  "${probe[@]}" >work/current.json
  cmp work/start.json work/current.json
  check=(python3 standalone/scripts/check-instrumentation.py "$results" --class "$class" --device "$ANDROID_SERIAL")
  "${check[@]}" --method "$method" --exact-count 1
  sha256sum -c work/pair.sha256
  mv "$results" "work/reports/$suite/$method"
  find "work/reports/$suite/$method" -name 'TEST-*.xml' -exec sha256sum {} +
  echo "PASS api=$api suite=$suite method=$method"
}
mkdir work/reports
mkdir work/reports/{continuity,checkpoint}
instrument continuity launcherBunRustSameBun
instrument checkpoint composerResolvesPackagedPreviewPanel
instrument checkpoint previewSelectsEchoSendsReconnectsAndClosesActivity
instrument checkpoint mockPromptRequiresExplicitOptIn
instrument checkpoint isolatesScopesAndReopensWithoutReplay
python3 standalone/scripts/check-instrumentation.py work/reports/checkpoint --class "$class" --device "$ANDROID_SERIAL" --exact-count 4
python3 standalone/scripts/check-instrumentation.py work/reports --class "$class" --device "$ANDROID_SERIAL" --exact-count 5

if ((api == 35)); then
  if $chat; then bash standalone/scripts/chat-smoke.sh; fi
  timeout 15s "${device[@]}" emu kill
  wait "$emulator_pid" || true
  trap - EXIT
  debug_checks
fi
