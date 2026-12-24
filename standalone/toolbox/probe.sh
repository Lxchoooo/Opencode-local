set -eu
export ANDROID_NDK_HOME="$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -1)"
python3 standalone/toolbox/pack.py x86_64 tmp/main
export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
platform="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir -p tmp/{classes,dex}
javac --release 11 -cp "$platform" -d tmp/classes app/src/main/java/ai/opencode/app/local/Toolbox.java standalone/toolbox/Probe.java
cd tmp
echo '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="ai.opencode.probe"><uses-sdk android:minSdkVersion="29" android:targetSdkVersion="35"/><uses-permission android:name="android.permission.ACCESS_NETWORK_STATE"/><uses-permission android:name="android.permission.INTERNET"/><application android:extractNativeLibs="true" android:debuggable="false"><activity android:name=".Probe" android:exported="true"/></application></manifest>' > AndroidManifest.xml
jar cf probe.jar -C classes .
d8 --lib "$platform" --min-api 29 --output dex probe.jar
aapt package -f -M AndroidManifest.xml -I "$platform" -F probe.apk
cp dex/classes.dex .
mv main/jniLibs lib
mv main/assets .
zip -q -0 -r probe.apk classes.dex lib assets
zipalign -f 4 probe.apk test.apk
keytool -genkeypair -keystore test.jks -storepass android -keypass android -alias test -dname 'CN=Test' -keyalg RSA -validity 3
apksigner sign --ks test.jks --ks-pass pass:android test.apk
