import ai.opencode.app.local.EditorDrafts;
import java.io.*;
import java.nio.file.Files;
import java.util.*;

public class EditorDraftsTest {
    static void check(boolean condition) {
        if(!condition) throw new AssertionError();
    }
    interface Action { void execute() throws Exception; }
    static void deny(Action action) throws Exception {
        try { action.execute(); throw new AssertionError("Expected a rejection"); }
        catch (IOException expected) {}
    }
    public static void main(String[] argv) throws Exception {
        File tmp=Files.createTempDirectory(new File(argv[0]).toPath(),"drafts").toFile().getCanonicalFile();
        File parent=new File(tmp,"private"),root=new File(tmp,"chat"),other=new File(tmp,"other");
        check(root.mkdir() && parent.mkdir() && other.mkdir());
        File file=new File(root,"example.txt");
        Files.writeString(file.toPath(),"base");
        EditorDrafts editor=new EditorDrafts(parent,root,"project");
        check(editor.load().isEmpty());
        EditorDrafts.Item item=new EditorDrafts.Item(file,"base","correção 🏡");
        editor.save(List.of(item));
        check(new EditorDrafts(parent,other,"project").load().isEmpty());
        check(new EditorDrafts(parent,root,"different").load().isEmpty());
        check(Files.readString(file.toPath()).equals("base"));
        Files.writeString(file.toPath(),"agent version");
        EditorDrafts reopened=new EditorDrafts(parent,root,"project");
        EditorDrafts.Item draft=reopened.load().get(0);
        check(draft.draft.equals(item.draft) && draft.base.equals("base") && !draft.base.equals(Files.readString(file.toPath())));
        deny(()->reopened.save(List.of(new EditorDrafts.Item(new File(other,"attack"),"","x"))));
        deny(()->reopened.save(List.of(new EditorDrafts.Item(file,"","x".repeat(262145)))));
        deny(()->reopened.save(List.of(item,item)));
        File link=new File(root,"link");
        Files.createSymbolicLink(link.toPath(),other.toPath());
        deny(()->reopened.save(List.of(new EditorDrafts.Item(new File(link,"example"),"","x"))));
        check(reopened.load().get(0).draft.equals(item.draft));
        reopened.save(List.of(new EditorDrafts.Item(file,"agent version","second")));
        deny(()->editor.save(List.of(item)));
        reopened.save(List.of());
        check(reopened.load().isEmpty());
        check(Files.readString(file.toPath()).equals("agent version"));
        reopened.save(List.of(item));
        File snapshot=new File(parent,"editor-drafts-v1").listFiles()[0];
        byte[] bytes=Files.readAllBytes(snapshot.toPath());
        bytes[bytes.length-1]^=1;
        Files.write(snapshot.toPath(),bytes);
        deny(reopened::load);
        System.out.println("Rascunhos OK · reabertura, isolamento, conflito, descarte, limites, links, concorrência e corrupção.");
    }
}
