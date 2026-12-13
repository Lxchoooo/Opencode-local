package io.github.muntashirakon.adb;

import org.junit.Test;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

/** Real vendored read path, without opening any device or socket. */
public class AdbStreamEofTests {
    private AdbStream stream() throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field field = unsafe.getDeclaredField("theUnsafe"); field.setAccessible(true);
        AdbStream stream = (AdbStream)unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), AdbStream.class);
        set(stream, "mReadQueue", new ConcurrentLinkedQueue<byte[]>());
        set(stream, "mReadBuffer", ByteBuffer.allocate(16).flip());
        set(stream, "mWriteReady", new AtomicBoolean(false));
        return stream;
    }
    private void set(AdbStream stream, String name, Object value) throws Exception {
        Field field = AdbStream.class.getDeclaredField(name); field.setAccessible(true); field.set(stream, value);
    }
    @Test public void remoteCloseWakesReaderWithEof() throws Exception {
        AdbStream stream = stream(); ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            CountDownLatch started = new CountDownLatch(1);
            Future<Integer> read = executor.submit(() -> { started.countDown(); return stream.openInputStream().read(); });
            assertTrue(started.await(1, TimeUnit.SECONDS)); stream.notifyClose(true);
            assertEquals(-1, (int)read.get(1, TimeUnit.SECONDS));
        } finally { executor.shutdownNow(); }
    }
    @Test public void remoteCloseDrainsQueuedAndPartiallyReadPayloads() throws Exception {
        AdbStream stream = stream(); stream.addPayload("abcdef".getBytes());
        AdbInputStream input = stream.openInputStream(); byte[] part = new byte[2];
        assertEquals(2, input.read(part)); assertEquals("ab", new String(part));
        stream.addPayload("gh".getBytes()); stream.notifyClose(true);
        assertEquals("cdefgh", new String(input.readAllBytes())); assertEquals(-1, input.read());
    }
    @Test public void lostConnectionIsAnErrorAndUnsignedByteIsPreserved() throws Exception {
        AdbStream stream = stream(); stream.addPayload(new byte[]{(byte)255});
        assertEquals(255, stream.openInputStream().read()); stream.notifyClose(false);
        assertThrows(IOException.class, () -> stream.openInputStream().read());
    }
}
