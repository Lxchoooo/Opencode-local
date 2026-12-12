package ai.opencode.app.local

import android.app.Application
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.ByteArrayOutputStream
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ProjectArchiveTests {
    private val device = LocalDeviceSettings(RuntimeEnvironment.getApplication()).apply { project = "demo" }
    private val archive = ProjectArchive(device,"demo")
    private val file = device.files.resolve("projects/demo/Main.kt").apply { writeText("import java.util.*\n// Olá") }

    @Test fun exportStreamsOnlyUnchangedFiles() {
        val entry = archive.update("Main.kt",true).single()
        assertEquals(entry,archive.list().single())
        val sink = ByteArrayOutputStream()
        archive.export(entry,sink) { assertEquals(entry.size,it) }
        assertArrayEquals(file.readBytes(),sink.toByteArray())
        file.appendText("!")
        assertThrows(IllegalArgumentException::class.java) { archive.export(entry,sink) {} }
        assertTrue(archive.update("Main.kt",false).isEmpty())
        assertTrue(file.exists())
    }
    @Test fun restoreValidatesBothVersions() {
        val old = file.readText()
        archive.take("Main.kt")
        val snap = archive.snapshots().single()
        val stale = archive.preview(snap).first
        file.writeText("new")
        assertThrows(IllegalArgumentException::class.java) { archive.restore(snap,stale.digest) }
        archive.restore(snap,archive.preview(snap).first.digest)
        assertEquals(old,file.readText())
        device.files.resolve("private-archive/demo/${snap.id}.txt").writeText("tampered")
        assertThrows(IllegalArgumentException::class.java) { archive.preview(snap) }
        archive.remove(snap)
        assertTrue(archive.snapshots().isEmpty())
    }
    @Test fun rejectsTraversalAndCrossProjectAccess() {
        Files.createSymbolicLink(File(file.parentFile,"link").toPath(),file.toPath())
        listOf("link","/Main.kt","../demo/Main.kt",".git/config").forEach { path ->
            assertThrows(IllegalArgumentException::class.java) { archive.file(path) }
        }
        device.project = "other"
        assertThrows(IllegalStateException::class.java) { archive.file("Main.kt") }
    }
}
