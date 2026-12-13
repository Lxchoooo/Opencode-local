package ai.opencode.app.local

import ai.opencode.app.R
import ai.opencode.core.ui.*
import ai.opencode.feature.settings.*
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.TimeUnit

internal object Workflow {
    enum class Step(val tool:String) { METADATA("stat"), SHA256("sha256sum"), LINES("wc") }
    fun argv(step:Step, file: File): List<String> {
        require(file.isAbsolute && file.path.none { it.isISOControl() })
        return listOf("/system/bin/toybox",step.tool) + (if(step==Step.LINES) listOf("-l") else emptyList()) + file.path
    }
    fun display(args:List<String>) = args.joinToString(" ") { "'" + it.replace("'","'\\''") + "'" }
    fun gradle(task:String,workers:Int)=ai.opencode.feature.session.SessionTools.gradle(task,workers)
    suspend fun execute(args:List<String>,directory:File):Pair<Int,String> = withContext(Dispatchers.IO) {
        require(commandSlots.tryAcquire()) { "3" }
        try {
            val process=ProcessBuilder(args).directory(directory).redirectErrorStream(true).start()
            try {
                process.outputStream.close()
                val output=async(Dispatchers.IO) {
                    process.inputStream.use { stream ->
                        val buf=ByteArray(4096)
                        val result=java.io.ByteArrayOutputStream()
                        while(true) {
                            val n=stream.read(buf)
                            if(n<0) break
                            result.write(buf,0,n.coerceAtMost(16384-result.size()))
                        }
                        result.toString("UTF-8")
                    }
                }
                withTimeout(120000) {
                    while(!process.waitFor(100,TimeUnit.MILLISECONDS)) ensureActive()
                    process.exitValue() to output.await()
                }
            } finally {
                if(process.isAlive) process.destroyForcibly()
                process.inputStream.close()
            }
        } finally { commandSlots.release() }
    }
}

internal val commandSlots = java.util.concurrent.Semaphore(3)

