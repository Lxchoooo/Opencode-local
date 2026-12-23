package ai.opencode.feature.drawer

import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.SFSymbol
import ai.opencode.feature.session.SessionTools
import ai.opencode.server.model.OpenCodeSession
import ai.opencode.server.project.ProjectVault
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.*
import java.io.File

private val chalk=Color(0xFFF2F2F2)
private val gray=Color(0xFFA5A5A5)
private val line=Color(0xFF292929)
private val cell=Color(0xFF111111)

@Composable
private fun HubRow(icon:SFSymbol,title:String,detail:String="",end:SFSymbol=SFSymbol.ChevronRight,action:()->Unit) {
    Row(Modifier.fillMaxWidth().background(cell,RoundedCornerShape(14.dp)).clickable(onClick=action)
        .heightIn(min=58.dp).padding(horizontal=15.dp,vertical=12.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)){
        OpenCodeIcon(icon,null,size=20.dp,tint=chalk)
        Column(Modifier.weight(1f)) {
            Text(title,color=chalk,fontWeight=FontWeight.Medium,fontSize=15.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(detail.isNotBlank()) Text(detail,color=gray,fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        OpenCodeIcon(end,null,size=16.dp,tint=gray)
    }
}

@Composable private fun HubField(value:String,hint:String,multi:Boolean=false,set:(String)->Unit) {
    OutlinedTextField(value=value,onValueChange=set,singleLine=!multi,minLines=if(multi) 6 else 1,
        maxLines=if(multi) 16 else 1,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(13.dp),
        placeholder={Text(hint,color=gray)},colors=OutlinedTextFieldDefaults.colors(
            focusedTextColor=chalk,unfocusedTextColor=chalk,cursorColor=chalk,focusedBorderColor=gray,unfocusedBorderColor=line))
}

private data class HubEdit(val kind:String,val name:String="", val text:String="",val enabled:Boolean=false)

@Composable
internal fun ProjectHub(
    local:SessionTools.Local, sessions:List<OpenCodeSession>, initial:String?,
    dismiss:()->Unit, choose:(ProjectVault.Entry?)->Unit, start:(ProjectVault.Entry)->Unit,
    open:(ProjectVault.Entry,String)->Unit
) {
    val vault=local.vault ?: return
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var selected by remember { mutableStateOf(initial) }
    var tab by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf<HubEdit?>(null) }
    var confirm by remember { mutableStateOf<HubEdit?>(null) }
    var entries by remember { mutableStateOf<List<ProjectVault.Entry>>(emptyList()) }
    var detail by remember { mutableStateOf<ProjectVault.Snapshot?>(null) }
    var owners by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val chats=remember(sessions){ sessions.filter { it.parentID==null && !it.isArchived }.sortedByDescending { it.updatedAt } }
    val dirs=remember(chats){chats.map { it.directory }.distinct()}
    LaunchedEffect(dirs,revision) {
        try { owners=withContext(Dispatchers.IO){dirs.associateWith { vault.member(it) }} }
        catch(e:CancellationException){throw e}
        catch(_:Exception){message="Não foi possível conferir as pastas."}
    }
    LaunchedEffect(selected,revision){
        val id=selected
        try {
            val pair=withContext(Dispatchers.IO){
                local.folders().map { vault.entry(File(it.directory).name) }.sortedBy { it.name.lowercase() } to id?.let { vault.snapshot(it) }
            }
            entries=pair.first
            detail=pair.second
        }catch(e:CancellationException){throw e}
        catch(_:Exception){message="Projeto indisponível. Confira a pasta e as permissões."}
    }
    fun runTask(task:()->String,after:()->Unit={}) {
        if(busy)return
        busy=true
        message=""
        scope.launch {
            try {
                message=withContext(Dispatchers.IO){ task() }
                after()
                edit=null;confirm=null;revision++
            }catch(e:CancellationException){throw e}
            catch(e:Exception){message=e.message?.take(170) ?: "Operação interrompida"}
            finally{busy=false}
        }
    }
    fun back(){
        if(busy)return
        message=""
        when {
            confirm!=null -> confirm=null
            edit!=null -> edit=null
            selected!=null -> {selected=null;tab=0;search="";detail=null}
            else -> dismiss()
        }
    }
    val filePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val id=selected
        if(uri!=null && id!=null)runTask({
            val resolver=ctx.contentResolver
            val name=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                if(it.moveToFirst()) it.getString(0) else null
            } ?: error("Arquivo sem nome.")
            checkNotNull(resolver.openInputStream(uri)).use { vault.add(id,name,it) }
            "Arquivo incluído. Para chats antigos, use Sincronizar."
        })
    }
    val folderPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){uri->
        val id=selected
        if(uri!=null && id!=null) runTask({local.setOutput(id,uri);"Pasta definida para novos chats."})
    }
    val snap=detail?.takeIf { it.project.id==selected }
    val current=snap?.project
    val editor=edit
    val pending=confirm
    val visible=chats.filter { owners[it.directory]==selected && it.title.contains(search,true) }
    val title=when {
        pending!=null -> "Confirmar remoção"
        editor!=null -> editor.kind
        selected==null -> "Projetos"
        else -> current?.name ?: "Projeto"
    }
    Dialog(onDismissRequest={back()},properties=DialogProperties(usePlatformDefaultWidth=false,
        dismissOnClickOutside=false,securePolicy=SecureFlagPolicy.SecureOn)){
        Surface(modifier=Modifier.fillMaxSize(),color=Color.Black,contentColor=chalk){
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal=16.dp)){
                Row(Modifier.fillMaxWidth().heightIn(min=60.dp),verticalAlignment=Alignment.CenterVertically){
                    IconButton(onClick={back()},enabled=!busy){
                        OpenCodeIcon(if(selected==null && editor==null)SFSymbol.Xmark else SFSymbol.ChevronLeft,"Voltar",size=21.dp)
                    }
                    Text(title,Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(current!=null && editor==null && pending==null)
                        IconButton(onClick={edit=HubEdit("Renomear",current.name)},enabled=!busy){OpenCodeIcon(SFSymbol.Pencil,"Renomear")}
                }
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth(),color=chalk,trackColor=line)
                if(message.isNotBlank()) Text(message,color=chalk,fontSize=13.sp,modifier=Modifier.padding(vertical=10.dp))
                if(busy && editor==null && pending==null) { Box(Modifier.weight(1f)) }
                else if(pending!=null && current!=null) {
                    Text("Remover “"+pending.name+"” do projeto? As cópias já entregues às conversas permanecem.",color=gray)
                    Row {
                        TextButton(onClick={confirm=null}){Text("Cancelar",color=chalk)}
                        TextButton(onClick={runTask({
                            if(pending.kind=="Skill")vault.removeSkill(current.id,pending.name) else vault.remove(current.id,pending.name)
                            "Removido."
                        })}){Text("Remover",color=Color(0xFFFF8080))}
                    }
                } else if(editor!=null) key(editor) {
                    var name by remember { mutableStateOf(editor.name) }
                    var body by remember { mutableStateOf(editor.text) }
                    var enabled by remember { mutableStateOf(editor.enabled) }
                    val skill=editor.kind=="Skill"
                    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        if(editor.kind=="Novo projeto" || editor.kind=="Renomear" || (skill && editor.name.isBlank()))
                            HubField(name,if(skill)"Ex. revisar-apk" else "Nome do projeto"){name=it}
                        if(skill || editor.kind=="Instruções" || editor.kind=="Memória"){
                            Text(if(skill)"Descreva quando usar esta skill e quais passos seguir. Só as skills ativas entram no contexto."
                                else if(editor.kind=="Memória")"Decisões e referências para as próximas mensagens deste projeto."
                                else "Regras para todos os chats do projeto. Evite incluir credenciais.",color=gray)
                            HubField(body,if(skill)"Conteúdo de SKILL.md" else "Escreva aqui…",true){body=it}
                        }
                        if(skill) Row(verticalAlignment=Alignment.CenterVertically){
                            Text("Ativar neste projeto",Modifier.weight(1f))
                            Switch(checked=enabled,onCheckedChange={enabled=it})
                        }
                        HubRow(SFSymbol.Checkmark,"Salvar"){
                            val nextName=name;val nextBody=body;val toggle=enabled
                            var target=selected
                            runTask({
                                when(editor.kind){
                                    "Novo projeto" -> target=vault.create(nextName).id
                                    "Renomear" -> vault.rename(requireNotNull(target),nextName)
                                    "Skill" -> vault.saveSkill(requireNotNull(target),nextName,nextBody,toggle,editor.name.isEmpty())
                                    else -> vault.saveText(requireNotNull(target),editor.kind=="Memória",nextBody,editor.text)
                                }
                                "Salvo."
                            },{selected=target})
                        }
                        if(skill && editor.name.isNotBlank()) TextButton(onClick={confirm=editor}){Text("Remover skill",color=Color(0xFFFF8080))}
                    }
                } else if(selected==null) {
                    LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(vertical=8.dp)){
                        item { HubRow(SFSymbol.FolderBadgePlus,"Novo projeto","Instruções, arquivos e skills",SFSymbol.Plus){ edit=HubEdit("Novo projeto") } }
                        item { HubRow(SFSymbol.TextBubble,"Todas as conversas"){choose(null)} }
                        item { HubField(search,"Buscar projeto"){search=it} }
                        items(entries.filter { it.name.contains(search,true) },key={it.id}) { project ->
                            val total=chats.count { owners[it.directory]==project.id }
                            HubRow(SFSymbol.Folder,project.name,if(total==1)"1 conversa" else "$total conversas"){
                                search="";message="";selected=project.id
                            }
                        }
                    }
                } else if(current!=null && snap!=null) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                        listOf("Chats","Arquivos","Instruções","Skills").forEachIndexed { index,label ->
                            Text(label,color=if(index==tab)Color.Black else chalk,fontSize=14.sp,fontWeight=FontWeight.Medium,
                                modifier=Modifier.background(if(index==tab)chalk else cell,RoundedCornerShape(12.dp))
                                    .clickable { tab=index;message="";search="" }.padding(horizontal=15.dp,vertical=13.dp))
                        }
                    }
                    key(tab,current.id) {
                        LazyColumn(verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(vertical=8.dp)) {
                            when(tab){
                                0 -> {
                                    item {HubRow(SFSymbol.SquareAndPencil,"Novo chat",current.name){start(current)}}
                                    item {HubRow(SFSymbol.TextBubble,"Filtrar a aba lateral","Mostrar apenas este projeto"){choose(current)}}
                                    item {HubField(search,"Buscar nesta lista"){search=it}}
                                    if(visible.isEmpty())item {Text("Nenhuma conversa nesta lista.",color=gray)}
                                    items(visible,key={it.id}) { chat ->
                                        HubRow(SFSymbol.TextBubble,chat.title){open(current,chat.id)}
                                    }
                                }
                                1 -> {
                                    item {HubRow(SFSymbol.Folder,"Pasta para novos chats",snap.output.ifEmpty{"Armazenamento privado"}){folderPicker.launch(null)}}
                                    if(snap.output.isNotEmpty())item { TextButton(onClick={runTask({local.setOutput(current.id,null);"Pasta privada selecionada."})}){Text("Usar pasta privada",color=chalk)} }
                                    item {HubRow(SFSymbol.Plus,"Adicionar arquivo","Cada chat recebe sua própria cópia."){filePicker.launch(arrayOf("*/*"))}}
                                    item {Text("Cada conversa usa uma subpasta. Para incluir arquivos novos em conversas anteriores, abra a pasta no chat e toque em Sincronizar.",color=gray,fontSize=13.sp)}
                                    items(snap.files,key={it.path}) { file ->
                                        HubRow(SFSymbol.DocOnDoc,file.name,""+((file.length()+1023)/1024)+" KiB",SFSymbol.Trash){confirm=HubEdit("Arquivo",file.name)}
                                    }
                                }
                                2 -> {
                                    item {HubRow(SFSymbol.Pencil,"Instruções",snap.instructions.ifBlank{"Definir regras em AGENTS.md"}){edit=HubEdit("Instruções",text=snap.instructions)}}
                                    item {HubRow(SFSymbol.DocOnDoc,"Memória",snap.notes.ifBlank{"Registrar decisões e próximos passos"}){edit=HubEdit("Memória",text=snap.notes)}}
                                    item {Text("As mudanças valem a partir da próxima chamada ao modelo. Só o conteúdo salvo aqui é compartilhado com todos os chats do projeto.",color=gray,fontSize=13.sp)}
                                }
                                3 -> {
                                    item {HubRow(SFSymbol.Plus,"Criar skill","Instruções reutilizáveis em Markdown"){edit=HubEdit("Skill")}}
                                    items(snap.skills,key={it.name}) { item ->
                                        HubRow(if(item.enabled)SFSymbol.CheckmarkCircleFill else SFSymbol.Circle,item.name,
                                            if(item.enabled)"Ativa" else "Desativada",SFSymbol.Pencil){edit=HubEdit("Skill",item.name,item.body,item.enabled)}
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
