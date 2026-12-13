package ai.opencode.app.local

import ai.opencode.app.R
import androidx.compose.ui.res.stringResource

import ai.opencode.core.ui.*
import ai.opencode.feature.settings.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal class ProjectWorkflows(private val files: LocalFiles, project: String) {
    data class Plan(val id:String,val name:String,val commands:List<String>)
    private val directory=WorkspaceRoot(files.resolve("projects")).project(project)
    private val path=directory.relativeTo(files.root).invariantSeparatorsPath+"/.opencode/android-workflows.json"
    fun list():List<Plan> {
        val text=files.read(path).text
        if(text.isBlank())return emptyList()
        val array=JSONArray(text)
        return (0 until array.length()).map { i ->
            val row=array.getJSONObject(i);val commands=row.getJSONArray("commands")
            Plan(row.getString("id"),row.getString("name"),(0 until commands.length()).map { commands.getString(it) })
        }
    }
    fun save(plan:Plan) {
        require(plan.name.isNotBlank() && plan.name.length<=120)
        require(plan.commands.isNotEmpty() && plan.commands.all { it.isNotBlank() && it.length<=4096 && '\u0000' !in it })
        mutate { rows ->
            val index=rows.indexOfFirst { it.id==plan.id }
            if(index<0)rows.add(plan) else rows[index]=plan
        }
    }
    fun delete(id:String)=mutate { it.removeAll { row -> row.id==id } }
    fun move(id:String,offset:Int)=mutate { rows ->
        val index=rows.indexOfFirst { it.id==id };val target=index+offset
        if(index>=0 && target in rows.indices)rows.add(target,rows.removeAt(index))
    }
    private fun mutate(block:(MutableList<Plan>)->Unit) {
        val before=files.read(path)
        val rows=list().toMutableList();block(rows)
        val output=JSONArray()
        rows.forEach { output.put(JSONObject().put("id",it.id).put("name",it.name).put("commands",JSONArray(it.commands))) }
        files.save(before,output.toString(2))
    }
    suspend fun run(plan:Plan, execute: suspend (String,File)->ManualShell.Result = {command,directory -> ManualShell.execute(listOf("/system/bin/sh","-c",command),directory)}, onStep:(String)->Unit):Boolean {
        require(plan.commands.isNotEmpty() && plan.commands.all { it.isNotBlank() && it.length<=4096 && '\u0000' !in it })
        for((i,command) in plan.commands.withIndex()) {
            currentCoroutineContext().ensureActive()
            check(commandSlots.tryAcquire()) { "3 comandos em execução" }
            val record=LocalTaskHistory.start("workflow")
            LocalTaskHistory.register(record,null,currentCoroutineContext().job)
            var ok=false
            try {
                onStep("Etapa ${i+1}/${plan.commands.size}")
                check(directory.isDirectory && directory.canonicalFile==directory)
                val result=execute(command,directory)
                onStep(ai.opencode.feature.session.SessionTools.safeLog(result.text)+"\nexit=${result.exit}")
                ok=result.exit==0
                if(!ok)return false
            } finally { LocalTaskHistory.end(record,ok);commandSlots.release() }
        }
        return true
    }
}

