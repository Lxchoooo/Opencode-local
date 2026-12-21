package ai.opencode.app.local

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CommandCaptureTests {
    @Test fun pressureDropsImmediatelyAndRecoversOneStepAtATime() {
        val policy = PressurePolicy()
        fun sample(now: Long, low: Boolean = false, pss: Long? = null) =
            policy.observe(now, 8192, false, false, low, 900, false, false, pss)
        assertEquals(ResourceLevel.Wide, sample(0))
        assertEquals(ResourceLevel.Critical, sample(1, true))
        assertEquals(ResourceLevel.Critical, sample(1000))
        assertEquals(ResourceLevel.Economy, sample(31000))
        assertEquals(ResourceLevel.Economy, sample(33000))
        assertEquals(ResourceLevel.Balanced, sample(64000))
        assertEquals(ResourceLevel.Balanced, sample(65000, pss = 400000))
        assertEquals(ResourceLevel.Economy, sample(75000, pss = 400000))
    }

    @Test fun preservesFailureAtEndOfLongLog() {
        val result = CommandCapture.read(("BEGIN" + "x".repeat(250000) + "LAST_ERROR").byteInputStream()) { error("disk") }
        assertTrue(result.startsWith("BEGIN"))
        assertTrue(result.contains("LAST_ERROR"))
        assertTrue(result.contains("parcial"))
    }

    @Test fun processesHundredMiBWithoutKeepingItInMemory() {
        var remaining = 100 * 1024 * 1024
        val input = object : java.io.InputStream() {
            override fun read(): Int = error("Use block reads")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining == 0) return -1
                val n = minOf(len, remaining)
                java.util.Arrays.fill(b, off, off+n, 65.toByte())
                remaining -= n
                return n
            }
        }
        val result = CommandCapture.read(input) { error("disk") }
        assertEquals(0, remaining)
        assertTrue(result.length < 66000)
        assertTrue(result.contains("104857600"))
        val dir = Files.createTempDirectory("capture-stress").toFile()
        try {
            remaining = 100 * 1024 * 1024
            val saved = CommandCapture.read(input) { dir }
            assertEquals(0, remaining)
            assertTrue(saved.length < 66000)
            assertEquals(104857600L, dir.listFiles()!!.single().length())
        } finally { dir.deleteRecursively() }
    }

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
