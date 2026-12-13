package ai.opencode.app.local

import android.content.Intent
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IntegrationSettingsInstrumentedTest {
    private fun nodes(node:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> =
        if(node==null)emptyList() else listOf(node)+(0 until node.childCount).flatMap {nodes(node.getChild(it))}
    @Test fun nativeIntegrationPageOpensFullConfigurationEditor() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val monitor=instrumentation.addMonitor(LocalSettingsActivity::class.java.name,null,false)
        context.startActivity(Intent(context,LocalSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("localPage",13))
        val activity=monitor.waitForActivityWithTimeout(90_000)
        assertNotNull(activity)
        fun find(text:String):AccessibilityNodeInfo? = nodes(instrumentation.uiAutomation.rootInActiveWindow).firstOrNull {it.text?.toString()?.contains(text)==true}
        fun waitFor(text:String):AccessibilityNodeInfo {
            repeat(if (ai.opencode.app.BuildConfig.STANDALONE_ABI=="x86_64") 600 else 120) {
                find(text)?.let {return it}
                Thread.sleep(250)
            }
            error("Missing expected control: $text")
        }
        fun click(node:AccessibilityNodeInfo) {
            var current:AccessibilityNodeInfo?=node
            while(current!=null && !current.isClickable)current=current.parent
            assertTrue(current?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true)
        }
        try {
            waitFor("Plugins e MCP")
            click(waitFor("Preencher GitHub"))
            waitFor("https://api.githubcopilot.com/mcp/x/all")
            val edit="Editar, remover ou revisar"
            repeat(15) {
                if(find(edit)==null) {
                    nodes(instrumentation.uiAutomation.rootInActiveWindow).firstOrNull {it.isScrollable}
                        ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    Thread.sleep(350)
                }
            }
            click(waitFor(edit))
            waitFor("opencode.json")
            assertTrue(nodes(instrumentation.uiAutomation.rootInActiveWindow).any {it.isEditable})
            instrumentation.runOnMainSync {
                assertTrue(activity!!.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_SECURE !=0)
            }
        } finally {
            instrumentation.runOnMainSync {activity?.finish()}
            instrumentation.removeMonitor(monitor)
        }
    }
    @Test fun workflowUsesAndroidShellAndStopsOnFailure() = kotlinx.coroutines.runBlocking<Unit> {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val files=LocalDeviceSettings(context).files
        val project="workflow-fixture-"+java.util.UUID.randomUUID()
        val store=ProjectWorkflows(files,project)
        try {
            val plan=ProjectWorkflows.Plan("fixture","Shell",listOf("printf android > result.txt","exit 7","touch skipped.txt"))
            store.save(plan)
            val output=mutableListOf<String>()
            assertFalse(store.run(store.list().single(),onStep={output.add(it)}))
            assertEquals("android",files.resolve("projects/$project/result.txt").readText())
            assertFalse(files.resolve("projects/$project/skipped.txt").exists())
            assertTrue(output.any {it.contains("exit=7")})
        } finally {files.resolve("projects/$project").deleteRecursively()}
    }

    @Test fun backgroundWorkflowRequiresUnchangedApprovedCommands() = kotlinx.coroutines.runBlocking<Unit> {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val files=LocalDeviceSettings(context).files
        val project="schedule-fixture-"+java.util.UUID.randomUUID()
        val store=ProjectWorkflows(files,project)
        val manager=androidx.work.WorkManager.getInstance(context)
        val plan=ProjectWorkflows.Plan("fixture","Schedule",listOf("printf worker > scheduled.txt"))
        val name=ScheduledProjectWorkflow.workName(project,plan.id)
        suspend fun execute(expected:String):androidx.work.WorkInfo.State {
            val request=androidx.work.OneTimeWorkRequestBuilder<ScheduledProjectWorkflow>()
                .setInputData(androidx.work.workDataOf("project" to project,"plan" to plan.id,"approval" to expected)).build()
            manager.enqueueUniqueWork(name,androidx.work.ExistingWorkPolicy.REPLACE,request).result.get()
            return kotlinx.coroutines.withTimeout(180_000) {
                var state=manager.getWorkInfoById(request.id).get()!!.state
                while(!state.isFinished) {
                    kotlinx.coroutines.delay(250)
                    state=manager.getWorkInfoById(request.id).get()!!.state
                }
                state
            }
        }
        try {
            store.save(plan)
            val hash=ScheduledProjectWorkflow.fingerprint(plan)
            assertEquals(androidx.work.WorkInfo.State.SUCCEEDED,execute(hash))
            assertEquals("worker",files.resolve("projects/$project/scheduled.txt").readText())
            store.save(plan.copy(commands=listOf("touch unapproved.txt")))
            assertTrue(execute(hash) in setOf(androidx.work.WorkInfo.State.FAILED,androidx.work.WorkInfo.State.CANCELLED))
            assertFalse(files.resolve("projects/$project/unapproved.txt").exists())
        } finally {
            manager.cancelUniqueWork(name).result.get()
            files.resolve("projects/$project").deleteRecursively()
        }
    }

    @Test fun cancellingWorkflowStopsItsShellChild() = kotlinx.coroutines.runBlocking<Unit> {
        val files=LocalDeviceSettings(InstrumentationRegistry.getInstrumentation().targetContext).files
        val project="cancel-fixture-"+java.util.UUID.randomUUID()
        val store=ProjectWorkflows(files,project)
        val scope=kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()+kotlinx.coroutines.Dispatchers.IO)
        var child:Int?=null
        try {
            val job=scope.launch {
                store.run(ProjectWorkflows.Plan("fixture","Cancel",listOf("/system/bin/sleep 120 & echo $! > child.pid; wait")),onStep={})
            }
            val path=files.resolve("projects/$project/child.pid")
            kotlinx.coroutines.withTimeout(90_000) {
                while(!path.exists() || path.length()==0L)kotlinx.coroutines.delay(100)
            }
            child=path.readText().trim().toInt()
            val stat=java.io.File("/proc/$child/stat")
            assertTrue(stat.canRead())
            val task=LocalTaskHistory.tasks.value.first {it.name=="workflow" && it.completed==null}
            LocalTaskHistory.cancel(task.id)
            kotlinx.coroutines.withTimeout(30_000) {job.join()}
            assertTrue(job.isCancelled)
            kotlinx.coroutines.withTimeout(30_000) {
                while(stat.exists() && stat.readText().substringAfterLast(") ").firstOrNull()!='Z')kotlinx.coroutines.delay(100)
            }
        } finally {
            scope.cancel()
            child?.let {runCatching {android.os.Process.killProcess(it)}}
            files.resolve("projects/$project").deleteRecursively()
        }
    }

    @Test fun androidWorkflowCanRunLongerThanThirtySeconds() = kotlinx.coroutines.runBlocking<Unit> {
        val files=LocalDeviceSettings(InstrumentationRegistry.getInstrumentation().targetContext).files
        val project="long-fixture-"+java.util.UUID.randomUUID()
        val store=ProjectWorkflows(files,project)
        try {
            val started=android.os.SystemClock.elapsedRealtime()
            assertTrue(store.run(ProjectWorkflows.Plan("fixture","Long",listOf("/system/bin/sleep 33; printf complete > result.txt")),onStep={}))
            assertTrue(android.os.SystemClock.elapsedRealtime()-started>=33_000)
            assertEquals("complete",files.resolve("projects/$project/result.txt").readText())
        } finally {files.resolve("projects/$project").deleteRecursively()}
    }

}
