package ai.opencode.app.local;

import io.github.muntashirakon.crypto.spake2.Spake2Context;
import io.github.muntashirakon.crypto.spake2.Spake2Role;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public class Spake2PrivacyTests {
    @Test public void exchangeAgreesWithoutLoggingKeyMaterial() throws Exception {
        byte[] client = "adb pair client\0".getBytes(StandardCharsets.UTF_8);
        byte[] server = "adb pair server\0".getBytes(StandardCharsets.UTF_8);
        byte[] password = "local-fixture-only".getBytes(StandardCharsets.UTF_8);
        PrintStream previous = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        Spake2Context alice = null;
        Spake2Context bob = null;
        try {
            System.setOut(new PrintStream(captured, true, "UTF-8"));
            alice = new Spake2Context(Spake2Role.Alice, client, server);
            bob = new Spake2Context(Spake2Role.Bob, server, client);
            byte[] aliceMessage = alice.generateMessage(password);
            byte[] bobMessage = bob.generateMessage(password);
            byte[] aliceKey = alice.processMessage(bobMessage);
            byte[] bobKey = bob.processMessage(aliceMessage);
            assertNotNull(aliceKey);
            assertArrayEquals(aliceKey, bobKey);
            alice.destroy(); alice.destroy();
            assertTrue(alice.isDestroyed());
            final Spake2Context destroyed = alice;
            assertThrows(IllegalStateException.class, () -> destroyed.generateMessage(password));
            assertTrue("Cryptographic routines wrote diagnostics", captured.size() == 0);
        } finally {
            if (alice != null) alice.destroy();
            if (bob != null) bob.destroy();
            System.setOut(previous);
        }
    }
}
