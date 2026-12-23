#!/usr/bin/env bash
# Compilação com o motor ARM64 incluído no pacote de fontes.
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${ANDROID_HOME:?Defina o caminho do SDK Android local}"
test -s "$ANDROID_HOME/platforms/android-37.1/android.jar"
test -x "$ANDROID_HOME/build-tools/36.0.0/apksigner"
python3 - <<'PY'
import hashlib,pathlib
base=pathlib.Path('app/src/main')
manifest=dict(line.split('=',1) for line in (base/'assets/standalone/runtime-arm64-v8a.properties').read_text().splitlines())
assert len(manifest)==8 and "libcodex.so" in manifest
for name,expected in manifest.items():
    assert pathlib.Path(name).name == name
    with (base/'jniLibs/arm64-v8a'/name).open('rb') as f:
        if hashlib.file_digest(f,'sha256').hexdigest()!=expected:
            raise ValueError('Biblioteca alterada: '+name)
print('8 bibliotecas ARM64 verificadas')
PY
export OC_VERSION_NAME=1.4.0 OC_VERSION_CODE=104
gradle --no-configuration-cache -Pandroid.builder.sdkDownload=false --max-workers=4 -PstandaloneProduction=true "$@" :app:assembleOptimized
