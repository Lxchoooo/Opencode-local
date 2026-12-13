package ai.opencode.app.local

import android.app.Application
import java.nio.file.Files
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class ProjectWorkflowsTests {
    @Test fun persistenceReorderingAndProjectsRemainIndependent() {
        val root=Files.createTempDirectory("workflows").toFile()
        try {
            val files=LocalFiles(root)
            val first=ProjectWorkflows(files,"first")
            val second=ProjectWorkflows(files,"second")
            val one=ProjectWorkflows.Plan("one","Primeiro",listOf("printf first"))
            first.save(one);first.save(one.copy(id="two",name="Segundo"))
            first.move("two",-1)
            assertEquals(listOf("two","one"),ProjectWorkflows(files,"first").list().map {it.id})
            second.save(one.copy(name="Outro projeto"))
            first.delete("one")
            assertEquals(listOf("two"),first.list().map {it.id})
            assertEquals("Outro projeto",second.list().single().name)
            assertThrows(IllegalArgumentException::class.java) { ProjectWorkflows(files,"../outside") }
        } finally {root.deleteRecursively()}
    }
    @Test fun commandsRunInProjectAndStopAfterFailure() = runBlocking {
        val root=Files.createTempDirectory("workflows-exec").toFile()
        try {
            val files=LocalFiles(root);val store=ProjectWorkflows(files,"fixture")
            val plan=ProjectWorkflows.Plan("one","Failure",listOf("printf ok > result.txt","exit 7","touch skipped.txt"))
            val output=mutableListOf<String>()
            val permits=commandSlots.availablePermits()
            assertFalse(store.run(plan,{command,directory -> ManualShell.execute(listOf("/bin/sh","-c",command),directory)},output::add))
            assertEquals("ok",files.resolve("projects/fixture/result.txt").readText())
            assertFalse(files.resolve("projects/fixture/skipped.txt").exists())
            assertTrue(output.any { it.contains("exit=7") })
            assertEquals(permits,commandSlots.availablePermits())
        } finally {root.deleteRecursively()}
    }
    @Test fun centralCancellationReleasesCommandSlot() = runBlocking {
        val root=Files.createTempDirectory("workflow-cancel").toFile()
        try {
            val store=ProjectWorkflows(LocalFiles(root),"fixture")
            val entered=CompletableDeferred<Unit>()
            val permits=commandSlots.availablePermits()
            val job=launch {
                store.run(ProjectWorkflows.Plan("one","Wait",listOf("sleep 60")),
                    { _,_ -> entered.complete(Unit);awaitCancellation() },{})
            }
            withTimeout(3000) { entered.await() }
            val entry=LocalTaskHistory.tasks.value.first {it.name=="workflow" && it.completed==null}
            LocalTaskHistory.cancel(entry.id)
            withTimeout(3000) {job.join()}
            assertTrue(job.isCancelled)
            assertEquals(permits,commandSlots.availablePermits())
            assertTrue(LocalTaskHistory.tasks.value.first {it.id==entry.id}.cancelled)
        } finally {root.deleteRecursively()}
    }

}
