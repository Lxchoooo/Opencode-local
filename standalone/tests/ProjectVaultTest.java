import ai.opencode.server.project.ProjectVault;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class ProjectVaultTest {
    interface Run {void run() throws Exception;}
    static void reject(Run r) throws Exception {
        try {r.run(); throw new AssertionError("operação deveria ser recusada");}
        catch (IOException expected) {}
    }
    static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    static InputStream text(String str){ return new ByteArrayInputStream(str.getBytes(StandardCharsets.UTF_8)); }
    public static void main(String[] args) throws Exception {
        File root=new File(args[0],"standalone").getCanonicalFile();
        var db=new ProjectVault(root);
        var a=db.create("Calculadora");
        var b=db.create("Site");
        check(!a.id.equals(b.id));
        db.rename(a.id,"Calculadora 2");
        check(db.entry(a.id).name.equals("Calculadora 2"));
        reject(()->db.create("  "));
        reject(()->db.snapshot("../projects"));
        db.saveText(a.id,false,"Regra exclusiva A","");
        db.saveText(a.id,true,"Memória exclusiva A","");
        reject(()->db.saveText(a.id,true,"Alteração concorrente",""));
        db.saveText(b.id,false,"Regra exclusiva B","");
        db.saveSkill(a.id,"validar","Skill autorizada A",true,true);
        db.saveSkill(a.id,"arquivo","Skill desligada",false,true);
        reject(()->db.saveSkill(a.id,"validar","outra",true,true));
        reject(()->db.saveSkill(a.id,"../a","outra",true,true));
        reject(()->db.saveSkill(a.id,"grande","x".repeat(8193),true,true));
        db.add(a.id,"teste.txt",text("versão inicial"));
        reject(()->db.add(a.id,"teste.txt",text("duplicada")));
        reject(()->db.add(a.id,"../outra",text("teste")));
        reject(()->db.add(a.id,".env",text("teste")));
        File[] chat=new File[3];
        for(int i=0;i<3;i++){
            chat[i]=new File(root,"projects/oc-chat-"+"0".repeat(31)+i);
            check(chat[i].mkdir());
            db.attach(i==2?b.id:a.id,chat[i]);
        }
        reject(()->db.attach(b.id,chat[0]));
        reject(()->db.sync(b.id,chat[0]));
        check(db.member(chat[1].getPath()).equals(a.id));
        check(!new File(chat[2],"project-files/teste.txt").exists());
        Path copy=new File(chat[0],"project-files/teste.txt").toPath();
        Files.writeString(copy,"minha cópia");
        db.add(a.id,"depois.md",text("novo"));
        check(db.sync(a.id,chat[0])==1 && db.sync(a.id,chat[0])==0);
        check(Files.readString(copy).equals("minha cópia"));
        check(Files.readString(new File(chat[1],"project-files/teste.txt").toPath()).equals("versão inicial"));
        check(!new File(chat[1],"project-files/depois.md").exists());
        db.remove(a.id,"teste.txt");
        check(Files.exists(copy) && db.snapshot(a.id).files.size()==1);
        check(db.snapshot(a.id).skills.size()==2);
        db.output(a.id,chat[1].getParent());
        check(db.output(a.id).equals(chat[1].getParent()) && db.output(b.id).isEmpty());
        File old=new File(root,"projects/default");
        check(old.mkdir());
        Files.writeString(new File(old,"AGENTS.md").toPath(),"legado");
        check(db.snapshot("default").instructions.equals("legado"));
        Path link=new File(chat[2],"project-files").toPath();
        Files.createSymbolicLink(link,chat[0].toPath());
        db.add(b.id,"restrito",text("B"));
        reject(()->db.sync(b.id,chat[2]));
        check(!new File(chat[0],"restrito").exists());
        Files.writeString(new File(root,"ids").toPath(),a.id+"\n"+b.id);
        System.out.println("Java OK · 2 projetos, 3 chats, legado, skills, regras, conflitos, cópias, escopo e links");
    }
}