@Composable internal fun ProjectWorkflowSettings(device:LocalDeviceSettings,project:String) = key(project) {
    val store=remember { ProjectWorkflows(device.files,project) }
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    val copy=mapOf(
        "integration_copy_18" to stringResource(R.string.integration_copy_18),
        "integration_copy_19" to stringResource(R.string.integration_copy_19),
        "integration_copy_20" to stringResource(R.string.integration_copy_20),
        "integration_copy_21" to stringResource(R.string.integration_copy_21),
        "integration_copy_22" to stringResource(R.string.integration_copy_22),
        "integration_copy_23" to stringResource(R.string.integration_copy_23),
        "integration_copy_24" to stringResource(R.string.integration_copy_24),
        "integration_copy_25" to stringResource(R.string.integration_copy_25),
        "integration_copy_26" to stringResource(R.string.integration_copy_26),
        "integration_copy_27" to stringResource(R.string.integration_copy_27),
        "integration_copy_28" to stringResource(R.string.integration_copy_28),
        "integration_copy_29" to stringResource(R.string.integration_copy_29),
        "integration_copy_30" to stringResource(R.string.integration_copy_30),
        "integration_copy_31" to stringResource(R.string.integration_copy_31),
        "integration_copy_32" to stringResource(R.string.integration_copy_32),
        "integration_copy_33" to stringResource(R.string.integration_copy_33),
        "integration_copy_34" to stringResource(R.string.integration_copy_34),
        "integration_copy_35" to stringResource(R.string.integration_copy_35),
        "integration_copy_36" to stringResource(R.string.integration_copy_36),
        "integration_copy_37" to stringResource(R.string.integration_copy_37),
        "integration_copy_38" to stringResource(R.string.integration_copy_38)
    )
    var rows by remember { mutableStateOf(emptyList<ProjectWorkflows.Plan>()) }
    var id by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var name by remember { mutableStateOf("") }
    var commands by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var review by remember { mutableStateOf<ProjectWorkflows.Plan?>(null) }
    var output by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { try { withContext(Dispatchers.IO) { store.list() }.let { rows=it } } catch(_:Exception) { error=copy.getValue("integration_copy_18") } }
    fun mutate(action:()->Unit) {
        if(job!=null)return
        job=scope.launch {
            try { withContext(Dispatchers.IO) { action();store.list() }.let { rows=it };error="" }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { error=copy.getValue("integration_copy_19") }
            finally { job=null }
        }
    }
    SettingsSection(header=copy.getValue("integration_copy_20"),description=copy.getValue("integration_copy_21")) {
        rows.forEachIndexed { index,row ->
            SettingsButtonRow(title=row.name,enabled=job==null,onClick={id=row.id;name=row.name;commands=row.commands.joinToString("\n")})
            Row {
                TextButton(enabled=job==null&&index>0,onClick={mutate {store.move(row.id,-1)}}) {Text(copy.getValue("integration_copy_22"))}
                TextButton(enabled=job==null&&index<rows.lastIndex,onClick={mutate {store.move(row.id,1)}}) {Text(copy.getValue("integration_copy_23"))}
                TextButton(enabled=job==null,onClick={mutate {store.save(row.copy(id=UUID.randomUUID().toString(),name=row.name.take(110)+copy.getValue("integration_copy_24")))}}) {Text(copy.getValue("integration_copy_25"))}
            }
        }
        OpenCodeTextField(name,{name=it},label=copy.getValue("integration_copy_26"),modifier=Modifier.fillMaxWidth().padding(12.dp))
        OpenCodeTextField(commands,{commands=it},label=copy.getValue("integration_copy_27"),modifier=Modifier.fillMaxWidth().padding(12.dp))
        SettingsButtonRow(title=copy.getValue("integration_copy_28"),enabled=job==null,onClick={id=UUID.randomUUID().toString();name="";commands="";output=""})
        SettingsButtonRow(title=copy.getValue("integration_copy_29"),enabled=job==null&&name.isNotBlank()&&commands.isNotBlank(),onClick={
            val plan=ProjectWorkflows.Plan(id,name,commands.lines().filter { it.isNotBlank() });mutate {store.save(plan)}
        })
        if(rows.any {it.id==id}) SettingsButtonRow(title=copy.getValue("integration_copy_30"),enabled=job==null,onClick={val selected=id;mutate {androidx.work.WorkManager.getInstance(context).cancelUniqueWork(ScheduledProjectWorkflow.workName(project,selected)).result.get();store.delete(selected)}})
        SettingsButtonRow(title=copy.getValue("integration_copy_31"),enabled=job==null&&commands.isNotBlank(),onClick={review=ProjectWorkflows.Plan(id,name,commands.lines().filter {it.isNotBlank()})})
        if(job!=null) SettingsButtonRow(title=copy.getValue("integration_copy_32"),onClick={job?.cancel()})
        if(error.isNotBlank()) Text(error,modifier=Modifier.padding(12.dp))
        if(output.isNotBlank()) SelectionContainer {Text(output,modifier=Modifier.padding(12.dp))}
    }
    rows.firstOrNull {it.id==id}?.let { ProjectWorkflowSchedule(project,it) }
    review?.let { plan ->
        OpenCodeAlertDialog(onDismissRequest={review=null},title={Text(stringResource(R.string.workflow_run_project,project))},
            text={Text(plan.commands.joinToString("\n\n")+copy.getValue("integration_copy_33"))},
            confirmButton={TextButton(onClick={
                review=null;output=""
                job=scope.launch {
                    try {
                        val completed=store.run(plan) { line -> output=(output+"\n"+line).takeLast(65536) }
                        output+="\n"+if(completed)copy.getValue("integration_copy_34") else copy.getValue("integration_copy_35")
                    } catch(e:CancellationException) { output+=copy.getValue("integration_copy_36");throw e }
                    catch(_:Exception) { output+=copy.getValue("integration_copy_37") }
                    finally { job=null }
                }
            }) {Text(copy.getValue("integration_copy_38"))}},
            dismissButton={TextButton(onClick={review=null}) {Text(copy.getValue("integration_copy_32"))}})
    }
}
