package ai.opencode.app.local

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LongCommandTest {
    @Test fun threeCommandsRemainAlivePastThirtySeconds() = runBlocking<Unit> {
        val results = withTimeout(60000) {
            (1..3).map { i -> async { ManualShell.execute(listOf("/bin/sh","-c","sleep 32; printf result-$i; exit $i")) } }.awaitAll()
        }
        assertEquals(listOf(1,2,3),results.map { it.exit })
        assertEquals(listOf("result-1","result-2","result-3"),results.map { it.text })
    }
    @Test fun cancellationStopsProcessAndReleasesSlot() = runBlocking<Unit> {
        val pid = File.createTempFile("test-shell",".pid")
        try {
            val task = async { ManualShell.execute(listOf("/bin/sh","-c","echo \$\$ > \"\$1\"; exec sleep 200","sh",pid.path)) }
            withTimeout(5000) { while (pid.length()==0L) delay(10) }
            val handle=ProcessHandle.of(pid.readText().trim().toLong()).get()
            assertTrue(handle.isAlive)
            withTimeout(5000) {
                task.cancelAndJoin()
                while(handle.isAlive) delay(10)
            }
            assertTrue(task.isCancelled)
        } finally { pid.delete() }
    }
    @Test fun argvCannotInsertCommands() {
        val args=Workflow.argv(Workflow.Step.LINES,File("/tmp/a'; echo unknown"))
        assertEquals(listOf("/system/bin/toybox","wc","-l","/tmp/a'; echo unknown"),args)
        assertThrows(IllegalArgumentException::class.java) { Workflow.gradle("test; whoami",2) }
        assertThrows(IllegalArgumentException::class.java) { Workflow.gradle("test",9) }
    }
}
