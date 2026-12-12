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

    @Test fun webCitationsExcludeLocalUserInfoAndDuplicates() {
        val rows=org.json.JSONArray()
        listOf("https://127.0.0.1/a","https://x.local/","https://me@example.com/","https://example.com/doc","https://example.com/doc","http://a.org").forEach {
            rows.put(org.json.JSONObject().put("url",it).put("title","Docs").put("description","<b>Text</b>"))
        }
        val data=org.json.JSONObject().put("web",org.json.JSONObject().put("results",rows))
        val results=Research.sources(data.toString()).getJSONArray("results")
        assertEquals(1,results.length())
        assertEquals("Text",results.getJSONObject(0).getString("untrustedSnippet"))
    }
    @Test fun treeAndDependencyBoundaries() {
        val root=file.parentFile!!
        val module=File(root,"feature/ui/build.gradle.kts").apply {parentFile!!.mkdirs();writeText("")}
        file.writeText("implementation(project(\":feature:ui\"))")
        assertEquals("feature/ui/build.gradle.kts",archive.edges("Main.kt").single().candidate)
        assertEquals(module.name,archive.page("","build.gradle",0).single().path.substringAfterLast('/'))
        assertThrows(IllegalArgumentException::class.java) { archive.page("../","",0) }
        val dir=File(root,"files").apply { mkdirs() }
        repeat(55) { File(dir,"item$it").writeText("") }
        assertEquals(51,archive.page("files","",0).size)
        assertEquals(5,archive.page("files","",50).size)
        Files.createSymbolicLink(File(dir,"alias").toPath(),file.toPath())
        assertTrue(archive.page("files","alias",0).isEmpty())
    }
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
