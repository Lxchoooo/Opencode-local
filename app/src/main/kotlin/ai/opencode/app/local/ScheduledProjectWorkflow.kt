package ai.opencode.app.local

import ai.opencode.app.R
import androidx.compose.ui.res.stringResource

import android.content.Context
import androidx.annotation.Keep
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.work.*
import ai.opencode.core.ui.OpenCodeAlertDialog
import ai.opencode.feature.settings.*
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit

@Keep
class ScheduledProjectWorkflow(context:Context,parameters:WorkerParameters):CoroutineWorker(context,parameters) {
    override suspend fun doWork():Result = withContext(Dispatchers.IO) {
        val project=inputData.getString("project") ?: return@withContext Result.failure()
        val planID=inputData.getString("plan") ?: return@withContext Result.failure()
        val expected=inputData.getString("approval") ?: return@withContext Result.failure()
        val store=runCatching {ProjectWorkflows(LocalDeviceSettings(applicationContext).files,project)}.getOrNull()
            ?: return@withContext Result.failure()
        val plan=runCatching {store.list().firstOrNull {it.id==planID}}.getOrNull()
        if(plan==null || fingerprint(plan)!=expected) {
            WorkManager.getInstance(applicationContext).cancelUniqueWork(workName(project,planID))
            report(applicationContext,project,planID,"approval_changed")
            return@withContext Result.failure()
        }
        try {
            val success=store.run(plan,onStep={})
            report(applicationContext,project,planID,if(success)"success" else "failed")
            if(success)Result.success() else Result.failure()
        } catch(e:CancellationException) {
            report(applicationContext,project,planID,"cancelled")
            throw e
        } catch(_:Exception) {
            report(applicationContext,project,planID,"failed")
            Result.failure()
        }
    }
    companion object {
        internal fun fingerprint(plan:ProjectWorkflows.Plan)=LocalFiles.digest(org.json.JSONArray(plan.commands).toString().toByteArray())
        fun workName(project:String,id:String)="project-workflow-"+LocalFiles.digest((project+"\u0000"+id).toByteArray())
        private fun report(context:Context,project:String,id:String,result:String) {
            val prefs=context.getSharedPreferences("project-workflow-results",0)
            val key=workName(project,id)
            synchronized(ScheduledProjectWorkflow::class.java) {
                val history=(listOf(System.currentTimeMillis().toString()+"|"+result)+prefs.getString(key,"").orEmpty().lines().filter {it.isNotBlank()}).take(20)
                prefs.edit().putString(key,history.joinToString("\n")).commit()
            }
        }
    }
}

@Composable internal fun ProjectWorkflowSchedule(project:String,plan:ProjectWorkflows.Plan) {
    val context=LocalContext.current.applicationContext
    val manager=remember {WorkManager.getInstance(context)}
    val name=ScheduledProjectWorkflow.workName(project,plan.id)
    val infos by remember(name) {manager.getWorkInfosForUniqueWorkFlow(name)}.collectAsState(emptyList())
    val active=infos.firstOrNull {!it.state.isFinished}
    val scope=rememberCoroutineScope()
    val copy=mapOf(
        "workflow_schedule_1" to stringResource(R.string.workflow_schedule_1),
        "workflow_schedule_2" to stringResource(R.string.workflow_schedule_2),
        "workflow_schedule_3" to stringResource(R.string.workflow_schedule_3),
        "workflow_schedule_4" to stringResource(R.string.workflow_schedule_4),
        "workflow_schedule_5" to stringResource(R.string.workflow_schedule_5),
        "workflow_schedule_6" to stringResource(R.string.workflow_schedule_6),
        "workflow_schedule_7" to stringResource(R.string.workflow_schedule_7),
        "workflow_schedule_8" to stringResource(R.string.workflow_schedule_8),
        "workflow_schedule_9" to stringResource(R.string.workflow_schedule_9),
        "workflow_schedule_10" to stringResource(R.string.workflow_schedule_10),
        "workflow_schedule_11" to stringResource(R.string.workflow_schedule_11),
        "workflow_schedule_12" to stringResource(R.string.workflow_schedule_12)
    )
    var confirm by remember {mutableStateOf(false)}
    var hours by remember {mutableIntStateOf(24)}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf(false)}
    var revision by remember {mutableIntStateOf(0)}
    val last=remember(name,infos,revision) {context.getSharedPreferences("project-workflow-results",0).getString(name,"").orEmpty()}
    fun change(enable:Boolean) {
        if(busy)return
        busy=true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if(enable) {
                        val request=PeriodicWorkRequestBuilder<ScheduledProjectWorkflow>(hours.toLong(),TimeUnit.HOURS)
                            .setInitialDelay(hours.toLong(),TimeUnit.HOURS)
                            .setInputData(workDataOf("project" to project,"plan" to plan.id,"approval" to ScheduledProjectWorkflow.fingerprint(plan)))
                            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build())
                            .build()
                        manager.enqueueUniquePeriodicWork(name,ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,request).result.get()
                    } else manager.cancelUniqueWork(name).result.get()
                }
                error=false;revision++
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {error=true}
            finally {busy=false}
        }
    }
    SettingsSection(header=copy.getValue("workflow_schedule_1"),description=copy.getValue("workflow_schedule_2")) {
        listOf(6,12,24,168).forEach {period ->
            SettingsButtonRow(title=(if(hours==period)"✓ " else "")+"$period h",enabled=!busy,onClick={hours=period})
        }
        active?.let {work ->
            val next=work.nextScheduleTimeMillis.takeIf {it>0 && it<Long.MAX_VALUE}
            SettingsRow(title=work.state.name,symbol=null,value=next?.let {java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))},showsChevron=false)
        }
        last.lines().filter {it.isNotBlank()}.forEach {line ->
            val fields=line.split('|',limit=2)
            val at=fields.firstOrNull()?.toLongOrNull()
            val status=when(fields.getOrNull(1)) {
                "success" -> copy.getValue("workflow_schedule_3")
                "cancelled" -> copy.getValue("workflow_schedule_4")
                "approval_changed" -> copy.getValue("workflow_schedule_5")
                else -> copy.getValue("workflow_schedule_6")
            }
            SettingsRow(title=status,symbol=null,value=at?.let {java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))},showsChevron=false)
        }
        SettingsButtonRow(title=copy.getValue("workflow_schedule_7"),enabled=!busy,onClick={confirm=true})
        if(active!=null) SettingsButtonRow(title=copy.getValue("workflow_schedule_8"),enabled=!busy,onClick={change(false)})
        if(error) SettingsRow(title=copy.getValue("workflow_schedule_9"),symbol=null,showsChevron=false)
    }
    if(confirm) OpenCodeAlertDialog(onDismissRequest={confirm=false},title={Text(copy.getValue("workflow_schedule_10"))},
        text={Text(plan.commands.joinToString("\n\n")+stringResource(R.string.workflow_schedule_consent,hours))},
        confirmButton={TextButton(onClick={confirm=false;change(true)}) {Text(copy.getValue("workflow_schedule_11"))}},
        dismissButton={TextButton(onClick={confirm=false}) {Text(copy.getValue("workflow_schedule_12"))}})
}
