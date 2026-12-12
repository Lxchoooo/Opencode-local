package ai.opencode.feature.session

import ai.opencode.core.sharing.*
import ai.opencode.core.dependencies.dependency
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.observe
import ai.opencode.core.ui.*
import ai.opencode.feature.composer.ComposerAutocompleteAction
import ai.opencode.feature.session.SessionFeature.Action
import ai.opencode.feature.session.SessionFeature.State
import ai.opencode.feature.transcript.list.TranscriptJump
import ai.opencode.server.OpenCodeClient
import ai.opencode.server.OpenCodeServer
import ai.opencode.server.model.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.security.MessageDigest
import java.util.UUID

internal object ChatWorkspace {
    fun outline(family: Map<String,String?>, local: Map<String,String>): List<Pair<String,Int>> {
        val parents = family.toMutableMap()
        val byParent = local.keys.groupBy { local[it] }
        val queue = ArrayDeque(family.keys)
        // Include only branches connected to the currently loaded family.
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            val parent = parents[id] ?: local[id]
            if (parent != null && parent != id && local[id] == parent) {
                parents[id] = parent
                if (parent !in parents) {
                    parents[parent] = null
                    queue.addLast(parent)
                }
            }
            for (child in byParent[id].orEmpty()) {
                if (child !in parents) {
                    parents[child] = id
                    queue.addLast(child)
                }
            }
        }
        val children = parents.keys.groupBy { parents[it] }
        val result = mutableListOf<Pair<String,Int>>()
        val stack = ArrayDeque<Pair<String,Int>>()
        val seen = hashSetOf<String>()
        // Second pass covers cycles without recursion or duplicate rows.
        for (root in parents.keys.filter { parents[it] !in parents } + parents.keys) {
            if (root in seen) continue
            stack.addLast(root to 0)
            while (stack.isNotEmpty()) {
                val (id, depth) = stack.removeLast()
                if (!seen.add(id)) continue
                result.add(id to depth)
                children[id].orEmpty().asReversed().forEach { stack.addLast(it to depth + 1) }
            }
        }
        return result
    }

    val branches = SharedKey.fileStorage<Map<String,List<String>>>(FileDirectory.Documents,"chat-branches-v1.json",emptyMap())
    val marks = SharedKey.fileStorage<Map<String,Int>>(FileDirectory.Documents,"chat-marks-v1.json",emptyMap())
    val prompts = SharedKey.fileStorage<Map<String,List<String>>>(FileDirectory.Documents,"chat-prompts-v1.json",emptyMap())
    val notes = SharedKey.fileStorage<Map<String,String>>(FileDirectory.Documents,"project-notes-v1.json",emptyMap())
    val enabled = SharedKey.fileStorage<Set<String>>(FileDirectory.Documents,"project-context-v1.json",emptySet())
    val exclude = SharedKey.fileStorage<Set<String>>(FileDirectory.Documents,"session-exclusions-v1.json",emptySet())

    fun key(vararg parts: String): String = MessageDigest.getInstance("SHA-256")
        .digest(parts.joinToString("") { "${it.length}:$it" }.toByteArray()).joinToString("") { "%02x".format(it) }

    private val inlineTerm = Regex("""`([\p{L}][\p{L}\p{N}._-]{1,47})`""")
    fun terms(body:String):List<String> = inlineTerm.findAll(body.take(4096)).map { it.groupValues[1] }.distinct().take(4).toList()

    fun select(text: String, query: String): String {
        val words = Regex("[\\p{L}\\p{N}]{3,}")
        val terms = words.findAll(query.take(2048).lowercase()).map { it.value }.take(64).toSet()
        return text.take(8192).lineSequence().filter { it.isNotBlank() }.take(128)
            .sortedByDescending { line -> words.findAll(line.lowercase()).count { it.value in terms } }
            .take(8).joinToString("\n").take(1536)
    }

    suspend fun context(server: OpenCodeServer, id: String, query: String, client: OpenCodeClient): String {
        val enabledProjects = shared(enabled)
        if (enabledProjects.value.isEmpty()) return ""
        val exclusion = key(server.persistenceID,id)
        if (exclusion in shared(exclude).value) return ""
        val session = client.getSession(server,id)
        if (session.id != id || session.directory.isBlank()) return ""
        val project = key(server.persistenceID, session.directory)
        if (project !in enabledProjects.value || exclusion in shared(exclude).value) return ""
        val text = shared(notes).value[project] ?: return ""
        val value = select(text,query)
        return if (value.isBlank()) "" else "\n\n[Project notes provided by user]\n$value"
    }
}

