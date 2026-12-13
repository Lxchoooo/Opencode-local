package io.github.muntashirakon.adb;

import org.junit.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import static org.junit.Assert.*;

public class AdbOpenEncodingTests {
    @Test public void destinationsUseUtf8ByteLengthsAndOneNulTerminator() {
        for (String destination : new String[] {
                "shell:id -u",
                "shell:echo 'Root indisponível'",
                "shell:ls '/storage/emulated/0/Ação'",
                "shell:printf '中文 😀'"
        }) {
            byte[] encoded = destination.getBytes(StandardCharsets.UTF_8);
            byte[] packet = AdbProtocol.generateOpen(7, destination);
            ByteBuffer header = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(AdbProtocol.A_OPEN, header.getInt(0));
            assertEquals(7, header.getInt(4));
            assertEquals(encoded.length + 1, header.getInt(12));
            assertEquals(AdbProtocol.ADB_HEADER_LENGTH + encoded.length + 1, packet.length);
            assertArrayEquals(encoded, Arrays.copyOfRange(packet, AdbProtocol.ADB_HEADER_LENGTH, packet.length - 1));
            assertEquals(0, packet[packet.length - 1]);
        }
    }
}
