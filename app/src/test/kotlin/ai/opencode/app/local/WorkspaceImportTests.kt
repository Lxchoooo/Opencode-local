package ai.opencode.app.local

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceImportTests {
    @get:Rule val temp = TemporaryFolder()

    private fun source(
        directories: Map<String, List<WorkspaceImport.Entry>>,
        input: (String) -> InputStream = { "texto:$it".byteInputStream() },
    ) = object : WorkspaceImport.Source {
        override fun forEachChild(parent: String, visit: (WorkspaceImport.Entry) -> Unit) =
            directories.getValue(parent).forEach(visit)
        override fun open(id: String): InputStream = input(id)
    }

    @Test fun resultRemainsInvisibleUntilEveryFileIsCopied() {
        val storage = temp.newFolder()
        val existing = File(storage, "projects/older").apply { mkdirs() }
        File(existing, "unchanged").writeText("original")
        val bytes = byteArrayOf(0, -1, 127)
        var opened = 0
        val tree = source(
            mapOf(
                "root" to listOf(file("README.md"), directory("src"), directory("empty")),
                "src" to listOf(file("código.bin")),
                "empty" to emptyList(),
            ),
        ) {
            opened++
            assertArrayEquals(arrayOf("older"), File(storage, "projects").list())
            ByteArrayInputStream(bytes)
        }

        val result = WorkspaceImport(storage).copy(tree, "root")
        assertEquals(2, opened)
        assertEquals(2, result.files)
        assertEquals(2, result.folders)
        assertEquals(6L, result.bytes)
        assertEquals(File(storage, "projects"), result.directory.parentFile)
        assertTrue(result.directory.name.startsWith("import-"))
        assertArrayEquals(bytes, File(result.directory, "src/código.bin").readBytes())
        assertTrue(File(result.directory, "empty").isDirectory)
        assertEquals("original", File(existing, "unchanged").readText())
        assertNoStaging(storage)
    }

    @Test fun failedProviderStreamNeverPublishesPartiallyCopiedWorkspace() {
        val storage = temp.newFolder()
        var streamClosed = false
        val tree = source(mapOf("root" to listOf(file("ok"), file("offline")))) { id ->
            if (id == "ok") "present".byteInputStream()
            else object : InputStream() {
                override fun read(): Int = throw IOException("provider disconnected")
                override fun close() { streamClosed = true }
            }
        }
        assertThrows(IOException::class.java) { WorkspaceImport(storage).copy(tree, "root") }
        assertTrue(streamClosed)
        assertEmpty(storage)
    }

    @Test fun cancellationDuringStreamingRollsBackAndClosesProviderStream() {
        val storage = temp.newFolder()
        var readStarted = false
        var closed = false
        val tree = source(mapOf("root" to listOf(file("test")))) {
            object : ByteArrayInputStream(byteArrayOf(2, 4, 6)) {
                override fun read(b: ByteArray, offset: Int, size: Int): Int {
                    readStarted = true
                    return super.read(b, offset, size)
                }

                override fun close() { closed = true }
            }
        }
        assertThrows(CancellationException::class.java) {
            WorkspaceImport(storage).copy(tree, "root") { if (readStarted) throw CancellationException() }
        }
        assertTrue(closed)
        assertEmpty(storage)
    }

    @Test fun rejectsPathSeparatorsTraversalAndDuplicateNames() {
        val storage = temp.newFolder()
        val badNames = listOf(".", "..", "../escaped", "/absolute", "other\\file", "nul\u0000name", " ")
        for (name in badNames) {
            assertThrows(name, WorkspaceImport.InvalidTree::class.java) {
                WorkspaceImport(storage).copy(source(mapOf("root" to listOf(file(name)))), "root")
            }
        }
        val duplicate = source(mapOf("root" to listOf(file("same"), file("same", "different"))))
        assertThrows(WorkspaceImport.InvalidTree::class.java) {
            WorkspaceImport(storage).copy(duplicate, "root")
        }
        assertEmpty(storage)
    }

    @Test fun repeatedDirectoryDocumentIdsAndDepthAreBounded() {
        val storage = temp.newFolder()
        val cycle = source(mapOf("root" to listOf(directory("child", "root"))))
        assertThrows(WorkspaceImport.InvalidTree::class.java) {
            WorkspaceImport(storage).copy(cycle, "root")
        }
        val nested = source(mapOf("root" to listOf(directory("child")), "child" to emptyList()))
        assertThrows(WorkspaceImport.LimitExceeded::class.java) {
            WorkspaceImport(storage, WorkspaceImport.Limits(depth = 1)).copy(nested, "root")
        }
        assertEmpty(storage)
    }

    @Test fun countsActualBytesAndUsesOneEntryBudgetAcrossDirectories() {
        val storage = temp.newFolder()
        val tree = source(
            mapOf("root" to listOf(directory("dir")), "dir" to listOf(file("a"), file("b"))),
        ) { byteArrayOf(1, 2).inputStream() }
        assertThrows(WorkspaceImport.LimitExceeded::class.java) {
            WorkspaceImport(storage, WorkspaceImport.Limits(entries = 2)).copy(tree, "root")
        }
        assertThrows(WorkspaceImport.LimitExceeded::class.java) {
            WorkspaceImport(storage, WorkspaceImport.Limits(bytes = 3)).copy(tree, "root")
        }
        assertEmpty(storage)
        val exact = WorkspaceImport(storage, WorkspaceImport.Limits(entries = 3, bytes = 4)).copy(tree, "root")
        assertEquals(4L, exact.bytes)
        assertEquals(2, exact.files)
        assertNoStaging(storage)
    }

    @Test fun importStorageDoesNotFollowSymlinkToDifferentProjectRoot() {
        val root = temp.newFolder()
        val outside = temp.newFolder()
        File(outside, "existing").writeText("untouched")
        Files.createSymbolicLink(File(root, "projects").toPath(), outside.toPath())
        val tree = source(mapOf("root" to listOf(file("code"))))
        assertThrows(IOException::class.java) { WorkspaceImport(root).copy(tree, "root") }
        assertEquals(setOf("existing"), outside.list().orEmpty().toSet())
    }

    @Test fun importingSameFolderTwiceCreatesIndependentPrivateCopies() {
        val storage = temp.newFolder()
        val tree = source(mapOf("root" to listOf(file("README"))))
        val importer = WorkspaceImport(storage)
        val first = importer.copy(tree, "root")
        val second = importer.copy(tree, "root")
        assertNotEquals(first.directory, second.directory)
        File(first.directory, "README").writeText("first changed")
        assertEquals("texto:README", File(second.directory, "README").readText())
        assertNoStaging(storage)
    }

    @Test fun cleansAbandonedStagesWithoutTouchingOtherFilesOrFollowingLinks() {
        val storage = temp.newFolder()
        val staging = File(storage, "project-import-staging").apply { mkdirs() }
        val orphan = File(staging, "copy-12345").apply { mkdir() }
        File(orphan, "unfinished").writeText("partial")
        val outside = temp.newFolder()
        val preserved = File(outside, "original").apply { writeText("keep") }
        Files.createSymbolicLink(File(orphan, "foreign").toPath(), outside.toPath())
        val stageLink = File(staging, "copy-12346")
        Files.createSymbolicLink(stageLink.toPath(), outside.toPath())
        val notStage = File(staging, "copy-not-an-import").apply { mkdir() }
        val stageNameButFile = File(staging, "copy-12347").apply { writeText("keep file") }

        val result = WorkspaceImport(storage).copy(source(mapOf("root" to emptyList())), "root")

        assertTrue(result.directory.isDirectory)
        assertFalse(orphan.exists())
        assertTrue(Files.isSymbolicLink(stageLink.toPath()))
        assertTrue(notStage.isDirectory)
        assertEquals("keep file", stageNameButFile.readText())
        assertEquals("keep", preserved.readText())
    }

    @Test fun overlappingImportsDoNotCleanTheActiveStage() {
        val storage = temp.newFolder()
        val firstReading = CountDownLatch(1)
        val finishFirst = CountDownLatch(1)
        val secondWaiting = CountDownLatch(2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val firstSource = source(mapOf("root" to listOf(file("first")))) {
                firstReading.countDown()
                assertTrue(finishFirst.await(5, SECONDS))
                "first".byteInputStream()
            }
            val first = pool.submit<WorkspaceImport.Result> { WorkspaceImport(storage).copy(firstSource, "root") }
            assertTrue(firstReading.await(5, SECONDS))
            val firstStage = File(storage, "project-import-staging").listFiles().orEmpty().single()
            val secondSource = source(mapOf("root" to listOf(file("second")))) {
                assertFalse(firstStage.exists())
                "second".byteInputStream()
            }
            val second = pool.submit<WorkspaceImport.Result> {
                WorkspaceImport(storage).copy(secondSource, "root", secondWaiting::countDown)
            }
            // Two cancellation checkpoints here imply at least one failed lock acquisition.
            assertTrue(secondWaiting.await(5, SECONDS))
            assertTrue(firstStage.isDirectory)
            assertFalse(second.isDone)
            finishFirst.countDown()
            assertEquals("first", File(first.get(5, SECONDS).directory, "first").readText())
            assertEquals("second", File(second.get(5, SECONDS).directory, "second").readText())
            assertNoStaging(storage)
        } finally {
            finishFirst.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun aSymlinkCannotStandInForTheImportLock() {
        val storage = temp.newFolder()
        val original = temp.newFile().apply { writeText("untouched") }
        Files.createSymbolicLink(File(storage, "project-import.lock").toPath(), original.toPath())
        assertThrows(IOException::class.java) {
            WorkspaceImport(storage).copy(source(mapOf("root" to emptyList())), "root")
        }
        assertEquals("untouched", original.readText())
        assertNoProjects(storage)
    }

    private fun assertNoProjects(storage: File) {
        assertTrue(File(storage, "projects").list().orEmpty().isEmpty())
    }

    private fun file(name: String, id: String = name) = WorkspaceImport.Entry(id, name, false)
    private fun directory(name: String, id: String = name) = WorkspaceImport.Entry(id, name, true)

    private fun assertEmpty(storage: File) {
        assertTrue(File(storage, "projects").list().orEmpty().isEmpty())
        assertNoStaging(storage)
    }

    private fun assertNoStaging(storage: File) {
        assertTrue(File(storage, "project-import-staging").list().orEmpty().isEmpty())
    }
}
