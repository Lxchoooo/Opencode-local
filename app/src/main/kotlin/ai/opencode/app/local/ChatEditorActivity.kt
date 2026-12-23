package ai.opencode.app.local

import ai.opencode.core.io.readUpToCompat

import ai.opencode.app.R
import ai.opencode.core.ui.OpenCodeAlertDialog
import androidx.compose.ui.res.stringResource
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.ui.OpenCodeAppTheme
import ai.opencode.feature.media.SyntaxHighlighter
import ai.opencode.feature.session.SecretFilter
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Local, non-exported file viewer. No file content is saved in the Activity bundle. */
class ChatEditorActivity : ComponentActivity() {
    private lateinit var root: File
    private val cap=256*1024
    private data class Tab(val file:File,val base:String,val draft:String=base,val conflict:Boolean=false)
    private class DiskChanged : Exception()
    private lateinit var recovery:EditorDrafts
    private val writer=ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy=true }
    private var pending:java.util.concurrent.Future<*>?=null
    private var latest:List<EditorDrafts.Item>?=null
    private var warning by mutableStateOf(false)
    private var projectId=""
    private fun loadDrafts():List<Tab> {
        projectId=ChatDirectories(this).vault.member(root.path)
        recovery=EditorDrafts(noBackupFilesDir,root,projectId)
        return recovery.load().mapNotNull {
            val current=runCatching { read(it.file) }.getOrNull()
            if(current==it.draft) null else Tab(it.file,it.base,it.draft,current!=it.base)
        }
    }
    private fun checkpoint(tabs:List<Tab>,delayMillis:Long=300L) {
        if(!::recovery.isInitialized)return
        latest=tabs.filter { it.base!=it.draft }.map { EditorDrafts.Item(it.file,it.base,it.draft) }
        enqueue(delayMillis)
    }
    private fun enqueue(delayMillis:Long) {
        val items=latest ?: return
        pending?.cancel(false)
        pending=writer.schedule(Runnable {
            val ok=runCatching { recovery.save(items) }.isSuccess
            runOnUiThread {
                if(!isDestroyed && latest===items){
                    warning=!ok
                    if(ok)latest=null
                }
            }
        },delayMillis,TimeUnit.MILLISECONDS)
    }
    override fun onStop() {
        enqueue(0)
        super.onStop()
    }
    override fun onDestroy() {
        writer.shutdown()
        super.onDestroy()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val dir=intent.getStringExtra("directory")?.let { File(it).canonicalFile }
        if(dir==null || !ChatDirectories(this).approved(dir) || !dir.isDirectory) { finish(); return }
        root=dir
        setContent { OpenCodeAppTheme { Surface(Modifier.fillMaxSize()) { Editor() } } }
    }
    private fun checked(f:File):File {
        require(f.absoluteFile==f.canonicalFile && f.toPath().startsWith(root.toPath()) && !Files.isSymbolicLink(f.toPath()))
        return f
    }
    private fun read(f:File):String {
        require(checked(f).isFile && f.length()<=cap) { "Editor limitado a 256 KiB. Use a busca do agente em arquivos grandes." }
        val bytes=f.inputStream().use { it.readUpToCompat(cap+1) }
        require(bytes.size<=cap && 0.toByte() !in bytes) { "Arquivo binário ou grande demais" }
        return bytes.decodeToString(throwOnInvalidSequence=true)
    }
    private fun history(f:File):File = File(noBackupFilesDir,"edits/"+LocalFiles.digest(f.path.toByteArray()))
    private fun requireUnchanged(tab:Tab) {
        if(runCatching { read(tab.file) }.getOrNull()!=tab.base) throw DiskChanged()
    }
    private fun save(tab:Tab) {
        val directories=ChatDirectories(this)
        check(directories.approved(root) && directories.vault.member(root.path)==projectId && !tab.conflict)
        val bytes=tab.draft.toByteArray()
        require(bytes.size<=cap)
        val f=checked(tab.file)
        requireUnchanged(tab)
        val folder=history(f)
        folder.mkdirs()
        val backup=File.createTempFile("rev-", ".txt", folder)
        backup.writeText(tab.base)
        val tmp=File.createTempFile(".save-", ".tmp", f.parentFile)
        try {
            tmp.outputStream().use { it.write(bytes); it.fd.sync() }
            requireUnchanged(tab)
            if(f.canExecute()) tmp.setExecutable(true,true)
            Files.move(tmp.toPath(),f.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            check(read(f)==tab.draft)
            folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(10).forEach { it.delete() }
        } finally { tmp.delete() }
    }
    private fun git(diff:Boolean):String {
        val repo=checked(File(root,".git"))
        require(repo.isDirectory) { "Esta pasta ainda não tem repositório Git." }
        val binary=File(applicationInfo.nativeLibraryDir,"libgit.so")
        val args=listOf(binary.path,"-c","core.fsmonitor=false","-c","core.hooksPath=/dev/null","--no-pager") +
            if(diff) listOf("diff","--no-ext-diff","--no-textconv","--stat","--patch","HEAD","--") else listOf("status","--short","--branch")
        val process=ProcessBuilder(args).directory(root).redirectErrorStream(true).apply {
            environment().clear()
            environment().putAll(mapOf("HOME" to cacheDir.path,"PATH" to "/system/bin","GIT_CONFIG_NOSYSTEM" to "1",
                "GIT_CONFIG_GLOBAL" to "/dev/null","GIT_OPTIONAL_LOCKS" to "0","GIT_TERMINAL_PROMPT" to "0",
                "GIT_CEILING_DIRECTORIES" to root.parent.orEmpty(),"GIT_DIR" to repo.path,"GIT_WORK_TREE" to root.path))
        }.start()
        try {
            process.outputStream.close()
            val input=process.inputStream
            val worker=java.util.concurrent.FutureTask<ByteArray> { input.use { it.readUpToCompat(65537) } }
            Thread(worker,"git-output").apply { isDaemon=true; start() }
            val bytes=worker.get(8,java.util.concurrent.TimeUnit.SECONDS)
            val value=bytes.decodeToString(endIndex=minOf(bytes.size,65536))+if(bytes.size>65536) "\n… saída parcial" else ""
            return SecretFilter.clean(value).ifBlank { "Sem mudanças rastreadas." }
        } finally { if(process.isAlive) process.destroyForcibly() }
    }
    @Composable private fun Editor() {
        val scope=rememberCoroutineScope()
        var directory by remember { mutableStateOf(root) }
        var entries by remember { mutableStateOf<List<File>>(emptyList()) }
        var tabs by remember { mutableStateOf<List<Tab>>(emptyList()) }
        var active by remember { mutableStateOf<File?>(null) }
        var busy by remember { mutableStateOf(true) }
        var recovered by remember { mutableStateOf(false) }
        LaunchedEffect(root) {
            try {
                tabs=withContext(Dispatchers.IO){loadDrafts()}
                active=tabs.firstOrNull()?.file
                recovered=tabs.isNotEmpty()
            } catch(e:CancellationException){throw e}
            catch(e:Exception){warning=true}
            finally {busy=false}
        }
        var report by remember { mutableStateOf("") }
        var editing by remember { mutableStateOf(false) }
        var quit by remember { mutableStateOf(false) }
        var revisions by remember { mutableStateOf<List<File>>(emptyList()) }
        var review by remember { mutableStateOf<TextReview?>(null) }
        var finding by remember { mutableStateOf(false) }
        val tab=tabs.firstOrNull { it.file==active }
        fun replace(t:Tab) {
            tabs=tabs.map { if(it.file==t.file) t else it }
            recovered=false
            checkpoint(tabs,if(t.draft==t.base)0 else 300)
        }
        fun perform(action:suspend ()->Unit) {
            if(busy) return
            busy=true; report=""
            scope.launch { try { action() } catch(e:CancellationException){ throw e }
                catch(e:DiskChanged) {
                    if(tab!=null)replace(tab.copy(conflict=true))
                    review=null
                }
                catch(e:Exception){ report=e.message ?: "Operação indisponível" } finally {busy=false} }
        }
        fun select(file:File?) { active=file;editing=false;report="";revisions=emptyList();review=null;finding=false }
        fun back(){
            if(busy)return
            when {
                report.isNotEmpty()->report=""
                review!=null -> review=null
                finding -> finding=false
                revisions.isNotEmpty()->revisions=emptyList()
                active!=null->select(null)
                directory!=root->directory=directory.parentFile ?: root
                tabs.any { it.base!=it.draft }->quit=true
                else->finish()
            }
        }
        BackHandler { back() }
        LaunchedEffect(directory,active) {
            if(active==null) entries=withContext(Dispatchers.IO) {
                runCatching { checked(directory).listFiles().orEmpty().filter {
                    it.name != ".git" && !Files.isSymbolicLink(it.toPath()) && !it.name.startsWith("oc-chat-")
                }.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() }).take(2000) }.getOrDefault(emptyList())
            }
        }
        if(quit) OpenCodeAlertDialog(onDismissRequest={quit=false},title={Text("Descartar alterações não salvas?")},
            confirmButton={TextButton({
                quit=false
                perform {
                    latest=null
                    pending?.cancel(false)
                    if(::recovery.isInitialized) withContext(Dispatchers.IO) { writer.submit(Runnable { recovery.save(emptyList()) }).get() }
                    finish()
                }
            }){Text("Descartar")}},dismissButton={
                Column {
                    TextButton({quit=false}){Text("Continuar editando")}
                    TextButton({
                        quit=false
                        perform {
                            checkpoint(tabs,0)
                            withContext(Dispatchers.IO) { writer.submit(Runnable {}).get() }
                            if(!warning)finish()
                        }
                    },enabled=!warning){Text(stringResource(R.string.app_editor_keep))}
                }
            })
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(12.dp)) {
            Row { TextButton({back()}){Text("‹ Voltar")}
                TextButton({select(null)},enabled=!busy){Text("Arquivos")}
                TextButton({perform { report=withContext(Dispatchers.IO){git(false)} }},enabled=!busy){Text("Git")}
                TextButton({perform { report=withContext(Dispatchers.IO){git(true)} }},enabled=!busy){Text("Diff")} }
            Text((active?:directory).path,style=MaterialTheme.typography.bodySmall,maxLines=2)
            LazyRow { items(tabs,key={it.file.path}){ t -> TextButton({select(t.file)},enabled=!busy) {
                Text((if(t.base!=t.draft) "• " else "")+t.file.name)
            } } }
            if(warning) Text(stringResource(R.string.app_editor_unavailable),color=MaterialTheme.colorScheme.error)
            else if(recovered) Text(stringResource(R.string.app_editor_recovered),style=MaterialTheme.typography.bodySmall)
            if(tab?.conflict==true && report.isBlank()){
                Text(stringResource(R.string.app_editor_changed),color=MaterialTheme.colorScheme.error)
                TextButton({
                    perform {
                        val disk=withContext(Dispatchers.IO){read(tab.file)}
                        val comparison=withContext(Dispatchers.Default){TextReview.compare(disk,tab.draft)}
                        replace(tab.copy(base=disk,conflict=false))
                        review=if(disk==tab.draft)null else comparison
                        editing=false
                    }
                },enabled=!busy){Text(stringResource(R.string.app_editor_compare))}
            }
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            when {
                report.isNotBlank()->SelectionContainer { Text(report,Modifier.verticalScroll(rememberScrollState()),fontFamily=FontFamily.Monospace) }
                tab==null->LazyColumn(Modifier.weight(1f)) {
                    items(entries,key={it.path}) { file ->
                        Text((if(file.isDirectory) "▸  " else "    ")+file.name,Modifier.fillMaxWidth().clickable(enabled=!busy) {
                            if(file.isDirectory) directory=file else perform {
                                if(tabs.none { it.file==file }) {
                                    require(tabs.size<6) { "Feche uma das seis abas antes de abrir outra." }
                                    val text=withContext(Dispatchers.IO){ read(file) }
                                    tabs=tabs+Tab(file,text)
                                }
                                select(file)
                            }
                        }.padding(14.dp),fontFamily=FontFamily.Monospace)
                    }
                }
                review!=null -> {
                    val patch=requireNotNull(review)
                    var chosen by remember(patch) { mutableStateOf(patch.changes.indices.toSet()) }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({review=null}, enabled=!busy){Text("Voltar")}
                        TextButton({chosen=if(chosen.isEmpty())patch.changes.indices.toSet() else emptySet()},enabled=!busy){
                            Text(if(chosen.isEmpty())"Todas" else "Limpar")
                        }
                        TextButton({
                            val selection=chosen
                            perform {
                                val next=withContext(Dispatchers.IO) {
                                    val revised=patch.apply(selection)
                                    save(tab.copy(draft=revised))
                                    revised
                                }
                                replace(tab.copy(base=next))
                                review=null
                                if(tab.file.name.equals("AGENTS.md",true)) dependency(LocalEngineClient).reload()
                            }
                        },enabled=!busy && chosen.isNotEmpty()){Text("Salvar "+chosen.size+" de "+patch.changes.size)}
                    }
                    Text("Os trechos desmarcados ficam no rascunho.",style=MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.weight(1f)) {
                        items(patch.changes.size) { idx ->
                            val change=patch.changes[idx]
                            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(checked=idx in chosen,enabled=!busy,onCheckedChange={ chosen=if(it)chosen+idx else chosen-idx })
                                Text("Trecho "+(idx+1)+"   −"+change.removed+"  +"+change.added)
                            }
                            val value=remember(patch,idx){ patch.patch(idx) }
                            SelectionContainer {
                                Text(value.take(8192)+if(value.length>8192)"\n… prévia parcial" else "",
                                    modifier=Modifier.horizontalScroll(rememberScrollState()),fontFamily=FontFamily.Monospace)
                            }
                        }
                    }
                }
                else -> {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({editing=!editing},enabled=!busy){Text(if(editing)"Visualizar" else "Editar")}
                        TextButton({perform {
                            withContext(Dispatchers.IO){save(tab)}
                            replace(tab.copy(base=tab.draft)); editing=false
                            if(tab.file.name.equals("AGENTS.md",true)) dependency(LocalEngineClient).reload()
                        }},enabled=!busy && !tab.conflict && tab.base!=tab.draft){Text("Salvar")}
                        TextButton({perform {
                            review=withContext(Dispatchers.Default) { TextReview.compare(tab.base,tab.draft) }
                            revisions=emptyList();finding=false
                        }},enabled=!busy && !tab.conflict && tab.base!=tab.draft){Text("Revisar trechos")}
                        TextButton({finding=!finding;revisions=emptyList()},enabled=!busy){Text(if(finding)"Ocultar busca" else "Buscar")}
                        TextButton({
                            if(tab.conflict) {
                                tabs=tabs-tab
                                checkpoint(tabs,0)
                                select(null)
                            }else replace(tab.copy(draft=tab.base))
                        },enabled=!busy && tab.base!=tab.draft){Text("Desfazer")}
                        TextButton({perform {
                            finding=false
                            revisions=withContext(Dispatchers.IO){history(tab.file).listFiles().orEmpty().sortedByDescending { it.lastModified() }}
                            if(revisions.isEmpty()) report="Nenhuma versão anterior neste editor."
                        }},enabled=!busy){Text("Histórico")}
                        TextButton({tabs=tabs-tab;select(null)},enabled=!busy && tab.base==tab.draft){Text("Fechar aba")}
                    }
                    if(finding) key(tab.file) {
                        var needle by remember { mutableStateOf("") }
                        var replacement by remember { mutableStateOf("") }
                        val hits=remember(needle,tab.draft) {
                            if(needle.isEmpty())0 else {
                                var pos=0
                                var total=0
                                while(pos<tab.draft.length) {
                                    val next=tab.draft.indexOf(needle,pos)
                                    if(next<0)break
                                    total++
                                    pos=next+needle.length
                                }
                                total
                            }
                        }
                        OutlinedTextField(needle,{needle=it.take(512)},singleLine=true,label={Text("Buscar · "+hits)},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(replacement,{replacement=it.take(1024)},singleLine=true,label={Text("Substituir por")},modifier=Modifier.fillMaxWidth())
                        val fits=tab.draft.length+hits.toLong()*(replacement.length-needle.length)<=cap
                        TextButton({
                            val value=tab.draft.replace(needle,replacement)
                            replace(tab.copy(draft=value));finding=false;editing=false
                        },enabled=!busy && hits>0 && fits && replacement!=needle){
                            Text(if(fits)"Substituir no rascunho" else "Resultado acima do limite")
                        }
                    }
                    if(revisions.isNotEmpty()) LazyColumn(Modifier.weight(1f)) {
                        items(revisions) { version ->
                            TextButton({ perform {
                                val old=withContext(Dispatchers.IO){version.readText()}
                                replace(tab.copy(draft=old));revisions=emptyList();editing=false
                            } },enabled=!busy){Text("Prévia · "+java.util.Date(version.lastModified()).toString())}
                        }
                    } else if(editing) OutlinedTextField(value=tab.draft,onValueChange={ if(it.length<=cap) replace(tab.copy(draft=it)) },
                        enabled=!busy,modifier=Modifier.weight(1f).fillMaxWidth(),textStyle=MaterialTheme.typography.bodySmall.copy(fontFamily=FontFamily.Monospace))
                    else {
                        val colors=SyntaxHighlighter.Palette.current
                        val code=remember(tab.draft,tab.file,colors){SyntaxHighlighter.highlight(tab.draft,tab.file.extension,colors,32768)}
                        SelectionContainer(Modifier.weight(1f)) { Text(code,Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()),fontFamily=FontFamily.Monospace) }
                    }
                }
            }
        }
    }
}
