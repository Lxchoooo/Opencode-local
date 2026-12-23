import ai.opencode.core.io.BoundedInput;
import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.Random;

public final class BoundedInputTest {
    public static void main(String[] args) throws Exception {
        for (int size : new int[] {0, 1, 128, 4095, 8192, 16385, 1048577}) {
            byte[] data = new byte[size];
            new Random(7).nextBytes(data);
            for (int limit : new int[] {0, 1, 100, 8192, 16384, 1048576, 1048578}) {
                var input = new ByteArrayInputStream(data);
                var expected = new ByteArrayInputStream(data);
                if (!Arrays.equals(BoundedInput.read(input, limit), expected.readNBytes(limit))
                        || input.available() != expected.available()) {
                    throw new AssertionError("size=" + size + ", limit=" + limit);
                }
            }
        }
        System.out.println("BoundedInput OK: 49 cases");
    }
}
