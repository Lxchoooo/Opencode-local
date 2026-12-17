package ai.opencode.app.local

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun obtainsPickerResultAfterRecreationUsingOnlyTheTicket() = withStagingDirectory { cache ->
        val bytes = """{"info":{"id":"ses_fixture"},"messages":[]}""".encodeToByteArray()
        val savedTicket = LocalSessionExportStaging(cache).stage(bytes.inputStream())
        assertTrue(LocalSessionExportStaging.isTicket(savedTicket))
        assertFalse(savedTicket.contains('/'))
        val recreated = LocalSessionExportStaging(cache)
        val output = ByteArrayOutputStream()
        recreated.deliver(savedTicket) { output }
        assertArrayEquals(bytes, output.toByteArray())
        assertThrows(LocalSessionExportStaging.Unavailable::class.java) {
            recreated.deliver(savedTicket) { error("One ticket must not reach a second destination") }
        }
        assertTrue(stagingFiles(cache).isEmpty())
    }

    @Test fun cancellationAfterRecreationDiscardsOnlyThePendingExport() = withStagingDirectory { cache ->
        val original = File(cache, "session-not-an-export.json").apply { writeText("keep") }
        val ticket = LocalSessionExportStaging(cache).stage("{}".byteInputStream())
        val recreated = LocalSessionExportStaging(cache)
        recreated.discard("../" + original.name)
        recreated.discard(ticket)
        assertEquals("keep", original.readText())
        assertTrue(stagingFiles(cache).isEmpty())
    }

    @Test fun lostExpiredOrUnsafeTicketCannotOpenDestination() = withStagingDirectory { cache ->
        var time = System.currentTimeMillis()
        val staging = LocalSessionExportStaging(cache) { time }
        val expired = staging.stage("{}".byteInputStream())
        time += 25L * 60 * 60 * 1000
        val malicious = "a".repeat(32)
        val sentinel = File(cache, "unrelated").apply { writeText("original") }
        val link = File(cache, "session-json-exports/$malicious.json")
        Files.createSymbolicLink(link.toPath(), sentinel.toPath())
        for (ticket in listOf(expired, malicious, "b".repeat(32), "../" + sentinel.name, sentinel.absolutePath)) {
            assertThrows(LocalSessionExportStaging.Unavailable::class.java) {
                staging.deliver(ticket) { error("The invalid ticket must be rejected before destination creation") }
            }
        }
        staging.prune()
        assertEquals(listOf(link.name), stagingFiles(cache))
        assertEquals("original", sentinel.readText())
    }

    @Test fun boundedPendingFilesArePrunedBeforeStagingAnotherCopy() = withStagingDirectory { cache ->
        var time = System.currentTimeMillis()
        val staging = LocalSessionExportStaging(cache) { time }
        repeat(4) { staging.stage("{}".byteInputStream()) }
        assertThrows(LocalSessionExportStaging.Full::class.java) { staging.stage("{}".byteInputStream()) }
        assertEquals(4, stagingFiles(cache).size)
        time += 25L * 60 * 60 * 1000
        staging.stage("{}".byteInputStream())
        assertEquals(1, stagingFiles(cache).size)
    }

    @Test fun failedReadAndCopyLeaveNoPendingDraftOrReplay() = withStagingDirectory { cache ->
        val staging = LocalSessionExportStaging(cache)
        assertThrows(LocalSessionTransfer.TooLarge::class.java) {
            staging.stage(ByteArray(LocalSessionTransfer.MaxBytes + 1).inputStream())
        }
        assertTrue(stagingFiles(cache).isEmpty())
        val ticket = staging.stage("{}".byteInputStream())
        assertThrows(IOException::class.java) {
            staging.deliver(ticket) {
                object : OutputStream() {
                    override fun write(value: Int) { throw IOException("destination full") }
                }
            }
        }
        assertTrue(stagingFiles(cache).isEmpty())
        assertThrows(LocalSessionExportStaging.Unavailable::class.java) {
            staging.deliver(ticket) { error("The app must not retry a possibly partial copy") }
        }
    }

    private fun withStagingDirectory(block: (File) -> Unit) {
        val directory = Files.createTempDirectory("session-export-test")
        try {
            block(directory.toFile())
        } finally {
            Files.walk(directory).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun stagingFiles(cache: File): List<String> = File(cache, "session-json-exports").list().orEmpty().sorted()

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
