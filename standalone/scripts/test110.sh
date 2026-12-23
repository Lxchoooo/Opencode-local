#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main core/src/main/java/ai/opencode/core/io/BoundedInput.java -d "$tmp" server/src/main/java/ai/opencode/server/project/ProjectVault.java standalone/tests/ProjectVaultTest.java
java -cp "$tmp" ProjectVaultTest "$tmp"
node --experimental-strip-types standalone/tests/projects.mjs "$tmp"
node standalone/tests/layout-fixture.mjs
bash standalone/scripts/test100.sh
node standalone/scripts/test-harness-node.mjs
