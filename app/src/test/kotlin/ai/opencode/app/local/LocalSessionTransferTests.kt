package ai.opencode.app.local

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalSessionTransferTests {
    @Test fun copiesBytesUnchanged() {
        val bytes = """{"info":{"id":"ses_test"},"messages":[]}""".encodeToByteArray()
        val output = ByteArrayOutputStream()
        LocalSessionTransfer.write(bytes.inputStream(), output)
        assertArrayEquals(bytes, output.toByteArray())
    }

    @Test fun exactLimitIsAcceptedButExtraBytesAreNeverCopied() {
        val max = LocalSessionTransfer.MaxBytes
        val input = ByteArray(max + 1)
        var written = 0
        val sink = object : OutputStream() {
            override fun write(value: Int) { written++ }
            override fun write(bytes: ByteArray, offset: Int, count: Int) { written += count }
        }
        LocalSessionTransfer.write(input.inputStream(0, max), sink)
        assertEquals(max, written)
        written = 0
        assertThrows(LocalSessionTransfer.TooLarge::class.java) {
            LocalSessionTransfer.write(input.inputStream(), sink)
        }
        assertEquals(max, written)
    }
}
