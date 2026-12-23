#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/../.."
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
missing=0
need() { printf 'Falta %s\n' "$1" >&2; missing=1; }
for cmd in java git python3 jq unzip tar gzip sha256sum; do
    command -v "$cmd" >/dev/null || need "$cmd"
done
[[ -n "$sdk" ]] || need 'ANDROID_HOME ou ANDROID_SDK_ROOT'
[[ -f "$sdk/platforms/android-37.1/android.jar" ]] || need 'a plataforma Android 37.1'
for cmd in zipalign aapt2; do
    [[ -x "$sdk/build-tools/36.0.0/$cmd" ]] || need "Build Tools 36.0.0 ($cmd)"
done
if [[ -n "${OC_KEYSTORE:-}" ]]; then
    [[ -x "$sdk/build-tools/36.0.0/apksigner" ]] || need 'apksigner'
    [[ -s "$OC_KEYSTORE" ]] || need 'o arquivo de assinatura indicado'
fi
if [[ -n "${OC_LOCAL_INPUTS:-}" ]]; then
    for file in bun-host.zip bun-android.zip grammars.tgz; do
        [[ -s "$OC_LOCAL_INPUTS/$file" ]] || need "$file"
    done
    commit=$(jq -r .engine.commit standalone/SOURCES.lock.json)
    git -C "$OC_LOCAL_INPUTS/engine" cat-file -e "$commit^{commit}" 2>/dev/null || need "a revisão do motor $commit"
else
    command -v curl >/dev/null || need 'curl'
fi
cache="${GRADLE_USER_HOME:-$HOME/.gradle}"
if ! compgen -G "$cache/wrapper/dists/gradle-9.8.2-bin/*/gradle-9.8.2/bin/gradle" >/dev/null; then
    if [[ "${OC_GRADLE_OFFLINE:-0}" == 1 ]]; then need 'a distribuição Gradle 9.8.2 no cache do wrapper'
    else echo 'O wrapper precisará baixar o Gradle 9.8.2.' >&2; fi
fi
if ((missing)); then exit 1; fi
echo "Pré-requisitos básicos encontrados. Dependências transitivas serão validadas pelo Bun e pelo Gradle."
