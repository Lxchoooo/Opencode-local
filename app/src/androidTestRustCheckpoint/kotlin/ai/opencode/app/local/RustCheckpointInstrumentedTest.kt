package ai.opencode.app.local

import ai.opencode.app.local.RustCheckpointAdapter.Action
import ai.opencode.app.local.RustCheckpointAdapter.Phase
import ai.opencode.app.local.RustCheckpointAdapter.Scope
import ai.opencode.app.local.RustCheckpointAdapter.Snapshot
import ai.opencode.app.local.RustCheckpointAdapter.Unavailable
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RustCheckpointInstrumentedTest {
    @Test fun isolatesScopesAndReopensWithoutReplay() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("ai.opencode.standalone.rustcheckpoint", context.packageName)
        val root = File(context.noBackupFilesDir, "rust-checkpoint-fixture-v1")
        val before = root.list()?.toSet()
        assertNull(RustCheckpointAdapter.open(context, enabled = false))
        assertEquals(before, root.list()?.toSet())
        val fixture = checkNotNull(RustCheckpointAdapter.open(context, enabled = true))
        fun id() = UUID.randomUUID().toString().replace("-", "")
        val a = Scope(id(), id())
        val b = a.copy(workspace = id())
        val c = a.copy(task = id())
        val copied = Scope(id(), id())
        fun file(scope: Scope) = File(root, scope.workspace + "-" + scope.task + ".journal")
        try {
            assertThrows(Unavailable::class.java) { fixture.run(a, Action.Status) }
            for (scope in listOf(a, b, c)) assertEquals(Snapshot(Phase.Ready, 0uL), fixture.run(scope, Action.Init))
            assertEquals(Snapshot(Phase.InFlight, 1uL), fixture.run(a, Action.Start, 1uL))
            val reopened = checkNotNull(RustCheckpointAdapter.open(context, enabled = true))
            val pending = file(a).readBytes().toList()
            assertEquals(Snapshot(Phase.NeedsReview, 1uL), reopened.run(a, Action.Status))
            assertThrows(Unavailable::class.java) { reopened.run(a, Action.Start, 2uL) }
            assertEquals(pending, file(a).readBytes().toList())
            assertEquals(Snapshot(Phase.Ready, 0uL), reopened.run(b, Action.Status))
            assertEquals(Snapshot(Phase.Ready, 0uL), reopened.run(c, Action.Status))
            file(a).copyTo(file(copied))
            assertThrows(Unavailable::class.java) { reopened.run(copied, Action.Status) }
            assertEquals(Snapshot(Phase.NeedsReview, 1uL), reopened.run(a, Action.Recover))
            val recovered = file(a).readBytes().toList()
            assertEquals(Snapshot(Phase.NeedsReview, 1uL), reopened.run(a, Action.Recover))
            assertEquals(recovered, file(a).readBytes().toList())
            assertEquals(Snapshot(Phase.Ready, 1uL), reopened.run(a, Action.ConfirmNotApplied, 1uL))
            assertEquals(Snapshot(Phase.Completed, 1uL), reopened.run(a, Action.Complete))
        } finally {
            for (scope in listOf(a, b, c, copied)) {
                val journal = file(scope)
                journal.delete()
                File(root, "." + journal.name + ".lock").delete()
            }
            if (before == null) root.delete()
        }
    }
}
