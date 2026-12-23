package ai.opencode.app.local;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.TimeUnit;

public final class CodexRuntime {
    private CodexRuntime() {}
    public enum Status { OK, TIMEOUT, UNSUPPORTED, INTEGRITY }

    public static Status test(File executable, File cache) {
        Process child = null;
        Path home = null;
        try {
            home = Files.createTempDirectory(cache.getCanonicalFile().toPath(), "oc-cx-check-");
            ProcessBuilder builder = new ProcessBuilder(executable.getAbsolutePath(), "--version")
                .directory(home.toFile()).redirectErrorStream(false);
            builder.environment().clear();
            for (String key : new String[]{"HOME", "CODEX_HOME", "TMPDIR"}) builder.environment().put(key, home.toString());
            builder.environment().put("PATH", "/system/bin");
            builder.environment().put("LANG", "C.UTF-8");
            child = builder.start();
            child.getOutputStream().close();
            if (!child.waitFor(5, TimeUnit.SECONDS)) return Status.TIMEOUT;
            if (child.exitValue() != 0) return Status.UNSUPPORTED;
            String version = new String(ai.opencode.core.io.BoundedInput.read(child.getInputStream(), 128), StandardCharsets.UTF_8).trim();
            return "codex-cli 0.179.0".equals(version) ? Status.OK : Status.UNSUPPORTED;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Status.TIMEOUT;
        } catch (IOException | RuntimeException error) {
            return Status.UNSUPPORTED;
        } finally {
            if (child != null) {
                if (child.isAlive()) child.destroyForcibly();
                try { child.getInputStream().close(); child.getErrorStream().close(); } catch (IOException ignored) {}
            }
            if (home != null) removeTree(home);
        }
    }

    public static int cleanOrphans(File cache, long now) throws IOException {
        int count = 0;
        Path root = cache.getCanonicalFile().toPath();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(root, "oc-cx-*")) {
            for (Path item : entries) {
                if (count >= 16) break;
                String name = item.getFileName().toString();
                if (!name.matches("oc-cx-[a-zA-Z0-9]{6}|oc-cx-check-[0-9]{1,24}")) continue;
                try {
                    BasicFileAttributes attrs = Files.readAttributes(item, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!attrs.isDirectory() || attrs.lastModifiedTime().toMillis() > now - TimeUnit.DAYS.toMillis(1)) continue;
                    if (!name.startsWith("oc-cx-check-") && !Files.isRegularFile(item.resolve("config.toml"), LinkOption.NOFOLLOW_LINKS)) continue;
                    if (removeTree(item)) count++;
                } catch (IOException ignored) {}
            }
        }
        return count;
    }

    private static boolean removeTree(Path dir) {
        try {
            Files.walkFileTree(dir, java.util.Collections.emptySet(), 24, new SimpleFileVisitor<Path>() {
                private int budget = 2048;
                @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
                    if (--budget < 0) return FileVisitResult.TERMINATE;
                    Files.delete(path);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult postVisitDirectory(Path path, IOException failure) throws IOException {
                    if (failure != null) throw failure;
                    if (--budget < 0) return FileVisitResult.TERMINATE;
                    Files.delete(path);
                    return FileVisitResult.CONTINUE;
                }
            });
            return Files.notExists(dir, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | RuntimeException ignored) { return false; }
    }
}
