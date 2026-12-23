package ai.opencode.app.local;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** A versioned, private snapshot of the dirty tabs for one project and chat root. */
public final class EditorDrafts {
    private static final int CAP = 256 * 1024;
    private static final int MAX_BYTES = 6 * (2 * CAP + 4112) + 256;
    private static final int MAGIC = 0x45445231;
    private final File root, folder, store;
    private final String namespace;
    private byte[] revision;

    public static final class Item {
        public final File file;
        public final String base, draft;
        public Item(File file, String base, String draft) {
            this.file = file;
            this.base = base;
            this.draft = draft;
        }
    }

    public EditorDrafts(File privateDir, File root, String project) throws IOException {
        this.root = root;
        guard(root.isDirectory() && root.equals(root.getCanonicalFile()));
        folder = new File(privateDir.getCanonicalFile(), "editor-drafts-v1");
        guard(folder.equals(folder.getCanonicalFile()) && (folder.isDirectory() || folder.mkdir()));
        namespace = Base64.getUrlEncoder().withoutPadding().encodeToString(
            hash((project + "\u0000" + root.getPath()).getBytes(StandardCharsets.UTF_8)));
        store = new File(folder, namespace + ".draft");
    }

    private static void guard(boolean ok) throws IOException {
        if (!ok) throw new IOException("Editor snapshot unavailable");
    }
    private static byte[] hash(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    private String relative(File file) throws IOException {
        guard(file.toPath().startsWith(root.toPath()) && !root.equals(file));
        Path relative = root.toPath().relativize(file.toPath());
        guard(new File(root, relative.toString()).equals(file));
        File cursor = root;
        for (Path part : relative) {
            String name = part.toString();
            guard(!name.equals("..") && !name.equals(".") && !name.equals(".git") && !name.startsWith("oc-chat-"));
            cursor = new File(cursor, name);
            guard(!Files.isSymbolicLink(cursor.toPath()));
        }
        guard(file.equals(file.getCanonicalFile()));
        return relative.toString();
    }
    private byte[] current() throws IOException {
        guard(folder.equals(folder.getCanonicalFile()) && !Files.isSymbolicLink(store.toPath()));
        if (!Files.exists(store.toPath(), LinkOption.NOFOLLOW_LINKS)) return new byte[0];
        guard(store.isFile() && store.length() > 32 && store.length() <= MAX_BYTES);
        try (InputStream in = Files.newInputStream(store.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = ai.opencode.core.io.BoundedInput.read(in, MAX_BYTES + 1);
            guard(data.length > 32 && data.length <= MAX_BYTES);
            return data;
        }
    }
    private static String readText(DataInputStream in, int limit) throws IOException {
        int n = in.readInt();
        guard(n >= 0 && n <= limit && n <= in.available());
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(ai.opencode.core.io.BoundedInput.read(in, n))).toString();
    }
    private static void writeText(DataOutputStream out, String value, int limit) throws IOException {
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        guard(data.length <= limit && value.indexOf(0) < 0);
        out.writeInt(data.length);
        out.write(data);
    }
    public List<Item> load() throws IOException {
        synchronized (EditorDrafts.class) {
            byte[] data = current();
            List<Item> items = new ArrayList<>();
            if (data.length != 0) {
                byte[] payload = Arrays.copyOfRange(data, 32, data.length);
                guard(MessageDigest.isEqual(Arrays.copyOf(data, 32), hash(payload)));
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
                guard(in.readInt() == MAGIC && namespace.equals(in.readUTF()));
                int count = in.readInt();
                guard(count > 0 && count <= 6);
                Set<File> unique = new HashSet<>();
                for (int i = 0; i < count; i++) {
                    String path = readText(in, 4096);
                    File file = new File(root, path);
                    guard(unique.add(file) && relative(file).equals(path));
                    items.add(new Item(file, readText(in, CAP), readText(in, CAP)));
                }
                guard(in.available() == 0);
            }
            revision = hash(data);
            return items;
        }
    }
    public void save(List<Item> tabs) throws IOException {
        synchronized (EditorDrafts.class) {
            guard(revision != null && MessageDigest.isEqual(revision, hash(current())));
            if (tabs.isEmpty()) {
                Files.deleteIfExists(store.toPath());
                revision = hash(new byte[0]);
                return;
            }
            guard(tabs.size() <= 6);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeUTF(namespace);
            out.writeInt(tabs.size());
            Set<File> unique = new HashSet<>();
            for (Item item : tabs) {
                guard(unique.add(item.file));
                writeText(out, relative(item.file), 4096);
                writeText(out, item.base, CAP);
                writeText(out, item.draft, CAP);
            }
            byte[] payload = bytes.toByteArray();
            byte[] digest = hash(payload);
            File tmp = File.createTempFile(namespace, ".part", folder);
            try {
                try (FileOutputStream stream = new FileOutputStream(tmp)) {
                    stream.write(digest);
                    stream.write(payload);
                    stream.getFD().sync();
                }
                Files.move(tmp.toPath(), store.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                revision = hash(ByteBuffer.allocate(digest.length + payload.length).put(digest).put(payload).array());
            } finally { Files.deleteIfExists(tmp.toPath()); }
        }
    }
}
