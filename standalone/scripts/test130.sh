#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
temp=$(mktemp -d)
trap 'rm -rf -- "$temp"' EXIT
bash standalone/scripts/test110.sh
java -m jdk.compiler/com.sun.tools.javac.Main core/src/main/java/ai/opencode/core/io/BoundedInput.java -d "$temp" app/src/main/java/ai/opencode/app/local/{EditorDrafts,CodexRuntime}.java standalone/tests/{EditorDraftsTest,CodexRuntimeTest,BoundedInputTest}.java
java -cp "$temp" BoundedInputTest
java -cp "$temp" EditorDraftsTest "$temp"
java -cp "$temp" CodexRuntimeTest "$temp" ${OC_CODEX_BIN:+"$OC_CODEX_BIN"}
node --experimental-strip-types standalone/tests/ranked-search.mjs
if [[ -n "${OC_CODEX_BIN:-}" ]]; then
  "${BUN:-bun}" test standalone/tests/{codex,strategy,context-budget,stream-recovery}.test.ts
else
  echo "Para executar também os testes do Codex, defina OC_CODEX_BIN e BUN."
fi
