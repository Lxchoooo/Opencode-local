#!/usr/bin/env bash
set -euo pipefail
DEST=${1:?Pass a build tooling directory}
mkdir -p "$DEST"
if [[ -n "${OC_LOCAL_INPUTS:-}" ]]; then
    cp -- "$OC_LOCAL_INPUTS/bun-host.zip" "$DEST/bun-host.zip"
    cp -- "$OC_LOCAL_INPUTS/bun-android.zip" "$DEST/bun-android.zip"
else
    curl --fail --location --retry 2 https://github.com/oven-sh/bun/releases/download/bun-v1.4.4/bun-linux-x64.zip -o "$DEST/bun-host.zip"
    curl --fail --location --retry 2 https://github.com/oven-sh/bun/releases/download/bun-v1.4.4/bun-linux-aarch64-android.zip -o "$DEST/bun-android.zip"
fi
(cd "$DEST" && sha256sum -c - <<'SUMS'
bf8ccbfb2b0b80159e0f9a6d15c55317add8077534dbc6130a3edb52fccb395c  bun-host.zip
d72e42c60e895ccbc16144bb1e0e0ad7ee384841c35b5501a7ec28b4d6d759c9  bun-android.zip
SUMS
)
unzip -oq "$DEST/bun-host.zip" -d "$DEST"
unzip -oq "$DEST/bun-android.zip" -d "$DEST"
