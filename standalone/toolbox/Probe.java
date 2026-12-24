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
                File root=Toolbox.install(this);
                for(String command:new String[]{"bash -c 'echo ok'","jq --version","sqlite3 :memory: 'select 42'","zip -v","linux -c 'cat /etc/alpine-release && apk info && echo stored >/root/check && echo shared >/work/check'","linux -c 'cat /root/check && cat /work/check && apk --no-network add busybox'","python -c 'import ssl,sqlite3,json,ctypes;print(ssl.OPENSSL_VERSION)'","pip --version","node -v","npm -v","java -version","javac -version","apktool --version","jadx --version","aapt version","aapt2 version","d8 --version","apksigner version"}) {
                    ProcessBuilder pb=new ProcessBuilder("/system/bin/sh","-c",command).redirectErrorStream(true);
                    pb.directory(getFilesDir());
                    pb.environment().put("HOME",getFilesDir().getPath());
                    pb.environment().put("TMPDIR",getCacheDir().getPath());
                    Toolbox.configure(pb.environment(),root);
                    Process p=pb.start();
                    try(BufferedReader b=new BufferedReader(new InputStreamReader(p.getInputStream()))){
                        String s;int i=0;
                        while((s=b.readLine())!=null)if(i++<6)Log.i("ToolProbe",s);
                    }
                    int rc=p.waitFor();
                    Log.i("ToolProbe",command+" rc="+rc);
                    if(rc!=0) failures++;
                }
            } catch(Throwable t){Log.e("ToolProbe","failed",t);failures++;}
            Log.i("ToolProbe","DONE failures="+failures);
        }).start();
    }
}
