package ai.opencode.app.local;

import android.content.Context;
import android.system.Os;
import java.io.*;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** APK-only toolchain. No networking, postinstall scripts or privileged operations. */
public final class Toolbox {
    private static final String JAVA = "lib/jvm/java-21-openjdk";
    private static final String COMMANDS = "linux bash zip sqlite3 jq python python3 python3.14 pip pip3 node npm npx java javac jar javap javadoc keytool jshell apktool jadx aapt aapt2 zipalign apksigner d8 r8";
    private static volatile String status = "Preparando ferramentas…";
    private static volatile File ready;
    public static String status() { return status; }
    private static void mkdir(File file) throws IOException {
        if (!file.mkdirs() && !file.isDirectory()) throw new IOException("Diretório indisponível");
    }
    private static void link(File from, File to) throws Exception {
        File tmp = new File(to.getPath()+".next");
        tmp.delete();
        Os.symlink(from.getPath(),tmp.getPath());
        Os.rename(tmp.getPath(),to.getPath());
    }
    private static void clean(File dir) throws IOException {
        if (!java.nio.file.Files.isSymbolicLink(dir.toPath()) && dir.isDirectory()) {
            File[] files=dir.listFiles();
            if (files!=null) for(File f:files) clean(f);
        }
        java.nio.file.Files.deleteIfExists(dir.toPath());
    }
    private static void extract(Context ctx,File stage,String hash,String asset) throws Exception {
        clean(stage);
        mkdir(stage);
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try (InputStream raw=ctx.getAssets().open("standalone/"+asset+".zip");
             DigestInputStream in=new DigestInputStream(new BufferedInputStream(raw,131072),digest);
             ZipInputStream zip=new ZipInputStream(in)) {
            byte[] data=new byte[65536];
            ZipEntry entry;
            long total=0;
            while ((entry=zip.getNextEntry())!=null) {
                String name=entry.getName();
                if (name.startsWith("/") || name.contains("../") || name.endsWith("/..")) throw new IOException("Caminho inválido");
                if(entry.isDirectory()) continue;
                File dest=new File(stage,name);
                mkdir(dest.getParentFile());
                try (OutputStream out=new BufferedOutputStream(new FileOutputStream(dest))) {
                    int count;
                    while((count=zip.read(data))!=-1){
                        total+=count;
                        if(total>900L*1024*1024)throw new IOException("Pacote excessivo");
                        out.write(data,0,count);
                    }
                }
                if (!dest.setReadOnly()) throw new IOException("Arquivo não protegido");
            }
            while(in.read(data)!=-1) { /* include the central directory */ }
        }
        StringBuilder actual=new StringBuilder();
        for(byte b:digest.digest()) actual.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        if(!hash.equals(actual.toString()))throw new IOException("Falha na verificação do pacote");
    }
    public static synchronized File install(Context context) throws Exception {
        if (ready!=null && new File(ready,"bin/python").canExecute()) return ready;
        File nativeDir=new File(context.getApplicationInfo().nativeLibraryDir);
        File launcher=new File(nativeDir,"liboct_launch.so");
        if (!launcher.canExecute()) throw new IOException("Esta edição não inclui as ferramentas");
        String hash=manifest(context,"toolbox");
        File parent=new File(context.getNoBackupFilesDir(),"toolbox");
        mkdir(parent);
        File root=new File(parent,hash.substring(0,16));
        if (!root.isDirectory()) {
            File stage=new File(parent,"pending");
            try {
                extract(context,stage,hash,"toolbox");
                File lib = new File(stage,"lib");
                for (String row : java.nio.file.Files.readAllLines(new File(stage,"library-links").toPath())) {
                    String[] names = row.split(" ");
                    if (names.length != 2 || row.contains("/") || row.contains("..")) throw new IOException("Alias inválido");
                    Os.symlink(names[0],new File(lib,names[1]).getPath());
                }
                Os.rename(stage.getPath(),root.getPath());
            } finally { if (stage.exists()) clean(stage); }
        }
        String digest=manifest(context,"linux");
        File addon=new File(parent,"linux-"+digest.substring(0,16));
        if (!addon.isDirectory()) {
            File stage=new File(parent,"pending-linux");
            try {
                extract(context,stage,digest,"linux");
                Os.rename(stage.getPath(),addon.getPath());
            } finally { if (stage.exists()) clean(stage); }
        }
        link(addon,new File(root,"addon"));
        updateDns(context);
        File bin=new File(root,"bin");
        File javaBin=new File(root,JAVA+"/bin");
        mkdir(bin); mkdir(javaBin);
        for(String cmd:COMMANDS.split(" ")) link(launcher,new File(bin,cmd));
        for(String cmd:"java javac jar javap javadoc jshell keytool".split(" ")) link(launcher,new File(javaBin,cmd));
        link(new File(nativeDir,"liboct_jspawnhelper.so"),new File(root,JAVA+"/lib/jspawnhelper"));
        ready=root;
        status="Ferramentas prontas";
        return root;
    }
    private static String manifest(Context context,String asset) throws IOException {
        String hash;
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(context.getAssets().open("standalone/"+asset+".sha256")))){
            hash=reader.readLine();
        }
        if(hash==null || !hash.matches("[0-9a-f]{64}")) throw new IOException("Manifesto inválido");
        return hash;
    }
    public static void configureEngine(Map<String,String> env, Context ctx) {
        // The engine can start before the atomic installation completes.
        try {
            File parent=new File(ctx.getNoBackupFilesDir(),"toolbox");
            configure(env,new File(parent,manifest(ctx,"toolbox").substring(0,16)));
        } catch (IOException ignored) { /* debug builds without CLI assets */ }
    }
    public static void updateDns(Context ctx) {
        try {
            android.net.ConnectivityManager cm=ctx.getSystemService(android.net.ConnectivityManager.class);
            android.net.LinkProperties lp=cm.getLinkProperties(cm.getActiveNetwork());
            StringBuilder servers=new StringBuilder();
            if (lp!=null && !(android.os.Build.VERSION.SDK_INT>=28 && lp.isPrivateDnsActive())) {
                for(java.net.InetAddress ip:lp.getDnsServers()) servers.append("nameserver ").append(ip.getHostAddress()).append("\n");
            }
            File dir=new File(ctx.getNoBackupFilesDir(),"toolbox");
            if (!dir.isDirectory()) return;
            File tmp=File.createTempFile("dns",".tmp",dir);
            try {
                try (FileWriter out=new FileWriter(tmp)) { out.write(servers.toString()); }
                Os.rename(tmp.getPath(),new File(dir,"dns").getPath());
            } finally { tmp.delete(); }
        } catch (Exception ignored) { /* Offline sessions still work. */ }
    }
    public static void prepare(Context context) {
        try { install(context); }
        catch (Exception e) {
            status="Não foi possível preparar as ferramentas. Confira o espaço livre e tente novamente.";
            android.util.Log.w("OpenCodeTools","Tool setup: "+e.getClass().getSimpleName());
        }
    }
    public static void configure(Map<String,String> env,File root) {
        env.put("OC_TOOLS_HOME",root.getPath());
        env.put("JAVA_HOME",new File(root,JAVA).getPath());
        env.put("PATH",new File(root,"bin").getPath()+":"+env.get("PATH"));
    }
    public static void configure(Map<String,String> env) {
        File root=ready;
        if(root!=null) configure(env,root);
    }
}
