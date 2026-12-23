#!/usr/bin/env bash
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
app=$(cd "$here/../.." && pwd)
bin=$(cd "${1:?Informe o diretório com bun-x64 e bun-arm}" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
cd "$bin"
sha256sum --check <<'SUM'
10702245766b225e70bbf6235fd6b47214fd94b4760d00ffaed8ab0df57ac235  bun-x64
461fda703381e03e8856791cd57093cd79b8f05f2ee262bc69f16c27d2c5575e  bun-arm
SUM
cd "$tmp"
ln -s "$bin" downloads110
python3 "$here/relink.py"
cd engine110
cp "$here/build.ts" .
"$bin/bun-x64" build.ts
test -s libopencode.so
for marker in OC_CODEX_BIN OC_PROJECT_HUB OC_WARP_PROOF search_text; do grep -aqF "$marker" libopencode.so; done
if [[ -n "${OC_ENGINE_OUTPUT:-}" ]]; then
  [[ $OC_ENGINE_OUTPUT == /* ]]
  cp libopencode.so "$OC_ENGINE_OUTPUT"
else
  mkdir -p "$app/app/src/main/jniLibs/arm64-v8a"
  cp libopencode.so "$app/app/src/main/jniLibs/arm64-v8a/"
  python3 "$app/standalone/scripts/stage-manifest.py" arm64-v8a
fi
