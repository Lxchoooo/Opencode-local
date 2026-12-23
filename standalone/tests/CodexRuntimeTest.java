import ai.opencode.app.local.CodexRuntime;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
public class CodexRuntimeTest {
    public static void main(String[] args) throws Exception {
        Path cache = Files.createTempDirectory(Paths.get(args[0]), "test-local-");
        Path target = Files.createDirectory(cache.resolve("external"));
        Path keep = Files.writeString(target.resolve("keep"), "test");
        Files.createSymbolicLink(cache.resolve("oc-cx-linked"), target);
        Path stale = Files.createDirectory(cache.resolve("oc-cx-test12"));
        Files.writeString(stale.resolve("config.toml"), "");
        Files.createSymbolicLink(stale.resolve("other"), target);
        Files.setLastModifiedTime(stale, FileTime.fromMillis(1));
        Path young = Files.createDirectory(cache.resolve("oc-cx-young7"));
        Files.writeString(young.resolve("config.toml"), "");
        Path unrelated = Files.createDirectory(cache.resolve("oc-cx-test34"));
        Files.setLastModifiedTime(unrelated, FileTime.fromMillis(1));
        if (CodexRuntime.cleanOrphans(cache.toFile(), System.currentTimeMillis()) != 1 || Files.exists(stale) || !Files.exists(young)
            || !Files.exists(keep) || !Files.exists(unrelated) || !Files.isSymbolicLink(cache.resolve("oc-cx-linked"))) throw new AssertionError();
        if (CodexRuntime.test(keep.toFile(), cache.toFile()) != CodexRuntime.Status.UNSUPPORTED) throw new AssertionError();
        if (args.length > 1 && CodexRuntime.test(new java.io.File(args[1]),cache.toFile()) != CodexRuntime.Status.OK) throw new AssertionError();
        System.out.println("Codex diagnostic and orphan cleanup OK");
    }
}
