#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
bash -n standalone/scripts/check-140.sh standalone/scripts/test140.sh standalone/scripts/build-local.sh scripts/restore-runtime.py 2>/dev/null || true
bash standalone/scripts/test130.sh
if command -v bun >/dev/null 2>&1; then
  bun test standalone/tests/guard.test.ts
else
  echo "Bun não encontrado; guard.test.ts não foi executado."
fi
