# Platform-only Android probe

The optimized target can remove shared Kotlin/AndroidX facade classes that AndroidJUnitRunner expects, before any JUnit test starts. This independent probe uses only Android SDK/Java APIs and runs inside the **installed target app UID**. It checks both packaged Android executables, a loopback wireproxy listener and authentication rejection, then opens the actual optimized WARP settings page. It never registers an account or sends an inference request.

Build NativeProbe.java with JDK 17 and the installed SDK android.jar, convert it with d8, link AndroidManifest.xml with aapt2, add classes.dex, zipalign and sign using the **same certificate as the target app**. Install the probe APK and run:

```bash
adb shell am instrument -w -r ai.opencode.standalone.probe/ai.opencode.standalone.probe.NativeProbe
```

A passing result reports `result=PASS` and normal `appUid >= 10000`. When the target has all-files access, it saves `/sdcard/Download/standalone-warp-04.png`. In the lab, x86_64 ABI fixtures preserve the delivery DEX and UI resources; native binaries and their checksum manifest are replaced by the corresponding Android x86_64 builds. This is not physical ARM64 validation or a live Cloudflare/Zen quota test. Probe APKs and signing keys are not distribution artifacts.
