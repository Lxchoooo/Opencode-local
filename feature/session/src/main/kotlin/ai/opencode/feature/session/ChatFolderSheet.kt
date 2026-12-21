package ai.opencode.feature.session

import ai.opencode.core.dependencies.dependency
import ai.opencode.core.store.StoreOf
import ai.opencode.core.store.observe
import ai.opencode.core.ui.*
import ai.opencode.feature.composer.ChatActions
import ai.opencode.feature.composer.ChatActionRow
import ai.opencode.feature.session.SessionFeature.Action
import ai.opencode.feature.session.SessionFeature.State
import ai.opencode.server.OpenCodeClient
import ai.opencode.server.model.OpenCodeProject
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.*

@Composable
internal fun ChatFolderSheet(store: StoreOf<State,Action>, local: SessionTools.Local, dismiss: () -> Unit) {
    val session by store.observe { it.session }
    val draft by store.observe { it.draftProject }
    val running by store.observe { it.isBusy || it.hasPendingRequests }
    val scope = rememberCoroutineScope()
    val server = store.state.server
    val client = remember { dependency(OpenCodeClient) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<OpenCodeProject>>(emptyList()) }
    suspend fun refresh() {
        entries = withContext(Dispatchers.IO) { local.folders() }
    }
    LaunchedEffect(Unit) {
        try { refresh() } catch (e: Exception) { failure = R.string.session_plus_error }
    }
    fun select(project: OpenCodeProject?, tree: Uri?) {
        if (busy || running || !local.accepts(server)) return
        val id = session?.id
        busy = true
        failure = 0
        scope.launch {
            try {
                val target = project ?: withContext(Dispatchers.IO) { local.importFolder(requireNotNull(tree)) }
                check(store.state.session?.id == id && !store.state.isBusy && !store.state.hasPendingRequests)
                if (id == null) {
                    check(store.state.canChooseProject)
                    store.send(Action.DraftProjectTapped(target))
                } else if (session?.directory != target.directory) {
                    try { client.moveSession(server, id, target.directory) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failure = R.string.session_plus_unavailable; refresh(); return@launch }
                    store.send(Action.SessionMoved(id, target.directory))
                }
                dismiss()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure = R.string.session_plus_error }
            finally { busy = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) select(null, uri)
    }
    ChatActions(stringResource(R.string.session_plus_folder), { if (!busy) dismiss() },
        caption = stringResource(R.string.session_plus_hint)) {
        if (failure != 0) Text(stringResource(failure), color = OpenCodeTheme.colors.destructive)
        when {
            running -> Text(stringResource(R.string.session_plus_busy))
            busy -> LinearProgressIndicator()
            else -> {
                ChatActionRow(stringResource(R.string.session_plus_import), SFSymbol.FolderBadgePlus) { picker.launch(null) }
                HorizontalDivider(color = OpenCodeTheme.colors.border)
                for (project in entries) ChatActionRow(project.name, SFSymbol.Folder,
                    chosen = project.directory == (session?.directory ?: draft?.directory)) { select(project, null) }
            }
        }
    }
}

@Composable
internal fun KeepBrowserForTask(store: StoreOf<State,Action>) {
    val working by store.observe { it.isBusy || it.hasPendingRequests }
    val local = SessionTools.local
    LaunchedEffect(working, local) {
        if (working && local != null && local.accepts(store.state.server)) {
            while (isActive) {
                withContext(Dispatchers.IO) { local.browserHeartbeat() }
                delay(30_000)
            }
        }
    }
}
