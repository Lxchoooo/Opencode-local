package ai.opencode.feature.media

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.server.model.AgentFileReference
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Save a copy through Android's picker. Reuse the viewer's authenticated loader and validators. */
internal object AgentFileExport {
    suspend fun save(file: AgentFileReference, source: MediaDragContext, uri: Uri) = withContext(Dispatchers.IO) {
        val server = requireNotNull(source.server)
        val original = requireNotNull(AgentFileLoader.original(server, file, source.directory))
        val app = dependency(AppContext)
        val cache = AgentFileLoader.cacheURL(server, original.cacheKey, file.name, app.cacheDir)
        val local = AgentFileLoader.download(original.request, cache, server) { _, _ -> }
        local.inputStream().use { input ->
            requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { output -> input.copyTo(output) }
        }
    }
}

@Composable
internal fun FileSaveButton(file: AgentFileReference, source: MediaDragContext) {
    val app = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    var busy by remember(file, source) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(file.mime)) { uri ->
        if (uri != null) owner.lifecycleScope.launch {
            busy = true
            val notice = try {
                AgentFileExport.save(file, source, uri)
                R.string.media_export_done
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                R.string.media_export_error
            } finally {
                busy = false
            }
            Toast.makeText(app, notice, Toast.LENGTH_SHORT).show()
        }
    }
    IconButton(enabled = !busy && source.server != null, onClick = {
        try { picker.launch(file.name) }
        catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(app, R.string.media_export_error, Toast.LENGTH_SHORT).show()
        }
    }) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = OpenCodeTheme.colors.text)
        else OpenCodeIcon("square.and.arrow.down", stringResource(R.string.media_export_file, file.name),
            size = 22.dp, tint = OpenCodeTheme.colors.text)
    }
}
