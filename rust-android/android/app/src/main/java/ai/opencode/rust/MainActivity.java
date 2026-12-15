package ai.opencode.rust;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Debug;
import android.view.View;
import android.widget.Toast;

public final class MainActivity extends Activity {
    static { System.loadLibrary("opencode_rust"); }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private native void nativeCreate(String directory);
    private native void nativeAction(int action);
    private native boolean nativePoll();
    private native void nativeDestroy();
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (nativePoll()) handler.postDelayed(this, 250);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        nativeCreate(getFilesDir().getAbsolutePath());
        handler.post(poll);
    }
    public void listen(View view, int action) {
        view.setOnClickListener(v -> {
            nativeAction(action);
            handler.removeCallbacks(poll);
            handler.post(poll);
        });
    }
    public void memory() {
        Debug.MemoryInfo info = new Debug.MemoryInfo();
        Debug.getMemoryInfo(info);
        String rss = "indisponível";
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader("/proc/self/status"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("VmRSS:")) { rss = line.substring(6).trim(); break; }
            }
        } catch (java.io.IOException ignored) { }
        Toast.makeText(this, "Agora — PSS: " + info.getTotalPss() + " KiB; RSS: " + rss, Toast.LENGTH_LONG).show();
    }
    @Override public void onDestroy() {
        nativeDestroy();
        handler.removeCallbacks(poll);
        super.onDestroy();
    }
}
