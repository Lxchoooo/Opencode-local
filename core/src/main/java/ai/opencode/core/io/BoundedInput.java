package ai.opencode.core.io;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;

/** InputStream.readNBytes(int) equivalent on older Android devices. */
public final class BoundedInput {
    private BoundedInput() {}

    public static byte[] read(InputStream input, int limit) throws IOException {
        if (limit < 0) throw new IllegalArgumentException("negative limit");
        byte[] buffer = new byte[Math.min(8192, limit)];
        ByteArrayOutputStream result = new ByteArrayOutputStream(buffer.length);
        while (result.size() < limit) {
            int n = input.read(buffer, 0, Math.min(buffer.length, limit - result.size()));
            if (n < 0) break;
            if (n == 0) {
                int b = input.read();
                if (b < 0) break;
                result.write(b);
            } else {
                result.write(buffer, 0, n);
            }
        }
        return result.toByteArray();
    }
}
