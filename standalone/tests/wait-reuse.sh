#!/usr/bin/env bash
# Usage: bash standalone/tests/wait-reuse.sh /path/to/prepared/engine
set -euo pipefail
packages="$(cd "$1/packages" && pwd)"
here="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf -- "$tmp"' EXIT
mkdir -p "$tmp/cli/port"
ln -s "$packages/core" "$tmp/core"
ln -s "$packages/cli/node_modules" "$tmp/cli/node_modules"
cp "$here"/../engine/{android-wait-job,managed-device,effort}.ts "$here/wait-reuse.test.ts" "$tmp/cli/port/"
cd "$tmp/cli/port"
bun test wait-reuse.test.ts
