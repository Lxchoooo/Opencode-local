package ai.opencode.app.local

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CommandCaptureTests {
    @Test fun spillsCompleteBytesOnlyAfterPreview() {
        val dir = Files.createTempDirectory("capture-test").toFile()
        try {
            assertEquals("ok",CommandCapture.read("ok".byteInputStream()) { dir })
            assertEquals(0,dir.listFiles()!!.size)
            val bytes = ByteArray(1024*1024+17) { (it%128).toByte() }
            val result = CommandCapture.read(bytes.inputStream()) { dir }
            assertTrue(result.length < 66000)
            assertArrayEquals(bytes,dir.listFiles()!!.single().readBytes())
            assertTrue(CommandCapture.read(bytes.inputStream()) { error("disk") }.contains("parcial"))
        } finally { dir.deleteRecursively() }
    }
}
