package ai.opencode.app.local

import ai.opencode.app.R
import ai.opencode.core.ui.*
import ai.opencode.feature.settings.*
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ArchiveView(device: LocalDeviceSettings, project: String, open: (String) -> Unit) {
    val context = LocalContext.current
    val archive = remember(project) { ProjectArchive(device,project) }
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<ProjectArchive.Item>()) }
    var snapshots by remember { mutableStateOf(emptyList<ProjectArchive.Snapshot>()) }
    var path by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var export by remember { mutableStateOf<ProjectArchive.Item?>(null) }
    var compare by remember { mutableStateOf<ProjectArchive.Item?>(null) }
    var review by remember { mutableStateOf<Pair<ProjectArchive.Snapshot,String?>?>(null) }
    var active by remember { mutableStateOf<Job?>(null) }
    val busy = active != null
    val done = stringResource(R.string.local_settings_done)
    val failure = stringResource(R.string.archive_error)
    fun run(block: suspend () -> String) {
        if (active != null) return
        review = null
        message = ""
        active = scope.launch {
            try {
                message = withContext(Dispatchers.IO) { block() }
                entries = withContext(Dispatchers.IO) { archive.list() }
                snapshots = withContext(Dispatchers.IO) { archive.snapshots() }
            } catch (e:CancellationException) { message=failure;throw e }
            catch (_:Exception) { message=failure }
            finally { active=null }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val item = export
        export = null
        if (item != null && uri != null) run {
            val job = currentCoroutineContext()
            requireNotNull(context.contentResolver.openOutputStream(uri,"w")).use { out ->
                var last = 0L
                archive.export(item,out) { bytes ->
                    job.ensureActive()
                    val time = android.os.SystemClock.elapsedRealtime()
                    if (time-last >= 250) {
                        last=time
                        scope.launch { if (job.isActive) message="$bytes / ${item.size}" }
                    }
                }
            }
            done
        }
    }
    LaunchedEffect(project) { run { "" } }
    LazyColumn(contentPadding=PaddingValues(bottom=32.dp)) {
        item {
            SettingsSection(header=project,description=stringResource(R.string.archive_note)) {
                OpenCodeTextField(path,{path=it},singleLine=true,label=stringResource(R.string.archive_path),modifier=Modifier.fillMaxWidth().padding(12.dp))
                SettingsButtonRow(title=stringResource(R.string.archive_add),enabled=!busy && path.isNotBlank(),onClick={ val p=path;run {archive.update(p,true);done} })
                OpenCodeTextField(query,{query=it.take(256)},singleLine=true,label=stringResource(R.string.archive_search),modifier=Modifier.fillMaxWidth().padding(12.dp))
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    SettingsButtonRow(title=stringResource(R.string.local_settings_cancel),onClick={active?.cancel()})
                }
                if (message.isNotBlank()) SelectionContainer { Text(message, style=SettingsText.summary, modifier=Modifier.padding(16.dp)) }
                review?.let { (snapshot,digest) ->
                    SettingsButtonRow(title=stringResource(R.string.archive_restore),enabled=!busy,onClick={run {archive.restore(snapshot,digest);done}})
                    SettingsButtonRow(title=stringResource(R.string.local_settings_cancel),onClick={review=null;message=""})
                }
            }
        }
        items(entries.filter { it.path.contains(query,true) },key={it.path}) { item ->
            SettingsSection(header=item.path,description="${item.size} bytes · "+DateFormat.getDateTimeInstance().format(Date(item.changed))) {
                if (item.path.endsWith(".apk",true)) {
                    SettingsButtonRow(title=stringResource(R.string.archive_apk),enabled=!busy,onClick={
                        val first=compare
                        compare=if(first==null) item else null
                        run {
                            val a=archive.apk(context,first?.path ?: item.path)
                            val b=if(first!=null) archive.apk(context,item.path) else null
                            (first?.let { it.path+" → " }.orEmpty()+item.path+"\n")+
                                a.map { (k,v) -> k+"\n"+v+if (b==null || b[k]==v) "" else "\n→ "+b[k] }.joinToString("\n\n")
                        }
                    })
                } else {
                    SettingsButtonRow(title=stringResource(R.string.archive_open),enabled=!busy,onClick={open("projects/$project/${item.path}")})
                    SettingsButtonRow(title=stringResource(R.string.archive_snapshot),enabled=!busy,onClick={run {archive.take(item.path);done}})
                    SettingsButtonRow(title=stringResource(R.string.archive_links),enabled=!busy,onClick={run {archive.dependencies(item.path).joinToString("\n").ifBlank { "—" }}})
                }
                SettingsButtonRow(title=stringResource(R.string.archive_export),enabled=!busy && export==null,onClick={export=item;picker.launch(item.path.substringAfterLast('/'))})
                SettingsButtonRow(title=stringResource(R.string.archive_remove),enabled=!busy,onClick={run {archive.update(item.path,false);done}})
            }
        }
        items(snapshots,key={"snapshot-"+it.id}) { snap ->
            SettingsSection(header=snap.path,description=DateFormat.getDateTimeInstance().format(Date(snap.at))) {
                SettingsButtonRow(title=stringResource(R.string.archive_review),enabled=!busy,onClick={
                    run {
                        val (before,after)=archive.preview(snap)
                        withContext(Dispatchers.Main){ review=snap to before.digest }
                        snap.path+"\n"+snap.hash+"\n\n− "+before.text.take(1800)+"\n\n+ "+after.take(1800)
                    }
                })
                SettingsButtonRow(title=stringResource(R.string.archive_delete),enabled=!busy,onClick={run {archive.remove(snap);done}})
            }
        }
    }
}
