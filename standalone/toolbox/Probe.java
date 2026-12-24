package ai.opencode.probe;
import ai.opencode.app.local.Toolbox;
import android.util.Log;
import java.io.*;
public class Probe extends android.app.Activity {
    protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        new Thread(() -> {
            int failures=0;
            try {
                long start = android.os.SystemClock.elapsedRealtime();
                File root=Toolbox.install(this);
                Log.i("ToolProbe","setup_ms="+(android.os.SystemClock.elapsedRealtime()-start));
                File alpine=new File(root.getParentFile(),"alpine-3.22");
                if (alpine.exists()) throw new IOException("Linux started too soon");
                try(InputStream src=getAssets().open("tree-2.2.1-r0.apk")) {
                    java.nio.file.Files.copy(src,new File(getFilesDir(),"tree-2.2.1-r0.apk").toPath());
                }
                for(String command:new String[]{
                    "bash -c 'echo ok'", "jq --version", "sqlite3 :memory: 'select 42'", "zip -v",
                    "linux -c 'cat /etc/alpine-release && echo stored >/root/check && echo shared >/work/check'",
                    "grep shared check && linux cat /root/check",
                    "linux apk --no-network add /work/tree-2.2.1-r0.apk",
                    "linux tree --version", "linux apk --no-network del tree",
                    "linux -c '! apk --no-network info -e tree && test -L /usr/bin/tree'",
                    "linux apk --no-cache add tree && linux tree --version",
                    "python -c 'import ssl,sqlite3,json,ctypes;print(ssl.OPENSSL_VERSION)'",
                    "pip --version","node -v","npm -v","java -version","javac -version","apktool --version",
                    "jadx --version","aapt version","aapt2 version","d8 --version","apksigner version"}) {
                    long before = android.os.SystemClock.elapsedRealtime();
                    ProcessBuilder pb=new ProcessBuilder("/system/bin/sh","-c",command).redirectErrorStream(true);
                    pb.directory(getFilesDir());
                    pb.environment().put("HOME",getFilesDir().getPath());
                    pb.environment().put("TMPDIR",getCacheDir().getPath());
                    Toolbox.configure(pb.environment(),root);
                    Process p=pb.start();
                    try(BufferedReader b=new BufferedReader(new InputStreamReader(p.getInputStream()))){
                        String s;int i=0;
                        while((s=b.readLine())!=null)if(i++<14)Log.i("ToolProbe",s);
                    }
                    int rc=p.waitFor();
                    Log.i("ToolProbe",command+" ms="+(android.os.SystemClock.elapsedRealtime()-before)+" rc="+rc);
                    if(rc!=0) failures++;
                }
            } catch(Throwable t){Log.e("ToolProbe","failed",t);failures++;}
            Log.i("ToolProbe","DONE failures="+failures);
        }).start();
    }
}
