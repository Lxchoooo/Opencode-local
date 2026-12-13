package ai.opencode.app.local

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class LocalFilesTests {
    private fun fixture(test: (LocalFiles) -> Unit) {
        val directory = Files.createTempDirectory("local-files-test").toFile()
        try { test(LocalFiles(directory)) } finally { directory.deleteRecursively() }
    }
    @Test fun savesUtf8AndRetainsPreviousVersion() = fixture { files ->
        val path = "projects/demo/AGENTS.md"
        files.save(files.read(path), "Olá 🦊")
        val opened = files.read(path)
        files.save(opened, "Segunda versão")
        assertEquals("Segunda versão", files.read(path).text)
        assertEquals("Olá 🦊", files.resolve("editor-backups").listFiles()!!.single().readText())
    }
    @Test fun refusesConcurrentOverwrite() = fixture { files ->
        val path = "projects/demo/file.txt"
        val opened = files.read(path)
        files.save(opened, "versão nova")
        assertThrows(IllegalArgumentException::class.java) { files.save(opened, "perdida") }
        assertEquals("versão nova", files.read(path).text)
    }
    @Test fun refusesTraversalAndSymlinksOutsideRoot() = fixture { files ->
        assertThrows(IllegalArgumentException::class.java) { files.resolve("../outside") }
        assertThrows(IllegalArgumentException::class.java) { files.resolve("/etc/passwd") }
        val outside = Files.createTempDirectory("local-files-outside").toFile()
        val link = files.resolve("escape").toPath()
        try {
            outside.resolve("private.txt").writeText("fixture-only")
            Files.createSymbolicLink(link, outside.toPath())
            assertThrows(IllegalArgumentException::class.java) { files.read("escape/private.txt") }
            assertFalse(files.list("").any { it.name == "escape" })
            assertEquals("fixture-only", outside.resolve("private.txt").readText())
        } finally { Files.deleteIfExists(link); outside.deleteRecursively() }
    }
    @Test fun internalDatabasesAndRuntimeStayReadOnly() = fixture { files ->
        for (path in listOf("home/.local/share/opencode/opencode.db", "projects/demo/data.db", "projects/demo/data.db-wal", "runtime-access.md", "bin/git")) {
            assertFalse(path, files.editable(path))
            assertThrows(IllegalArgumentException::class.java) { files.read(path) }
        }
    }
    @Test fun rejectsBinaryInvalidUtf8AndOversizedText() = fixture { files ->
        val file = files.resolve("projects/demo/file.txt").apply { parentFile!!.mkdirs() }
        for (bytes in listOf(byteArrayOf(0, 1), byteArrayOf(0xc3.toByte()), ByteArray(LocalFiles.MAX_TEXT_BYTES + 1) { 65 })) {
            file.writeBytes(bytes)
            assertThrows(Exception::class.java) { files.read("projects/demo/file.txt") }
        }
    }
    @Test fun foldersAreCreatedOnlyWithinProjectsWithoutOverwriting() = fixture { files ->
        files.resolve("projects").mkdirs()
        assertEquals("projects/demo", files.createFolder("projects", "demo"))
        assertThrows(IllegalArgumentException::class.java) { files.createFolder("projects", "demo") }
        assertThrows(IllegalArgumentException::class.java) { files.createFolder("projects", "../outside") }
        assertThrows(IllegalArgumentException::class.java) { files.createFolder("home", "outside") }
    }
}
