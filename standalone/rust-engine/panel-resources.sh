#!/usr/bin/env bash
# Package only the preview overlay for JVM tests. No application code or signing.
set -euo pipefail
out=$1
src=app/src/rustCheckpoint
mkdir -p "$out/com/android/tools/test_config" "$out/assets"
sed -e 's/<manifest /<manifest package="ai.opencode.standalone.rustcheckpoint" /' \
    -e 's/android:name="\.local\./android:name="ai.opencode.app.local./' \
    -e 's/ tools:replace="android:label"//' "$src/AndroidManifest.xml" > "$out/AndroidManifest.xml"
aapt2 compile --dir "$src/res" -o "$out/res.zip"
aapt2 link -I "$ANDROID_JAR" --manifest "$out/AndroidManifest.xml" -o "$out/overlay.ap_" "$out/res.zip"
cat > "$out/com/android/tools/test_config.properties" <<PROPS
android_merged_manifest=$out/AndroidManifest.xml
android_merged_resources=$PWD/$src/res
android_merged_assets=$out/assets
android_resource_apk=$out/overlay.ap_
android_custom_package=ai.opencode.standalone.rustcheckpoint
PROPS
