package ai.opencode.app.local

import ai.opencode.feature.transcript.MessageMarks
import ai.opencode.feature.session.removeDeletedChatReferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WorkspaceInstrumentedTest {
    @Test fun apkComparisonUsesActualInstalledArchives() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = LocalDeviceSettings(context)
        val project = device.project
        val archive = ProjectArchive(device,project)
        val id = UUID.randomUUID().toString()
        val folder = device.files.resolve("projects/$project/$id")
        check(folder.mkdirs())
        try {
            val packages = listOf(context,instrumentation.context)
            val entries = packages.mapIndexed { index, app ->
                val apk = File(folder,"$index.apk")
                File(app.applicationInfo.sourceDir).copyTo(apk)
                val entry = archive.apk(context,"$id/$index.apk")
                assertEquals(app.packageName,entry["packageId"])
                assertEquals(apk.length().toString(),entry["bytes"])
                assertTrue(entry.getValue("SHA-256 · certificate").length>=64)
                entry
            }
            assertNotEquals(entries[0]["packageId"],entries[1]["packageId"])
            assertTrue(entries[0].getValue("ABIs").contains(android.os.Build.SUPPORTED_ABIS.first()))
            File(folder,"broken.apk").writeText("not an apk")
            assertThrows(IllegalArgumentException::class.java) { archive.apk(context,"$id/broken.apk") }
        } finally { folder.deleteRecursively() }
    }

    @Test fun marksAreIsolatedAndRemovedAfterConfirmedDeletion() {
        val server = UUID.randomUUID().toString()
        val a=MessageMarks.Target(server,"a","demo","item")
        val b=MessageMarks.Target(server,"b","demo","item")
        try {
            a.toggle(1);a.toggle(2);b.toggle(2)
            assertEquals(3,a.mask())
            assertEquals(2,b.mask())
            removeDeletedChatReferences(server,"a","demo")
            assertEquals(0,a.mask())
            assertEquals(2,b.mask())
        } finally {
            removeDeletedChatReferences(server,"a","demo")
            removeDeletedChatReferences(server,"b","demo")
        }
    }
}