private fun OpenCodeTranscriptItem.prose(): String? = when(this) {
    is OpenCodeTranscriptItem.UserText -> text
    is OpenCodeTranscriptItem.AssistantMarkdown -> if (inProgress) null else text
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatWorkspaceSheet(store: StoreOf<State,Action>, close: () -> Unit) {
    val state by store.observe { it }
    val session = state.session ?: return
    val server = state.server.persistenceID
    val project = remember(server,session.directory) { ChatWorkspace.key(server,session.directory) }
    val chat = remember(server,session.id) { ChatWorkspace.key(server,session.id) }
    val scope = rememberCoroutineScope()
    val links = remember { shared(ChatWorkspace.branches) }
    var creating by remember(chat) { mutableStateOf(false) }
    var problem by remember(chat) { mutableStateOf(false) }
    var passage by remember(chat) { mutableStateOf<Pair<String,String>?>(null) }
    passage?.let { (source,excerpt) ->
        AlertDialog(onDismissRequest = { if (!creating) passage = null },
            title = { Text(stringResource(R.string.lab_branch)) },
            text = {
                Column {
                    OpenCodeTextField(excerpt,{passage = source to it.take(4096)},label = stringResource(R.string.lab_excerpt),
                        modifier=Modifier.fillMaxWidth().heightIn(max=220.dp))
                    if (creating) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (problem) Text(stringResource(R.string.lab_problem))
                }
            },
            confirmButton = {
                TextButton(enabled = excerpt.isNotBlank() && !creating,onClick = {
                    creating = true
                    problem = false
                    val client = dependency(OpenCodeClient)
                    val expected = store.state.taskIdentity
                    scope.launch {
                        try {
                            val child = client.createSession(state.server,session.directory,null)
                            require(child.id != session.id && child.directory == session.directory)
                            val key = ChatWorkspace.key(server,child.id)
                            links.update { old -> old.entries.toList().takeLast(511).associate { it.toPair() } +
                                (key to listOf(chat,session.id,source,child.id,project)) }
                            if (expected == store.state.taskIdentity) {
                                val draft = "> " + excerpt.replace("\n","\n> ") + "\n\n"
                                store.send(Action.Delegate(SessionFeature.Delegate.OpenSubagent(child,draft)))
                                close()
                            }
                        } catch(e:CancellationException) { throw e }
                        catch(_:Exception) { problem = true }
                        finally { creating = false }
                    }
                }) { Text(stringResource(R.string.lab_create)) }
            },
            dismissButton = { TextButton(enabled=!creating,onClick={passage=null}) { Text(stringResource(R.string.lab_cancel)) } })
    }
    var page by remember(chat) { mutableIntStateOf(0) }
    var query by remember(chat,page) { mutableStateOf("") }
    val tabs = listOf(R.string.lab_search,R.string.lab_saved,R.string.lab_prompts,R.string.lab_family,R.string.lab_activity,R.string.lab_tasks,R.string.lab_usage,R.string.lab_memory,ai.opencode.feature.transcript.R.string.card_library,R.string.lab_access_scope)
    fun insert(value: String) {
        val latest = store.state
        if (latest.taskIdentity != state.taskIdentity || latest.isAnsweringRequest) return
        val draft = if (latest.draft.isBlank()) value else latest.draft + "\n" + value
        store.send(Action.Autocomplete(ComposerAutocompleteAction.TextEdited(draft, ComposerAutocompleteAction.CaretUpdate.Moved(draft.length))))
        close()
    }
    ModalBottomSheet(onDismissRequest = close, containerColor = OpenCodeTheme.colors.canvas,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.91f).imePadding().padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.lab_title), style = OpenCodeTextStyles.headline)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(tabs.size) { index ->
                    TextButton(onClick = { page = index }) {
                        Text(stringResource(tabs[index]),color = if (page == index) OpenCodeTheme.colors.text else OpenCodeTheme.colors.secondaryText)
                    }
                }
            }
            if (page <= 2) OpenCodeTextField(query, { query = it.take(256) }, label = stringResource(R.string.lab_search),
                singleLine = true, modifier = Modifier.fillMaxWidth())
            when (page) {
                0,1 -> {
                    var expandedID by remember(chat) { mutableStateOf<String?>(null) }
                    var readerID by remember(chat) { mutableStateOf<String?>(null) }
                    val selected = readerID?.let { id -> state.items.find { it.id == id } }
                    if (selected != null) ReaderControls(selected.id,selected.prose().orEmpty())
                    val marks = remember { shared(ChatWorkspace.marks) }
                    val flags by marks.flow.collectAsState()
                    val markedOnly = page == 1
                    val results by produceState<List<Pair<String,String>>>(emptyList(),query,state.items,flags,markedOnly,chat) {
                        delay(180)
                        value = withContext(Dispatchers.Default) {
                            state.items.asReversed().asSequence().mapNotNull { item ->
                                ensureActive()
                                val body = item.prose() ?: return@mapNotNull null
                                if (markedOnly && flags["$chat:${item.id}"] == null) return@mapNotNull null
                                val match = body.indexOf(query,ignoreCase=true)
                                if (match < 0) null else item.id to body.substring((match-80).coerceAtLeast(0), (match+512).coerceAtMost(body.length))
                            }.take(300).toList()
                        }
                    }
                    Text(stringResource(R.string.lab_results, results.size), style = OpenCodeTextStyles.footnote)
                    LazyColumn(Modifier.weight(1f)) {
                        items(results,key={ it.first }) { (id,body) ->
                            val key = "$chat:$id"
                            val flag = flags[key] ?: 0
                            val highlighted = remember(query,body) {
                                buildAnnotatedString {
                                    append(body)
                                    if (query.isNotEmpty()) {
                                        var start = body.indexOf(query,ignoreCase=true)
                                        while (start >= 0) {
                                            addStyle(SpanStyle(fontWeight=FontWeight.Bold, textDecoration=androidx.compose.ui.text.style.TextDecoration.Underline),start,start+query.length)
                                            start = body.indexOf(query,start+query.length,ignoreCase=true)
                                        }
                                    }
                                }
                            }
                            SelectionContainer { Text(highlighted, style = OpenCodeTextStyles.footnote, modifier = Modifier.padding(vertical = 10.dp)) }
                            LazyRow {
                                items(2) { index ->
                                    val bit = 1 shl index
                                    val active = flag and bit != 0
                                    TextButton(enabled = active || flag != 0 || flags.size < 2048, onClick = {
                                        marks.update { old ->
                                            val mask = (old[key] ?: 0) xor bit
                                            if (mask == 0) old-key else old+(key to mask)
                                        }
                                    }) { Text((if (active) "✓ " else "") + stringResource(if (index == 0) R.string.lab_pin else R.string.lab_favorite)) }
                                }
                                item { TextButton(onClick = { expandedID=if(expandedID==id) null else id }) { Text(stringResource(R.string.lab_explore)) } }
                                item { TextButton(onClick = { problem=false;passage=id to body }) { Text(stringResource(R.string.lab_branch)) } }
                                item { TextButton(onClick = { readerID = if (readerID == id) null else id }) { Text(stringResource(R.string.reader_title)) } }
                                item { TextButton(onClick = { TranscriptJump.request(server,session.id,id);close() }) { Text(stringResource(R.string.lab_jump)) } }
                                item { TextButton(onClick = { insert("> " + body.replace("\n","\n> ") + "\n") }) { Text(stringResource(R.string.lab_quote)) } }
                                item { TextButton(onClick = { store.send(Action.CopyTextTapped(body)) }) { Text(stringResource(ai.opencode.core.R.string.common_copy)) } }
                            }
                            if (expandedID==id) {
                                val row = state.items.firstOrNull { it.id==id } as? OpenCodeTranscriptItem.AssistantMarkdown
                                val message = id.substringBeforeLast("-text-",id)
                                val calls = state.items.filterIsInstance<OpenCodeTranscriptItem.Tool>().filter { it.call.messageID==message }
                                val facts = listOfNotNull(
                                    row?.recordedModel?.let { "${it.providerID}/${it.id}" },
                                    row?.recordedTokens?.let { "$it tokens" },
                                    row?.recordedDurationMs?.let { "$it ms" }
                                )
                                Text(facts.joinToString(" · ").ifEmpty { stringResource(R.string.lab_no_metrics) },style=OpenCodeTextStyles.footnote)
                                for (tool in calls.take(12)) {
                                    val input=tool.call.input.obj
                                    val file=(input?.get("filePath") ?: input?.get("path"))?.string?.take(256)
                                    Text(listOfNotNull(tool.call.name,tool.call.status.rawValue,file).joinToString(" · "),style=OpenCodeTextStyles.footnote)
                                }
                                val explain=stringResource(R.string.lab_explain)
                                val terms = remember(body) { ChatWorkspace.terms(body) }
                                LazyRow {
                                    items(terms) { term ->
                                        TextButton(onClick={ insert("$explain `$term`") }) { Text(term) }
                                    }
                                }
                                if (row!=null) {
                                    val summary=stringResource(R.string.lab_summarize)
                                    val verify=stringResource(R.string.lab_verify)
                                    val investigate=stringResource(R.string.lab_investigate)
                                    val hints = listOfNotNull(if(calls.any { it.call.error!=null }) investigate else null,
                                        if(row.text.length>400) summary else null,verify)
                                    LazyRow {
                                        items(hints) { hint ->
                                            TextButton(onClick={insert(hint+"\n> "+body.replace("\n","\n> "))}) { Text(hint) }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
                2 -> PromptLibrary(project,query,::insert)
                3 -> {
                    TextButton(onClick = { store.send(Action.FamilyRefreshRequested) }) { Text(stringResource(R.string.lab_refresh)) }
                    val family = (state.familySessions + session).distinctBy { it.id }
                    val tree = family.associateBy { it.id }
                    val branchMap by links.flow.collectAsState()
                    val local = remember(branchMap,project) {
                        branchMap.values.filter { it.size == 5 && it[4] == project && it[1] != it[3] }.associateBy { it[3] }
                    }
                    val outline = remember(family,local) {
                        ChatWorkspace.outline(family.associate { it.id to it.parentID }, local.mapValues { it.value[1] })
                    }
                    LazyColumn {
                        items(outline,key={ it.first }) { (id,depth) ->
                            val member = tree[id]
                            val source = local[id]?.takeIf { member?.parentID == null || member.parentID == it[1] }
                            TextButton(
                                modifier = Modifier.padding(start = (depth.coerceAtMost(6)*12).dp),
                                enabled = id != session.id,
                                onClick = {
                                    if (member != null) store.send(Action.FamilyPicked(id))
                                    else store.send(Action.Delegate(SessionFeature.Delegate.OpenSessionLink(id)))
                                    close()
                                }
                            ) {
                                val label = listOfNotNull(member?.title ?: id, source?.get(2)?.takeLast(12),
                                    member?.agent, member?.model?.id,
                                    if (id in state.activeFamilySessionIDs) stringResource(R.string.lab_running) else null)
                                Text((if (depth > 0) "↳ " else "") + label.joinToString(" · "))
                            }
                        }
                    }
                }
                4,5 -> {
                    val calls = remember(state.items) { state.items.asReversed().filterIsInstance<OpenCodeTranscriptItem.Tool>().distinctBy { it.call.callID }.take(256) }
                    if (page == 4) {
                        var cursor by remember(calls.size) { mutableIntStateOf(0) }
                        if (calls.size > 1) Slider(cursor.toFloat(), { cursor = Math.round(it) }, valueRange = 0f..calls.lastIndex.toFloat(),steps=calls.size-2)
                        LazyColumn {
                            items(calls.drop(cursor),key = { it.call.callID }) { row ->
                                val call = row.call
                                val error = call.error?.take(1024)
                                val elapsed = if (call.startedAt != null && call.completedAt != null)
                                    java.time.Duration.between(call.startedAt,call.completedAt).toMillis().takeIf { it >= 0 } else null
                                Text(listOfNotNull(call.name,call.status.rawValue,elapsed?.let { "$it ms" }).joinToString(" · "),style=OpenCodeTextStyles.headline)
                                Text(call.startedAt?.toString() ?: call.callID,style=OpenCodeTextStyles.footnote)
                                if (error != null) {
                                    SelectionContainer { Text(error) }
                                    val hint = when {
                                        error.contains("EACCES",true) || error.contains("Permission denied",true) -> R.string.lab_access
                                        error.contains("ENOENT",true) -> R.string.lab_missing
                                        error.contains("429") -> R.string.lab_limit
                                        else -> null
                                    }
                                    if (hint != null) Text(stringResource(hint),style=OpenCodeTextStyles.footnote)
                                    TextButton(onClick = { insert("> " + error.replace("\n","\n> ")) }) { Text(stringResource(R.string.lab_insert)) }
                                }
                                HorizontalDivider(Modifier.padding(vertical=10.dp))
                            }
                        }
                    } else {
                        val last = calls.firstOrNull { it.call.name.equals("todowrite",true) && it.call.status.rawValue == "completed" }
                        val todos = (last?.call?.input?.obj?.get("todos") as? OpenCodeJSONValue.Array)?.values.orEmpty()
                        if (todos.isEmpty()) Text(stringResource(R.string.lab_empty))
                        else {
                            val completed=todos.count { it.obj?.get("status")?.string=="completed" }
                            Text("$completed / ${todos.size}")
                            LinearProgressIndicator(progress={completed.toFloat()/todos.size},modifier=Modifier.fillMaxWidth())
                        }
                        LazyColumn { items(todos.take(200)) { todo ->
                            Text(listOfNotNull(todo.obj?.get("status")?.string,todo.obj?.get("content")?.string?.take(500)).joinToString(" · "),modifier=Modifier.padding(vertical=10.dp))
                        } }
                    }
                }
                6 -> {
                    val usage = state.contextUsage
                    val limit = SessionHeaderModel.from(state).contextLimit
                    SelectionContainer {
                        Text(listOfNotNull(session.title, session.agent, state.currentModel?.let { "${it.providerID}/${it.id}" },
                            usage?.let { stringResource(R.string.lab_tokens,it.tokens) },
                            limit?.let { stringResource(R.string.lab_window,it) },
                            if (usage != null && limit != null) stringResource(R.string.lab_remaining,(limit-usage.tokens).coerceAtLeast(0)) else null,
                            session.cost?.let { "USD $it" },stringResource(R.string.lab_unknown)).joinToString("\n\n"))
                    }
                }
                9 -> {
                    val requests=state.permissionRequests.filter { it.sessionID==session.id }
                    LazyColumn {
                        item {
                            Text(session.directory,style=OpenCodeTextStyles.headline)
                            Text(session.id,style=OpenCodeTextStyles.footnote)
                            Text(stringResource(R.string.lab_pending,requests.size),modifier=Modifier.padding(vertical=12.dp))
                        }
                        items(requests,key={it.id}) { request ->
                            Text(request.action,style=OpenCodeTextStyles.headline)
                            SelectionContainer { Text(request.resources.take(50).joinToString("\n") { it.take(256) }) }
                            request.filePreview?.let { (file,patch) ->
                                Text(file)
                                SelectionContainer { Text(patch.take(4096),style=OpenCodeTextStyles.footnote) }
                            }
                            HorizontalDivider(Modifier.padding(vertical=12.dp))
                        }
                    }
                }
                7 -> ProjectNotes(project,chat)
                8 -> ai.opencode.feature.transcript.markdown.ui.CardLibrary(server,session.directory,session.id,::insert) {
                    store.send(Action.CopyTextTapped(it))
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.PromptLibrary(project: String, query: String, insert: (String) -> Unit) {
    val store = remember { shared(ChatWorkspace.prompts) }
    val saved by store.flow.collectAsState()
    var id by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var global by remember { mutableStateOf(false) }
    fun load(key: String, data: List<String>) {
        id = key; title = data[1]; tags = data[2]; body = data[3]; global = data[0] == "*"
    }
    LazyColumn(Modifier.weight(1f)) {
        item {
            OpenCodeTextField(title,{ title = it.take(96) },label=stringResource(R.string.lab_name))
            OpenCodeTextField(tags,{ tags = it.take(128) },label=stringResource(R.string.lab_tags))
            OpenCodeTextField(body,{ body = it.take(8192) },label=stringResource(R.string.lab_content),maxLines=5)
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(global,{global=it});Text(stringResource(R.string.lab_global))
            }
            Row {
                TextButton(enabled=title.isNotBlank() && body.isNotBlank() && (id.isNotBlank() || saved.size < 128),onClick={
                    val key = id.ifBlank { UUID.randomUUID().toString() }
                    store.update { it + (key to listOf(if (global) "*" else project,title,tags,body)) }
                    load("",listOf(project,"","",""))
                }) { Text(stringResource(ai.opencode.core.R.string.common_save)) }
                TextButton(enabled=body.isNotBlank(),onClick={insert(body)}) { Text(stringResource(R.string.lab_insert)) }
                if (id.isNotBlank()) TextButton(onClick={store.update { it-id };load("",listOf(project,"","",""))}) { Text(stringResource(R.string.lab_delete)) }
            }
        }
        items(saved.entries.filter { (_,value) -> value.size == 4 && value[0] in setOf("*",project) && value.drop(1).any { it.contains(query,true) } }, key={it.key}) { (key,value) ->
            Text(value[1]+" · "+value[2])
            Row {
                TextButton(onClick={load(key,value)}) { Text(stringResource(ai.opencode.core.R.string.common_edit)) }
                TextButton(onClick={load("",value)}) { Text(stringResource(R.string.lab_duplicate)) }
                TextButton(onClick={insert(value[3])}) { Text(stringResource(R.string.lab_insert)) }
            }
        }
    }
}

@Composable
private fun ColumnScope.ProjectNotes(project: String, chat: String) {
    val notes = remember { shared(ChatWorkspace.notes) }
    val enabled = remember { shared(ChatWorkspace.enabled) }
    val exclude = remember { shared(ChatWorkspace.exclude) }
    val active by enabled.flow.collectAsState()
    val blocked by exclude.flow.collectAsState()
    var draft by remember(project) { mutableStateOf(notes.value[project].orEmpty()) }
    Text(stringResource(R.string.lab_warning),style=OpenCodeTextStyles.footnote)
    OpenCodeTextField(draft,{draft = it.take(8192)},modifier=Modifier.fillMaxWidth().weight(1f),label=stringResource(R.string.lab_memory))
    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Switch(project in active,{ on -> enabled.update { if (on) it+project else it-project } },enabled = project in active || active.size < 128)
        Text(stringResource(R.string.lab_enable))
    }
    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Switch(chat in blocked,{ on -> exclude.update { if (on) it+chat else it-chat } },enabled = chat in blocked || blocked.size < 2048)
        Text(stringResource(R.string.lab_exclude))
    }
    Row {
        TextButton(enabled = project in notes.value || notes.value.size < 128, onClick={notes.update { it + (project to draft) }}) { Text(stringResource(ai.opencode.core.R.string.common_save)) }
        TextButton(onClick={draft=notes.value[project].orEmpty()}) { Text(stringResource(R.string.lab_refresh)) }
        TextButton(onClick={enabled.update { it-project };notes.update { it-project };draft=""}) { Text(stringResource(R.string.lab_delete)) }
    }
}
