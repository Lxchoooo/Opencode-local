#!/usr/bin/env bash
set -euo pipefail
PROJECT="$(cd "$(dirname "$0")/../../.." && pwd)"
: "${ANDROID_HOME:?Set ANDROID_HOME}" "${JAVA_HOME:?Set JAVA_HOME}"
ANDROID_JAR="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-37.1/android.jar}"
TOOLS="${ANDROID_BUILD_TOOLS:-$ANDROID_HOME/build-tools/37.0.0}"
OUT="$PROJECT/.local/android-native-probe"
mkdir -p "$OUT/classes" "$OUT/dex"
"$JAVA_HOME/bin/javac" -source 17 -target 17 -classpath "$ANDROID_JAR" -d "$OUT/classes" "$PROJECT/standalone/tests/android-native-probe/NativeProbe.java"
"$TOOLS/d8" --min-api 33 --lib "$ANDROID_JAR" --output "$OUT/dex" "$OUT/classes/ai/opencode/standalone/probe/NativeProbe.class"
"$TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest "$PROJECT/standalone/tests/android-native-probe/AndroidManifest.xml" -o "$OUT/raw.apk"
python3 - "$OUT" <<'PY'
from pathlib import Path
import zipfile,sys
out=Path(sys.argv[1])
with zipfile.ZipFile(out/'raw.apk','a',compression=zipfile.ZIP_DEFLATED) as z:z.write(out/'dex/classes.dex','classes.dex')
PY
"$TOOLS/zipalign" -f -P 16 4 "$OUT/raw.apk" "$OUT/probe.apk"
"$TOOLS/apksigner" sign --ks "${PROBE_KEYSTORE:-$PROJECT/.local/debug.keystore}" --ks-pass "${PROBE_STORE_PASS:-pass:android}" --key-pass "${PROBE_KEY_PASS:-pass:android}" "$OUT/probe.apk"
printf '%s\n' "$OUT/probe.apk"
