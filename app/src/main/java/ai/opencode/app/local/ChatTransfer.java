package ai.opencode.app.local;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;

/** Always resolve relative to the session fetched from the engine, never a model-selected root. */
public final class ChatTransfer {
    private ChatTransfer() {}
    public static File directory(File root, String requested) throws IOException {
        if (!root.isAbsolute() || !root.isDirectory() || !root.equals(root.getCanonicalFile()))
            throw new IOException("Pasta da conversa indisponível.");
        if (!requested.equals(".") && !requested.isEmpty() && !root.equals(new File(requested)))
            throw new IOException("A pasta solicitada pertence a outra conversa.");
        return root;
    }
    public static File source(File root, String name) throws IOException {
        directory(root, ".");
        File file = new File(name);
        if (!file.isAbsolute()) file = new File(root, name);
        Path candidate = file.toPath();
        if (!candidate.startsWith(root.toPath()) || !candidate.equals(candidate.normalize()) ||
            !file.equals(file.getCanonicalFile()) || !Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Escolha um arquivo desta conversa, sem atalhos.");
        return file;
    }
}
