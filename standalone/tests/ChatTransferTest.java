import ai.opencode.app.local.ChatTransfer;
import java.nio.file.*;
import java.io.*;
public class ChatTransferTest {
    interface Attempt { void run() throws Exception; }
    static void denied(Attempt operation) throws Exception {
        try { operation.run(); } catch(IOException expected) {return;}
        throw new AssertionError("Unexpected access");
    }
    public static void main(String[] args) throws Exception {
        Path project=Files.createTempDirectory(Paths.get(args[0]), "transfer").toRealPath();
        File first=Files.createDirectory(project.resolve("first")).toFile();
        File second=Files.createDirectory(project.resolve("second")).toFile();
        File own=Files.createFile(first.toPath().resolve("a.apk")).toFile();
        File other=Files.createFile(second.toPath().resolve("b.apk")).toFile();
        Files.createSymbolicLink(first.toPath().resolve("alias"), second.toPath());
        if (!own.equals(ChatTransfer.source(first,"a.apk")) || !own.equals(ChatTransfer.source(first,own.getPath()))) throw new AssertionError();
        denied(()->ChatTransfer.source(first,other.getPath()));
        denied(()->ChatTransfer.source(first,"../second/b.apk"));
        denied(()->ChatTransfer.source(first,"alias/b.apk"));
        denied(()->ChatTransfer.source(first,"missing"));
        denied(()->ChatTransfer.directory(first,second.getPath()));
        System.out.println("Transferências no chat, pasta de outro chat, atalhos e arquivo ausente OK");
    }
}
