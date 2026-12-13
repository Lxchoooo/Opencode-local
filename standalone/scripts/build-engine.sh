#!/usr/bin/env bash
set -euo pipefail
APP=$(cd -- "$(dirname -- "$0")/../.." && pwd)
: "${OPENCODE_SOURCE:?Set to the official v2.4.4 checkout}"
: "${ANDROID_BUN:?Set to the verified official Bun 1.4.4 Android executable}"
test "$(git -C "$OPENCODE_SOURCE" rev-parse HEAD)" = 5b84793faccfc258d866080ae3d9bdc3586c6ae9
mkdir -p "$OPENCODE_SOURCE/packages/cli/.android-port"
cp "$APP/standalone/engine/"*.ts "$OPENCODE_SOURCE/packages/cli/.android-port/"
(cd "$OPENCODE_SOURCE" && bun install --frozen-lockfile --ignore-scripts)
ANDROID_APP="$APP" bun "$OPENCODE_SOURCE/packages/cli/.android-port/build.ts"
