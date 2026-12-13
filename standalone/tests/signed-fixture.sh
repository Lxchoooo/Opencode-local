#!/usr/bin/env bash
# Generate only local synthetic APKs. Nothing is uploaded.
set -euo pipefail
: "${ANDROID_HOME:?}"
tools="$ANDROID_HOME/build-tools/36.0.0"
target=$1
size=$2
dir=$(mktemp -d)
trap 'python3 -c "import shutil,sys;shutil.rmtree(sys.argv[1])" "$dir"' EXIT
echo '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="local.test.empty"><uses-sdk android:minSdkVersion="33"/><application android:label="Fixture"/></manifest>' >"$dir/AndroidManifest.xml"
echo 'public final class Fixture { public static int add(int a,int b){return a+b;} }' >"$dir/Fixture.java"
javac --release 11 "$dir/Fixture.java"
"$tools/d8" --min-api 33 --output "$dir" "$dir/Fixture.class"
"$tools/aapt2" link --manifest "$dir/AndroidManifest.xml" -I "$(find "$ANDROID_HOME/platforms" -name android.jar |sort -V|tail -1)" -o "$dir/in.apk"
python3 - "$dir" "$size" <<'PY'
from pathlib import Path
import zipfile,sys
root=Path(sys.argv[1])
with zipfile.ZipFile(root/'in.apk','a') as out:
    out.write(root/'classes.dex','classes.dex')
    with out.open('assets/padding','w') as stream:
        for _ in range(int(sys.argv[2])):
            stream.write(bytes(1048576))
PY
keytool -genkeypair -alias test -keystore "$dir/local.jks" -storepass fixture -keypass fixture -keyalg RSA -dname CN=Fixture -validity 2 >/dev/null 2>&1
"$tools/apksigner" sign --ks "$dir/local.jks" --ks-pass pass:fixture --v4-signing-enabled false --out "$target" "$dir/in.apk"
"$tools/apksigner" verify "$target"
