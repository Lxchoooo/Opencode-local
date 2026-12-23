#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
node --experimental-strip-types standalone/tests/release-checks.mjs
java -m jdk.compiler/com.sun.tools.javac.Main -d "$tmp" feature/session/src/main/java/ai/opencode/feature/session/SecretFilter.java standalone/tests/PrivacyTest.java app/src/main/java/ai/opencode/app/local/ChatTransfer.java standalone/tests/ChatTransferTest.java
java -cp "$tmp" PrivacyTest
java -cp "$tmp" ChatTransferTest "$tmp"
python3 standalone/tests/test_harness_launcher.py
python3 - <<'PY'
import xml.etree.ElementTree as xml
from pathlib import Path
for f in Path(".").glob("**/src/main/**/*.xml"): xml.parse(f)
print("Android XML OK")
PY
bash -n standalone/scripts/build-production.sh
bash -n standalone/scripts/check-110.sh
