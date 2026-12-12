#!/usr/bin/env bash
set -euo pipefail
APP=$(cd -- "$(dirname -- "$0")/../.." && pwd)
: "${OPENCODE_SOURCE:?Set to the official v2.5.1 checkout}"
: "${ANDROID_BUN:?Set to the verified official Bun 1.4.4 Android executable}"
test "$(git -C "$OPENCODE_SOURCE" rev-parse HEAD)" = d98c6c183c72d0f9aa66108721b2a27c04936df2
mkdir -p "$OPENCODE_SOURCE/packages/cli/.android-port"
cp "$APP/standalone/engine/"*.ts "$OPENCODE_SOURCE/packages/cli/.android-port/"
(cd "$OPENCODE_SOURCE" && bun install --frozen-lockfile --ignore-scripts)
export OPENCODE_MODELS_SNAPSHOT="$(mktemp)"
trap 'rm -f "$OPENCODE_MODELS_SNAPSHOT"' EXIT
gzip -dc "$APP/standalone/engine/models.json.gz" > "$OPENCODE_MODELS_SNAPSHOT"
ANDROID_APP="$APP" bun "$OPENCODE_SOURCE/packages/cli/.android-port/build.ts"
