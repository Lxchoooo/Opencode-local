#!/usr/bin/env bash
# Standalone test build. Reuses only verified helper binaries when rebuilding the engine.
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${ANDROID_HOME:?Set ANDROID_HOME to a licensed SDK with platform 37.1}"
export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
export OC_VERSION_NAME=0.9.8 OC_VERSION_CODE=97
dir=app/src/main/jniLibs/arm64-v8a
manifest=app/src/main/assets/standalone/runtime-arm64-v8a.properties
if [[ "${1:-}" == --rebuild-runtime ]]; then
    tmp="$(mktemp -d)"
    trap 'rm -rf -- "$tmp"' EXIT
    export OPENCODE_SOURCE="$tmp/engine" ANDROID_ABI=arm64-v8a
    git init -q "$OPENCODE_SOURCE"
    git -C "$OPENCODE_SOURCE" fetch --depth 1 "$(jq -r .engine.url standalone/SOURCES.lock.json)" "$(jq -r .engine.commit standalone/SOURCES.lock.json)"
    git -C "$OPENCODE_SOURCE" checkout -q --detach FETCH_HEAD
    bash standalone/scripts/download-bun.sh "$tmp/bun"
    export PATH="$tmp/bun/bun-linux-x64:$PATH"
    export ANDROID_BUN="$tmp/bun/bun-linux-aarch64-android/bun"
    mkdir -p "$dir"
    bash standalone/scripts/build-engine.sh
    curl -fsSL --retry 2 https://github.com/taldoshawn/Opencode-local/releases/download/v0.8.8-harness-preview/OpenCode-0.8.8-harness-preview-arm64.apk -o "$tmp/base.apk"
    echo "5ce8e963f62b943e2104c6d400ebe492f491469ec5ae5406481fff61080b9ebb  $tmp/base.apk" | sha256sum -c -
    python3 standalone/scripts/verify-apk-runtime.py "$tmp/base.apk"
    python3 - "$tmp/base.apk" "$dir" <<'PY'
import pathlib, runpy, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    for name in runpy.run_path('standalone/scripts/verify-apk-runtime.py')['RUNTIME'] - {'libopencode.so'}:
        (pathlib.Path(sys.argv[2])/name).write_bytes(z.read('lib/arm64-v8a/'+name))
PY
    python3 standalone/scripts/stage-manifest.py arm64-v8a
fi
python3 - "$manifest" "$dir" <<'PY'
import hashlib,pathlib,runpy,sys
names=runpy.run_path("standalone/scripts/verify-apk-runtime.py")["RUNTIME"]
manifest=dict(line.split("=",1) for line in pathlib.Path(sys.argv[1]).read_text().splitlines())
assert set(manifest)==names
for name in names:
    with (pathlib.Path(sys.argv[2])/name).open("rb") as library:
        if hashlib.file_digest(library,"sha256").hexdigest()!=manifest[name]: raise ValueError(name)
PY
mkdir -p .local
if [[ ! -e .local/debug.keystore ]]; then
    keytool -genkeypair -keystore .local/debug.keystore -storepass android -keypass android -alias androiddebugkey -dname "CN=OpenCode Local Lab" -keyalg RSA -keysize 2048 -validity 3000
fi
options=()
if [[ "${OC_LAB_NO_SHRINK:-0}" == 1 ]]; then options+=(-PstandaloneLabNoShrink=true); fi
bash gradlew --no-daemon --max-workers="${OC_LAB_WORKERS:-2}" "${options[@]}" :app:assembleLab
apk=app/build/outputs/apk/lab/app-lab.apk
test -s "$apk"
if [[ "${OC_LAB_NO_SHRINK:-0}" != 1 ]]; then test -s app/build/outputs/mapping/lab/mapping.txt; fi
python3 standalone/scripts/verify-apk-runtime.py "$apk"
zipalign -c -P 16 4 "$apk"
apksigner verify --verbose --print-certs "$apk"
badging="$(aapt2 dump badging "$apk")"
[[ $(grep '^package:' <<<"$badging") == "package: name='ai.opencode.standalone.lab' versionCode='97' versionName='0.9.8-lab' "* ]]
[[ $(grep '^native-code:' <<<"$badging") == "native-code: 'arm64-v8a'" ]]
if grep -q '^application-debuggable' <<<"$badging"; then exit 1; fi
sha256sum "$apk" > "$apk.sha256"
cat "$apk.sha256"
