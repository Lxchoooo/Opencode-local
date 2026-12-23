package ai.opencode.server.project;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;

/** Private, device-local index. Project membership is never read from user-provided files. */
public final class ProjectVault {
    private static final Object LOCK = new Object();
    private static final Pattern ID=Pattern.compile("[a-zA-Z0-9_-]{1,64}");
    private static final Pattern SKILL=Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final long FILE_LIMIT=100L*1024*1024, TOTAL=256L*1024*1024;
    private final File base, projects;
    public ProjectVault(File home) throws IOException {
        base=dir(new File(home.getCanonicalFile(),"project-hub"));
        projects=dir(new File(home.getCanonicalFile(),"projects"));
    }
    public static final class Entry {
        public final String id, name, directory;
        public Entry(String id,String name,String directory){this.id=id;this.name=name;this.directory=directory;}
    }
    public static final class Skill {
        public final String name, body;
        public final boolean enabled;
        Skill(String n,String b,boolean e){name=n;body=b;enabled=e;}
    }
    public static final class Snapshot {
        public final Entry project;
        public final String instructions, notes, output;
        public final List<Skill> skills;
        public final List<File> files;
        Snapshot(Entry e,String i,String n,String o,List<Skill> s,List<File> f){
            project=e; instructions=i; notes=n;output=o;skills=s;files=f;
        }
    }
    static File checked(File f) throws IOException {
        if (!f.isAbsolute() || !f.equals(f.getCanonicalFile()) || Files.isSymbolicLink(f.toPath()))
            throw new IOException("Caminho inválido ou com atalho.");
        return f;
    }
    static File dir(File f) throws IOException {
        checked(f);
        if (!f.isDirectory() && !f.mkdirs() && !f.isDirectory()) throw new IOException("Não foi possível abrir a pasta.");
        return checked(f);
    }
    private static String read(File f,int limit) throws IOException {
        if (!checked(f).exists()) return "";
        if(!f.isFile() || f.length()>limit) throw new IOException("Arquivo inválido ou grande demais.");
        try(InputStream input=Files.newInputStream(f.toPath(), LinkOption.NOFOLLOW_LINKS)){
            byte[] bytes=ai.opencode.core.io.BoundedInput.read(input, limit+1);
            if(bytes.length>limit) throw new IOException("Arquivo alterado durante a leitura.");
            return new String(bytes,StandardCharsets.UTF_8);
        }
    }
    private static void write(File f,String text,int limit) throws IOException {
        checked(f);
        byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
        if(bytes.length>limit || text.indexOf(0)>=0) throw new IOException("Texto inválido ou acima de "+limit+" bytes.");
        File tmp=File.createTempFile("save-", ".tmp",dir(f.getParentFile()));
        try{
            try(FileOutputStream out=new FileOutputStream(tmp)){out.write(bytes);out.getFD().sync();}
            Files.move(tmp.toPath(),checked(f).toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        }finally{tmp.delete();}
    }
    private static String key(String value) {
        try{
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out=new StringBuilder();
            for(byte b:digest) out.append(String.format(Locale.ROOT,"%02x",b&255));
            return out.toString();
        }catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static boolean valid(String id){return ID.matcher(id).matches() && !id.startsWith("oc-chat-");}
    private File area(String id) throws IOException {
        if(!valid(id) || !checked(new File(projects,id)).isDirectory()) throw new IOException("Projeto indisponível.");
        return checked(new File(base,"data/"+id));
    }
    public Entry entry(String id) throws IOException {
        String title=read(new File(area(id),"title"),240);
        return new Entry(id,title.isEmpty()?id:title,new File(projects,id).getPath());
    }
    public Entry create(String name) throws IOException {
        synchronized(LOCK) {
            String id="p-"+UUID.randomUUID().toString().replace("-","");
            String title=title(name);
            File root=new File(projects,id);
            if(!root.mkdir()) throw new IOException("Não foi possível criar o projeto.");
            try { write(new File(area(id),"title"),title,240);return entry(id); }
            catch(IOException e){root.delete();throw e;}
        }
    }
    private String title(String value) throws IOException {
        String v=value.trim();
        if(v.isEmpty() || v.length()>60 || v.matches("(?s).*\\p{Cntrl}.*"))throw new IOException("Use de 1 a 60 caracteres no nome.");
        return v;
    }
    public void rename(String id,String value) throws IOException {
        synchronized(LOCK) {write(new File(area(id),"title"),title(value),240);}
    }
    public void output(String id,String path) throws IOException {
        synchronized(LOCK) {
            if(!path.isEmpty()) {
                File folder=checked(new File(path));
                if(!folder.isDirectory() || !folder.canWrite()) throw new IOException("Pasta sem acesso de escrita.");
            }
            write(new File(area(id),"output"),path,4096);
        }
    }
    public String output(String id) throws IOException {return read(new File(area(id),"output"),4096);}
    public void saveText(String id,boolean memory,String text,String previous) throws IOException {
        synchronized(LOCK) {
            File a=area(id);
            File file=memory ? new File(a,"MEMORY.md") : new File(projects,id+"/AGENTS.md");
            if(!read(file,16384).equals(previous))throw new IOException("O arquivo mudou. Reabra antes de salvar.");
            write(file,text,memory?8192:16384);
        }
    }
    private File skillDir(String id,String name) throws IOException {
        if(!SKILL.matcher(name).matches() || name.length()>60)throw new IOException("Use um nome como revisar-apk, com até 60 caracteres.");
        return checked(new File(area(id),"skills/"+name));
    }
    public void saveSkill(String id,String name,String body,boolean enabled,boolean fresh) throws IOException {
        synchronized(LOCK) {
            File dir=skillDir(id,name);
            List<File> existing=children(new File(area(id),"skills"));
            if(!fresh && !dir.isDirectory())throw new IOException("Skill removida. Reabra o projeto.");
            if(fresh && existing.size()>=32)throw new IOException("Limite de 32 skills por projeto.");
            if(enabled){
                long total=body.getBytes(StandardCharsets.UTF_8).length;
                for(File item:existing) if(!item.equals(dir) && "1".equals(read(new File(item,"enabled"),1)))
                    total+=checked(new File(item,"SKILL.md")).length();
                if(total>16384)throw new IOException("Skills ativas excedem 16 KiB. Desative outra skill ou reduza o texto.");
            }
            if(fresh && dir.exists())throw new IOException("Já existe uma skill com esse nome.");
            if(body.getBytes(StandardCharsets.UTF_8).length>8192 || body.indexOf(0)>=0)throw new IOException("Skill excede 8 KiB ou contém texto inválido.");
            if(body.trim().isEmpty())throw new IOException("Escreva as instruções da skill.");
            File toggle=new File(dir,"enabled");
            File skillFile=new File(dir,"SKILL.md");
            boolean wasActive="1".equals(read(toggle,1));
            if(!enabled && wasActive) Files.delete(checked(toggle).toPath());
            try {write(skillFile,body,8192);}
            catch(IOException err){
                if(!enabled && wasActive)write(toggle,"1",1);
                throw err;
            }
            if(enabled) write(toggle,"1",1);
        }
    }
    public void removeSkill(String id,String name) throws IOException {
        synchronized(LOCK){
            File d=skillDir(id,name);
            for(String file:new String[]{"enabled","SKILL.md"})Files.deleteIfExists(checked(new File(d,file)).toPath());
            Files.deleteIfExists(d.toPath());
        }
    }
    private static List<File> children(File f) throws IOException {
        if(!checked(f).exists())return Collections.emptyList();
        File[] list=f.listFiles();
        if(list==null)throw new IOException("Falha ao listar o projeto.");
        Arrays.sort(list,Comparator.comparing(File::getName));
        for(File item:list)checked(item);
        return Arrays.asList(list);
    }
    public Snapshot snapshot(String id) throws IOException {
        synchronized(LOCK){
            File a=area(id);
            File rules=checked(new File(projects,id+"/AGENTS.md"));
            List<Skill> skills=new ArrayList<>();
            for(File d:children(new File(a,"skills"))){
                File b=new File(d,"SKILL.md");
                if(d.isDirectory() && b.isFile()) skills.add(new Skill(d.getName(),read(b,8192),"1".equals(read(new File(d,"enabled"),1))));
            }
            return new Snapshot(entry(id),read(rules,16384),read(new File(a,"MEMORY.md"),8192),output(id),skills,children(new File(a,"shared")));
        }
    }
    static String fileName(String name) throws IOException {
        if(name.isEmpty() || name.length()>150 || name.startsWith(".") || name.contains("/") || name.contains("\\") ||
            name.matches("(?s).*\\p{Cntrl}.*")) throw new IOException("Nome inválido ou arquivo oculto.");
        return name;
    }
    private static void copy(InputStream input,File target,long limit) throws IOException {
        checked(target);
        if(target.exists())throw new IOException("Já existe um arquivo com esse nome.");
        File part=File.createTempFile("import-", ".part",dir(target.getParentFile()));
        try{
            try(FileOutputStream out=new FileOutputStream(part)){
                byte[] buf=new byte[65536];long bytes=0;
                for(int n;(n=input.read(buf))!=-1;){
                    bytes+=n;
                    if(bytes>limit)throw new IOException("Limite de 100 MiB por arquivo e 256 MiB por projeto.");
                    out.write(buf,0,n);
                }
                out.getFD().sync();
            }
            Files.move(part.toPath(),checked(target).toPath());
        }finally{part.delete();}
    }
    public void add(String id,String name,InputStream source) throws IOException {
        synchronized(LOCK){
            File shared=new File(area(id),"shared");
            List<File> files=children(shared);
            if(files.size()>=128) throw new IOException("Limite de 128 arquivos.");
            long free=TOTAL;
            for(File f:files)free-=f.length();
            copy(source,new File(shared,fileName(name)),Math.min(free,FILE_LIMIT));
        }
    }
    public void remove(String id,String name) throws IOException {
        synchronized(LOCK){Files.delete(checked(new File(area(id),"shared/"+fileName(name))).toPath());}
    }
    public String member(String cwd) throws IOException {
        File folder=new File(cwd);
        if(projects.equals(folder.getParentFile()) && valid(folder.getName()) && checked(folder).isDirectory()) return folder.getName();
        String id=read(new File(base,"rooms/"+key(cwd)),64);
        return valid(id)?id:"";
    }
    public int sync(String id,File cwd) throws IOException {
        synchronized(LOCK){
            if(!member(cwd.getPath()).equals(id))throw new IOException("Conversa fora do projeto.");
            return seed(id,cwd);
        }
    }
    private int seed(String id,File cwd)throws IOException{
        if(!checked(cwd).isDirectory())throw new IOException("Conversa sem pasta.");
        int count=0;
        for(File f:children(new File(area(id),"shared"))){
            File dst=checked(new File(cwd,"project-files/"+fileName(f.getName())));
            if(dst.exists())continue;
            try(InputStream stream=Files.newInputStream(f.toPath(),LinkOption.NOFOLLOW_LINKS)){copy(stream,dst,FILE_LIMIT);}
            count++;
        }
        return count;
    }
    public void attach(String id,File cwd)throws IOException {
        synchronized(LOCK){
            if(!valid(id))throw new IOException("Projeto inválido.");
            if(!cwd.getName().matches("oc-chat-[a-f0-9]{32}")) throw new IOException("Pasta de conversa inválida.");
            String before=member(cwd.getPath());
            if(before.equals(id))return;
            if(!before.isEmpty())throw new IOException("Esta conversa já pertence a outro projeto.");
            area(id);
            seed(id,cwd);
            write(new File(base,"rooms/"+key(cwd.getPath())),id,64);
        }
    }
}