@Composable
internal fun WorkflowView(device:LocalDeviceSettings,project:String) = key(project) {
    val context=LocalContext.current
    val clipboard=remember { context.getSystemService(ClipboardManager::class.java) }
    val store=remember { context.getSharedPreferences("file-workflow-v1",0) }
    val scope=rememberCoroutineScope()
    val archive=remember { ProjectArchive(device,project) }
    var slot by remember { mutableIntStateOf(1) }
    val storage=if(slot==1) project else "$project:$slot"
    val saved=remember(storage) { store.getString(storage,null)?.lines().orEmpty() }
    var path by remember(storage) { mutableStateOf(saved.firstOrNull().orEmpty()) }
    var steps by remember(storage) { mutableStateOf(saved.drop(1).take(8).mapNotNull { name -> Workflow.Step.entries.find { it.name==name } }) }
    var result by remember(storage) { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var pending by remember { mutableStateOf<File?>(null) }
    var task by remember { mutableStateOf("assembleDebug") }
    var workers by remember { mutableIntStateOf(2) }
    val busy=job!=null
    val failure=stringResource(R.string.flow_failure)
    val cancelled=stringResource(R.string.flow_cancel)
    val done=stringResource(R.string.local_settings_done)
    val command=Workflow.gradle(task,workers)
    fun copy(text:String) { clipboard?.setPrimaryClip(ClipData.newPlainText("OpenCode",text)) }
    pending?.let { file ->
        val plan = steps.map { Workflow.argv(it,file) }
        AlertDialog(onDismissRequest={pending=null},title={Text(project)},text={
            LazyColumn {
                item { Text(stringResource(R.string.flow_scope)) }
                items(plan) { Text(Workflow.display(it),style=OpenCodeTextStyles.footnote,modifier=Modifier.padding(vertical=8.dp)) }
            }
        },confirmButton={
            TextButton(onClick={
                pending=null
                result=""
                job=scope.launch {
                    try {
                        for (args in plan) {
                            ensureActive()
                            check(withContext(Dispatchers.IO){archive.file(path)}==file)
                            val record=LocalTaskHistory.start(args[1])
                            var ok=false
                            try {
                                result+=Workflow.display(args)+"\n"
                                val (code,text)=Workflow.execute(args,file.parentFile!!)
                                result+=ai.opencode.feature.session.SessionTools.safeLog(text)+"\nexit=$code · "+(android.os.SystemClock.elapsedRealtime()-record.start)+" ms\n"
                                ok=code==0
                                if(!ok) break
                            } finally { LocalTaskHistory.end(record,ok) }
                        }
                    } catch(_:TimeoutCancellationException) { result+=failure }
                    catch(e:CancellationException) { result+=cancelled; throw e }
                    catch(_:Exception) { result+=failure }
                    finally { job=null }
                }
            }) { Text(stringResource(R.string.flow_run)) }
        },dismissButton={ TextButton(onClick={pending=null}) { Text(stringResource(R.string.local_settings_cancel)) } })
    }
    LazyColumn(contentPadding=PaddingValues(bottom=32.dp)) {
        item { ProjectWorkflowSettings(device,project) }
        item {
            SettingsSection(header=project,description=stringResource(R.string.flow_scope)) {
                if (!busy) {
                    LazyRow {
                        items(4) { i ->
                            TextButton(onClick={slot=i+1}) {
                                Text((if(slot==i+1) "✓ " else "")+stringResource(R.string.flow_slot,i+1))
                            }
                        }
                    }
                    OpenCodeTextField(path,{p->if(p.length<=512 && p.none { it.isISOControl() }) path=p},label=stringResource(R.string.archive_path),singleLine=true,modifier=Modifier.fillMaxWidth().padding(12.dp))
                    Workflow.Step.entries.forEach { step ->
                        SettingsButtonRow(title="+  "+step.tool,enabled=steps.size<8,onClick={ steps=steps+step })
                    }
                    steps.forEachIndexed { index,step ->
                        SettingsButtonRow(title="${index+1}  ${step.tool}   ×",onClick={ steps=steps.filterIndexed { i,_ -> i!=index } })
                    }
                    SettingsButtonRow(title=stringResource(R.string.flow_save),enabled=steps.isNotEmpty() && path.isNotBlank(),onClick={
                        store.edit().putString(storage,(listOf(path)+steps.map {it.name}).joinToString("\n")).apply()
                        result=done
                    })
                    SettingsButtonRow(title=stringResource(R.string.flow_clear),onClick={
                        store.edit().remove(storage).apply();steps=emptyList();path="";result=""
                    })
                    SettingsButtonRow(title=stringResource(R.string.flow_review),enabled=steps.isNotEmpty() && path.isNotBlank(),onClick={
                        job=scope.launch {
                            try { pending=withContext(Dispatchers.IO){archive.file(path)} }
                            catch(e:CancellationException){throw e}
                            catch(_:Exception){result=failure}
                            finally { job=null }
                        }
                    })
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    SettingsButtonRow(title=stringResource(R.string.local_settings_cancel),onClick={job?.cancel()})
                }
                if(result.isNotEmpty()) {
                    SelectionContainer { Text(result,style=SettingsText.summary,modifier=Modifier.padding(12.dp)) }
                    SettingsButtonRow(title=stringResource(ai.opencode.core.R.string.common_copy),onClick={copy(result)})
                }
            }
        }
        item {
            SettingsSection(header="Gradle",description=stringResource(R.string.flow_gradle)) {
                listOf("assembleDebug","test","lint").forEach { name ->
                    SettingsButtonRow(title=(if(name==task) "✓  " else "")+name,onClick={task=name})
                }
                Slider(workers.toFloat(),{workers=Math.round(it)},valueRange=1f..8f,steps=6,modifier=Modifier.padding(horizontal=12.dp))
                SelectionContainer { Text(command,style=SettingsText.summary,modifier=Modifier.padding(12.dp)) }
                SettingsButtonRow(title=stringResource(ai.opencode.core.R.string.common_copy),onClick={copy(command)})
            }
        }
    }
}
