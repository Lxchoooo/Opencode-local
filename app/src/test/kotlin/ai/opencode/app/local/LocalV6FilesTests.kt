package ai.opencode.app.local

import android.app.Application
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalV6FilesTests {
    private fun fixture(block: (File, LocalFiles) -> Unit) {
        val root = Files.createTempDirectory("v6-files").toFile()
        try { block(root, LocalFiles(root)) } finally { root.deleteRecursively() }
    }
    @Test fun restoresActualPreviousTextAndKeepsCurrentAsNextBackup() = fixture { _, files ->
        val path = "home/.config/opencode/AGENTS.md"
        files.save(files.read(path), "# Regras\nTexto real ç")
        files.save(files.read(path), "# Novas regras")
        assertEquals("# Regras\nTexto real ç", files.restore(path).text)
        assertEquals("# Novas regras", files.restore(path).text)
        assertThrows(IllegalArgumentException::class.java) { files.restore("projects/missing.md") }
    }
    @Test fun agentsRoundTripInstructionsModelPermissionsAndOrder() = fixture { _, files ->
        val store = LocalAgentFiles(files)
        val agent = store.save(LocalAgentFiles.Agent("", "Revisor Java", "Inspeciona Java", "opencode/test-model", "[{\"action\":\"bash\",\"resource\":\"*\",\"effect\":\"ask\"}]", "# Java\nPreserve o código original 🦊"))
        assertEquals(agent, store.read(agent.file))
        assertEquals("", store.listMetadata().single().instructions)
        val duplicate = store.duplicate(agent)
        assertNotEquals(agent.file, duplicate.file)
        store.move(duplicate, -1)
        assertEquals(duplicate.name, store.list().first().name)
        val edited = store.save(agent.copy(instructions = "Instruções editadas"))
        assertEquals("Instruções editadas", org.json.JSONObject(store.writeRuntimeConfiguration().readText()).getJSONObject("agents").getJSONObject(edited.name).getString("system"))
        assertEquals("ask", org.json.JSONObject(store.writeRuntimeConfiguration().readText()).getJSONObject("agents").getJSONObject(edited.name).getJSONArray("permissions").getJSONObject(0).getString("effect"))
        store.delete(duplicate)
        assertEquals(listOf(edited), store.list())
        assertTrue(files.resolve("agent-trash").listFiles()!!.isNotEmpty())
        assertThrows(IllegalArgumentException::class.java) { store.save(agent.copy(file = "", name = "Build")) }
        assertThrows(IllegalArgumentException::class.java) { store.save(agent.copy(file = "")) }
    }
    private fun zip(root: File, name: String, entries: List<Pair<String, String>>): File = File(root, name).apply {
        ZipOutputStream(outputStream()).use { stream -> entries.forEach { (path, text) -> stream.putNextEntry(ZipEntry(path)); stream.write(text.toByteArray()); stream.closeEntry() } }
    }
    @Test fun extractsJavaIntoFreshProjectAndReportsRealProgress() = fixture { root, _ ->
        val archive = zip(root, "code.zip", listOf("sources/Main.java" to "class Main {}", "README.md" to "fixture"))
        var seen = 0L
        val destination = File(root, "project/decompiled")
        val result = SecureZipExtraction.extract(archive, destination) { bytes, _ -> seen = bytes }
        assertEquals("class Main {}", File(destination, "sources/Main.java").readText())
        assertEquals(2, result.second); assertEquals(result.first, seen)
        assertThrows(IllegalArgumentException::class.java) { SecureZipExtraction.extract(archive, destination) { _, _ -> } }
    }
    @Test fun rejectsTraversalAndDeletesAllPartialOutput() = fixture { root, _ ->
        for ((i, bad) in listOf("../escape.java", "/absolute.java", "C:/bad.java", "path\\bad.java").withIndex()) {
            val archive = zip(root, "bad$i.zip", listOf("valid.java" to "first", bad to "bad"))
            val destination = File(root, "extract$i")
            assertThrows(IllegalArgumentException::class.java) { SecureZipExtraction.extract(archive, destination) { _, _ -> } }
            assertFalse(destination.exists()); assertFalse(File(root, "escape.java").exists())
        }
    }
    @Test fun browserUrlPolicyRejectsLocalFileAndInsecureRemoteUrls() {
        for (value in listOf("file:///etc/passwd", "content://private", "javascript:alert(1)", "http://example.com", "https://user:password@example.com")) assertThrows(IllegalArgumentException::class.java) { LocalBrowserRuntime.checkedUrl(value) }
        assertEquals("https://example.com/docs", LocalBrowserRuntime.checkedUrl("https://example.com/docs"))
        assertEquals("http://127.0.0.1:8080/", LocalBrowserRuntime.checkedUrl("http://127.0.0.1:8080/"))
    }
}
