#!/usr/bin/env bash
# Build only from current sources. No test signing, no Lab package.
set -euo pipefail
cd "$(dirname "$0")/../.."
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
bash standalone/scripts/check-build-inputs.sh
gradleFlags=()
if [[ "${OC_GRADLE_OFFLINE:-0}" == 1 ]]; then gradleFlags+=(--offline); fi
export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
export OC_VERSION_NAME=1.1.0 OC_VERSION_CODE=101
dir=app/src/main/jniLibs/arm64-v8a
manifest=app/src/main/assets/standalone/runtime-arm64-v8a.properties
(
    unset OC_STORE_PASSWORD OC_KEY_PASSWORD OC_KEYSTORE OC_SIGNING_KEYSTORE_BASE64
    tmp="$(mktemp -d)"
    trap 'rm -rf -- "$tmp"' EXIT
    export OPENCODE_SOURCE="$tmp/engine" ANDROID_ABI=arm64-v8a
    git init -q "$OPENCODE_SOURCE"
    remote=$(jq -r .engine.url standalone/SOURCES.lock.json)
    if [[ -n "${OC_LOCAL_INPUTS:-}" ]]; then remote=$(realpath "$OC_LOCAL_INPUTS/engine"); fi
    git -C "$OPENCODE_SOURCE" fetch --depth 1 "$remote" "$(jq -r .engine.commit standalone/SOURCES.lock.json)"
    git -C "$OPENCODE_SOURCE" checkout -q --detach FETCH_HEAD
    bash standalone/scripts/download-bun.sh "$tmp/bun"
    export PATH="$tmp/bun/bun-linux-x64:$PATH"
    export ANDROID_BUN="$tmp/bun/bun-linux-aarch64-android/bun"
    mkdir -p "$dir"
    bash standalone/scripts/build-engine.sh
    for marker in OC_PROJECT_HUB OC_WARP_PROOF search_text "No active observation confirmed during recovery"; do
        grep -aFq "$marker" "$dir/libopencode.so"
    done
    if [[ ! -f "$dir/libocpty.so" ]]; then
    if [[ -n "${OC_LOCAL_INPUTS:-}" ]]; then echo "Faltam os auxiliares ARM64 do ZIP." >&2; exit 1; fi
    curl -fsSL --retry 2 https://github.com/taldoshawn/Opencode-local/releases/download/v0.8.8-harness-preview/OpenCode-0.8.8-harness-preview-arm64.apk -o "$tmp/base.apk"
    echo "5ce8e963f62b943e2104c6d400ebe492f491469ec5ae5406481fff61080b9ebb  $tmp/base.apk" | sha256sum -c -
    python3 standalone/scripts/verify-apk-runtime.py "$tmp/base.apk"
    python3 - "$tmp/base.apk" "$dir" <<'PY'
import pathlib, runpy, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    for name in runpy.run_path('standalone/scripts/verify-apk-runtime.py')['RUNTIME'] - {'libopencode.so'}:
        (pathlib.Path(sys.argv[2])/name).write_bytes(z.read('lib/arm64-v8a/'+name))
PY
    else
        python3 - "$manifest" "$dir" <<'CHECK'
import sys,hashlib,pathlib
directory=pathlib.Path(sys.argv[2])
for line in pathlib.Path(sys.argv[1]).read_text().splitlines():
    name,digest=line.split("=",1)
    if name!="libopencode.so":
        assert hashlib.sha256((directory/name).read_bytes()).hexdigest()==digest,name
CHECK
    fi
    python3 standalone/scripts/stage-manifest.py arm64-v8a
)
python3 - "$manifest" "$dir" <<'PY'
import hashlib,pathlib,runpy,sys
names=runpy.run_path("standalone/scripts/verify-apk-runtime.py")["RUNTIME"]
manifest=dict(line.split("=",1) for line in pathlib.Path(sys.argv[1]).read_text().splitlines())
assert set(manifest)==names
for name in names:
    with (pathlib.Path(sys.argv[2])/name).open("rb") as library:
        if hashlib.file_digest(library,"sha256").hexdigest()!=manifest[name]: raise ValueError(name)
PY
python3 standalone/tests/test_harness_launcher.py
env -u OC_STORE_PASSWORD -u OC_KEY_PASSWORD -u OC_KEYSTORE -u OC_SIGNING_KEYSTORE_BASE64 bash gradlew "${gradleFlags[@]}" --no-daemon --max-workers=2 -PstandaloneProduction=true :app:assembleOptimized :feature:session:testDebugUnitTest --tests '*ExportPrivacyTest*'
apk=app/build/outputs/apk/optimized/app-optimized-unsigned.apk
test -s app/build/outputs/mapping/optimized/mapping.txt
python3 standalone/scripts/verify-apk-runtime.py "$apk"
zipalign -c -P 16 4 "$apk"
if [[ -z "${OC_KEYSTORE:-}" ]]; then
    echo "APK sem assinatura, ainda não instalável: $apk"
    exit 0
fi
: "${OC_PRODUCTION_ALIAS:?}" "${OC_STORE_PASSWORD:?}" "${OC_KEY_PASSWORD:?}" "${OC_PRODUCTION_CERT_SHA256:?}"
dest=app/build/outputs/apk/optimized/OpenCode-1.1.0-arm64.apk
apksigner sign --ks "$OC_KEYSTORE" --ks-key-alias "$OC_PRODUCTION_ALIAS" --ks-pass env:OC_STORE_PASSWORD --key-pass env:OC_KEY_PASSWORD --v1-signing-enabled false --v2-signing-enabled true --out "$dest" "$apk"
bash standalone/scripts/check-110.sh "$dest" "$OC_PRODUCTION_CERT_SHA256"
