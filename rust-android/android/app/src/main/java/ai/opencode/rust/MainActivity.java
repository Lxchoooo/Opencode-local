package ai.opencode.rust;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.WindowInsets;
import android.widget.ScrollView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Debug;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.widget.Toast;

public final class MainActivity extends Activity {
    static { System.loadLibrary("opencode_rust"); }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private native void nativeCreate(String directory);
    private native void nativeAction(int action);
    private native boolean nativePoll();
    private native void nativeDestroy();
    private native void nativeImport(int operation, String name, byte[] data);
    private native void nativeArchive(int operation, String name, int descriptor);
    private byte[] pendingExport;
    private static final int SAVE_DOCUMENT = 80;
    private static final int IMPORT_PROJECT = 35;
    private static final int EXPORT_PROJECT = 36;

    public int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    public void showRoot(View root) {
        final int padding = dp(10);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(padding + bars.left, padding + bars.top, padding + bars.right,
                    padding + Math.max(bars.bottom, keyboard.bottom));
            }
            return insets;
        });
        setContentView(root);
        root.requestFocus();
        root.requestApplyInsets();
    }

    public void follow(View view) {
        if (view instanceof ScrollView) {
            ScrollView scroll = (ScrollView) view;
            scroll.post(() -> scroll.smoothScrollTo(0, scroll.getChildAt(0).getHeight()));
        }
    }

    public void showError(String error) {
        Toast.makeText(this, error, Toast.LENGTH_LONG).show();
    }

    public void pickDocument(int operation) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, operation);
    }

    public void saveDocument(byte[] data, boolean markdown) {
        pendingExport = data;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.setType(markdown ? "text/markdown" : "application/json");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_TITLE, markdown ? "OpenCode.md" : "OpenCode.json");
        startActivityForResult(intent, SAVE_DOCUMENT);
    }

    public void chooseProjectArchive(int operation) {
        boolean exporting = operation == EXPORT_PROJECT;
        Intent intent = new Intent(exporting ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
        intent.setType(exporting ? "application/x-tar" : "*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        if (exporting) intent.putExtra(Intent.EXTRA_TITLE, "OpenCode-Project.tar");
        startActivityForResult(intent, operation);
    }

    private void transferArchive(int operation, Uri uri) {
        new Thread(() -> {
            try {
                String name = "Projeto importado.tar";
                if (operation == IMPORT_PROJECT) {
                    try (Cursor cursor = getContentResolver().query(uri,
                            new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                            name = cursor.getString(0);
                        }
                    }
                }
                try (ParcelFileDescriptor descriptor = getContentResolver()
                        .openFileDescriptor(uri, operation == EXPORT_PROJECT ? "wt" : "r")) {
                    if (descriptor == null) throw new java.io.IOException("Documento indisponível.");
                    nativeArchive(operation, name, descriptor.detachFd());
                }
            } catch (java.io.IOException | SecurityException exception) {
                nativeArchive(operation, "Falha ao acessar o arquivo de projeto.", -1);
            }
        }, "oc-project-document").start();
    }

    @Override
    protected void onActivityResult(int operation, int result, Intent intent) {
        super.onActivityResult(operation, result, intent);
        if (operation == IMPORT_PROJECT || operation == EXPORT_PROJECT) {
            if (result == RESULT_OK && intent != null && intent.getData() != null)
                transferArchive(operation, intent.getData());
            else
                nativeArchive(operation, "", -1);
            handler.removeCallbacks(poll);
            handler.post(poll);
            return;
        }
        byte[] export = pendingExport;
        if (operation == SAVE_DOCUMENT) pendingExport = null;
        if (result != RESULT_OK || intent == null || intent.getData() == null) return;
        Uri uri = intent.getData();
        new Thread(() -> {
            try {
                if (operation == SAVE_DOCUMENT) {
                    if (export == null) throw new java.io.IOException("A exportação expirou.");
                    try (OutputStream stream = getContentResolver().openOutputStream(uri, "wt")) {
                        if (stream == null) throw new java.io.IOException("Destino indisponível.");
                        stream.write(export);
                    }
                    runOnUiThread(() -> showError("Conversa exportada."));
                    return;
                }
                int limit = operation == 18 ? 1024 * 1024 : 2 * 1024 * 1024;
                String name = "Importado.txt";
                try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0);
                }
                byte[] data;
                try (InputStream stream = getContentResolver().openInputStream(uri);
                        ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                    if (stream == null) throw new java.io.IOException("Documento indisponível.");
                    byte[] chunk = new byte[8192];
                    int count;
                    while ((count = stream.read(chunk)) != -1) {
                        if (buffer.size() + count > limit) throw new java.io.IOException("Documento acima do limite de importação.");
                        buffer.write(chunk, 0, count);
                    }
                    data = buffer.toByteArray();
                }
                final String displayName = name;
                runOnUiThread(() -> {
                    if (!isDestroyed()) nativeImport(operation, displayName, data);
                });
            } catch (java.io.IOException | SecurityException exception) {
                runOnUiThread(() -> showError("Falha ao acessar o documento: " + exception.getMessage()));
            }
        }, "oc-document").start();
    }
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (nativePoll()) handler.postDelayed(this, 250);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (android.os.Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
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
