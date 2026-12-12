package ai.opencode.standalone.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.*;
import java.net.*;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/** Platform-only QA harness: no dependency on Kotlin/AndroidX classes removed from the target by R8. */
public final class NativeProbe extends Instrumentation {
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private void command(File executable, File directory, String... args) throws Exception {
        String[] argv = new String[args.length + 1]; argv[0] = executable.getPath(); System.arraycopy(args, 0, argv, 1, args.length);
        Process process = new ProcessBuilder(argv).directory(directory).redirectErrorStream(true).start();
        try { check(process.waitFor(30, TimeUnit.SECONDS), "Native command timeout"); check(process.exitValue() == 0, "Native command exit=" + process.exitValue()); }
        finally { process.destroyForcibly(); }
    }
    private static boolean contains(AccessibilityNodeInfo node, String text) {
        if (node == null) return false;
        if (node.getText() != null && node.getText().toString().contains(text)) return true;
        for (int index = 0; index < node.getChildCount(); index++) if (contains(node.getChild(index), text)) return true;
        return false;
    }
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle(); File directory = null; Activity activity = null;
        try {
            Context context = getTargetContext();
            int uid = android.os.Process.myUid(); check(uid >= 10000, "Expected normal app UID"); result.putInt("appUid", uid);
            File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
            directory = new File(context.getCacheDir(), "platform-warp-probe"); check(directory.mkdirs() || directory.isDirectory(), "fixture directory");
            command(new File(nativeDir, "libocwgcf.so"), directory, "--help"); result.putString("wgcf", "PASS: Android executable --help");
            int port; try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) { port = socket.getLocalPort(); }
            String key = Base64.getEncoder().encodeToString(new byte[32]);
            // Test-only key, loopback WireGuard peer: no Cloudflare registration, tunnel or inference request.
            byte[] nonzero = new byte[32]; java.util.Arrays.fill(nonzero, (byte)1); key = Base64.getEncoder().encodeToString(nonzero);
            File profile = new File(directory, "fixture.conf");
            String config = "[Interface]\nPrivateKey = " + key + "\nAddress = 172.16.0.2/32\nDNS = 1.1.1.1\nMTU = 1280\n[Peer]\nPublicKey = " + key + "\nAllowedIPs = 0.0.0.0/0\nEndpoint = 127.0.0.1:9\n[http]\nBindAddress = 127.0.0.1:" + port + "\nUsername = fixture\nPassword = local-only\n";
            try (FileOutputStream out = new FileOutputStream(profile)) { out.write(config.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
            File executable = new File(nativeDir, "libocwireproxy.so"); command(executable, directory, "-n", "-c", profile.getPath());
            Process process = new ProcessBuilder(executable.getPath(), "-s", "-c", profile.getPath()).redirectErrorStream(true).redirectOutput(new File(directory, "native.log")).start();
            try {
                long end = SystemClock.elapsedRealtime() + 30000; boolean bound = false;
                while (process.isAlive() && SystemClock.elapsedRealtime() < end && !bound) {
                    try (Socket socket = new Socket()) { socket.connect(new InetSocketAddress("127.0.0.1", port), 500); bound = true; } catch (IOException ignored) { SystemClock.sleep(100); }
                }
                check(bound && process.isAlive(), "wireproxy did not bind without root");
                try (Socket socket = new Socket("127.0.0.1", port)) {
                    socket.setSoTimeout(5000); socket.getOutputStream().write("CONNECT example.invalid:443 HTTP/1.1\r\nHost: example.invalid:443\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    String status = new BufferedReader(new InputStreamReader(socket.getInputStream())).readLine();
                    check(status != null && status.contains("407"), "Anonymous proxy request must be rejected");
                }
                result.putString("wireproxy", "PASS: config, app-UID listener and HTTP 407 without authentication");
            } finally { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS); }
            android.accessibilityservice.AccessibilityServiceInfo service = getUiAutomation().getServiceInfo();
            service.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS | android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            getUiAutomation().setServiceInfo(service);
            int[] pages = {-1, 3, 7, 6, 5};
            String[] labels = {"Configurações", "ADB", "Modelos", "WARP", "Memória"};
            String[] names = {"settings", "adb", "models", "warp", "memory"};
            for (int index = 0; index < pages.length; index++) {
                Intent intent = new Intent().setComponent(new ComponentName(context.getPackageName(), "ai.opencode.app.local.LocalSettingsActivity")).putExtra("localPage", pages[index]).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity = startActivitySync(intent); waitForIdleSync();
                long end = SystemClock.elapsedRealtime() + 120000;
                while (!contains(getUiAutomation().getRootInActiveWindow(), labels[index]) && SystemClock.elapsedRealtime() < end) SystemClock.sleep(200);
                check(contains(getUiAutomation().getRootInActiveWindow(), labels[index]), "Native settings window not visible: " + names[index]);
                Bitmap screenshot = getUiAutomation().takeScreenshot();
                if (screenshot != null) {
                    if (Environment.isExternalStorageManager()) try (FileOutputStream output = new FileOutputStream(new File(Environment.getExternalStorageDirectory(), "Download/standalone-" + names[index] + "-06.png"))) { screenshot.compress(Bitmap.CompressFormat.PNG, 100, output); }
                    screenshot.recycle();
                }
                Activity closing = activity; runOnMainSync(closing::finish); activity = null;
            }
            String[] extraActivities = {"LocalAgentsActivity", "LocalTransfersActivity"};
            String[] extraLabels = {"Agentes", "APK"};
            for (int index = 0; index < extraActivities.length; index++) {
                activity = startActivitySync(new Intent().setComponent(new ComponentName(context.getPackageName(), "ai.opencode.app.local." + extraActivities[index])).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                waitForIdleSync(); long end = SystemClock.elapsedRealtime() + 120000;
                while (!contains(getUiAutomation().getRootInActiveWindow(), extraLabels[index]) && SystemClock.elapsedRealtime() < end) SystemClock.sleep(200);
                check(contains(getUiAutomation().getRootInActiveWindow(), extraLabels[index]), "Native screen not visible: " + extraActivities[index]);
                Activity closing = activity; runOnMainSync(closing::finish); activity = null;
            }
            result.putString("ui", "PASS: optimized native settings, ADB, models, WARP, memory, agents and APKLint pages"); result.putString("result", "PASS");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            StringWriter stack = new StringWriter(); error.printStackTrace(new PrintWriter(stack)); result.putString("failure", stack.toString());
            if (activity != null) { Activity closing = activity; runOnMainSync(closing::finish); }
            finish(Activity.RESULT_CANCELED, result);
        } finally { if (directory != null) { File[] files = directory.listFiles(); if (files != null) for (File file : files) file.delete(); directory.delete(); } }
    }
}
