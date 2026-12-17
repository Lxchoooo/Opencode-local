package ai.opencode.app.local

import ai.opencode.app.R
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.ui.*
import ai.opencode.feature.settings.*
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.webkit.PermissionRequest
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.core.view.doOnPreDraw
import kotlinx.coroutines.launch

class LocalBrowserActivity : ComponentActivity() {
    private val runtime by lazy { dependency(LocalBrowserRuntime) }
    private var browser by mutableStateOf<WebView?>(null)
    private var launchError by mutableStateOf("")
    private var chooserInFlight: String? = null
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = chooserInFlight
        chooserInFlight = null
        if (id != null) lifecycleScope.launch {
            runCatching { runtime.manualUpload(id, uri) }.onFailure { launchError = it.message.orEmpty() }
        }
    }
    private var permissionInFlight by mutableStateOf<String?>(null)
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { values ->
        val id = permissionInFlight
        permissionInFlight = null
        if (id != null) runtime.permission(id, values.isNotEmpty() && values.values.all { it })
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        chooserInFlight = savedInstanceState?.getString("browser.chooserInFlight")
        enableEdgeToEdge(); super.onCreate(savedInstanceState)
        setContent { OpenCodeAppTheme { Content() } }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("browser.chooserInFlight", chooserInFlight)
        super.onSaveInstanceState(outState)
    }
    private fun attach() {
        runCatching { browser = runtime.attach(this) }.onFailure { launchError = it.message ?: "Android System WebView indisponível" }
        runtime.onPicker = { id, types ->
            if (chooserInFlight != null) false else {
                chooserInFlight = id
                runCatching { picker.launch(types) }.onFailure {
                    chooserInFlight = null
                    launchError = BrowserDiagnosticPrivacy.errorText(it.message)
                }.isSuccess
            }
        }
        runtime.onViewChanged = { browser = it }
        intent.dataString?.let { value -> runCatching { runtime.navigate(value) }.onFailure { launchError = it.message.orEmpty() } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); attach() }
    override fun onResume() {
        super.onResume()
        runtime.visibility(true)
        // Render controls first. Cold WebView initialization must not consume
        // Android's service startup deadline on slow devices.
        if (browser == null) window.decorView.doOnPreDraw { root ->
            root.post {
                if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(
                        androidx.lifecycle.Lifecycle.State.RESUMED) && browser == null) {
                    attach()
                    startService(Intent(this, LocalBrowserService::class.java))
                }
            }
        }
    }
    override fun onStop() { runtime.visibility(false); super.onStop() }
    override fun onDestroy() { runtime.detach(this); super.onDestroy() }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun Content() {
        val state by runtime.state.collectAsState()
        var address by remember { mutableStateOf(state.url) }
        var menu by remember { mutableStateOf(false) }
        var history by remember { mutableStateOf(false) }
        var tabs by remember { mutableStateOf(false) }
        LaunchedEffect(state.url) { address = state.url }
        MaterialTheme(typography = SettingsText.typography) {
            Scaffold(containerColor = OpenCodeTheme.colors.groupedCanvas, topBar = { TopAppBar(title = { Text(getString(R.string.local_browser_title), style = MaterialTheme.typography.titleMedium) }, navigationIcon = { OpenCodeTopBarBackButton(onClick = { finish() }) }, actions = { OpenCodeIconButton(SFSymbol.Ellipsis, contentDescription = getString(R.string.local_browser_options), onClick = { menu = true }, style = OpenCodeIconButtonStyle.Standard) }, colors = TopAppBarDefaults.topAppBarColors(containerColor = OpenCodeTheme.colors.groupedCanvas)) }) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OpenCodeTextField(value = address, onValueChange = { runtime.manual(true); address = it }, label = getString(R.string.local_browser_address), singleLine = true, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            runtime.manual(true)
                            val text = address.trim()
                            val url = if (text.contains(' ')) "https://www.google.com/search?q=" + java.net.URLEncoder.encode(text, "UTF-8") else if (!text.contains("://") && text != "about:blank") "https://$text" else text
                            runCatching { runtime.navigate(url) }.onFailure { launchError = it.message.orEmpty() }
                        }) { Text(getString(R.string.local_browser_go)) }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { runtime.manual(true); runtime.goBack() }) { Text(getString(R.string.local_browser_back)) }
                        TextButton(onClick = { runtime.manual(true); runtime.goForward() }) { Text(getString(R.string.local_browser_forward)) }
                        TextButton(onClick = { runtime.manual(true); runtime.reload(this@LocalBrowserActivity); browser = runtime.attach(this@LocalBrowserActivity) }) { Text(getString(R.string.local_reload)) }
                        TextButton(onClick = { tabs = true }) { Text(getString(R.string.local_browser_tabs, state.tabs.size)) }
                    }
                    SettingsButtonRow(title = getString(if (state.manual) R.string.local_browser_agent_control else R.string.local_browser_manual_control), onClick = { runtime.manual(!state.manual) })
                    if (state.progress < 100) LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    if (launchError.isNotEmpty() || state.notice.isNotEmpty()) Text(launchError.ifEmpty { state.notice }, style = SettingsText.summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    browser?.let { view -> key(view) { AndroidView(factory = { (view.parent as? android.view.ViewGroup)?.removeView(view); view }, modifier = Modifier.fillMaxWidth().weight(1f)) } }
                }
            }
        }
        if (menu) OpenCodeAlertDialog(onDismissRequest = { menu = false }, title = { Text(getString(R.string.local_browser_options)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(state.url, style = SettingsText.summary)
                SettingsToggleRow(title = getString(R.string.local_browser_scripts), checked = state.scriptAllowed, onCheckedChange = { runtime.allowScripts(it) })
                SettingsButtonRow(title = getString(R.string.local_browser_history), onClick = { menu = false; history = true })
                SettingsButtonRow(title = getString(R.string.local_browser_clear_history), onClick = { runtime.clearHistory() })
                SettingsButtonRow(title = getString(R.string.local_browser_clear_cookies), onClick = { runtime.clearSiteData() })
                state.transfers.forEach { item -> Text("${item.stage} · ${item.bytes}/${item.total}\n${item.file.ifBlank { item.error }}", style = SettingsText.summary) }
            }
        }, confirmButton = { TextButton(onClick = { menu = false }) { Text(getString(R.string.local_settings_close)) } })
        if (tabs) OpenCodeAlertDialog(onDismissRequest = { tabs = false }, title = { Text(getString(R.string.local_browser_tabs, state.tabs.size)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingsButtonRow(title = getString(R.string.local_browser_new_tab), onClick = { runtime.manual(true); runtime.newTab(); tabs = false })
                state.tabs.forEach { tab ->
                    SettingsButtonRow(title = tab.title.ifBlank { tab.url }, onClick = { runtime.manual(true); runtime.select(tab.id); tabs = false })
                    SettingsButtonRow(title = getString(R.string.local_browser_close_tab), onClick = { runtime.manual(true); runtime.closeTab(tab.id) })
                }
            }
        }, confirmButton = { TextButton(onClick = { tabs = false }) { Text(getString(R.string.local_settings_close)) } })
        if (history) OpenCodeAlertDialog(onDismissRequest = { history = false }, title = { Text(getString(R.string.local_browser_history)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val entries = runtime.history()
                for (i in entries.length() - 1 downTo 0) { val item = entries.getJSONObject(i); SettingsButtonRow(title = item.optString("title").ifBlank { item.getString("url") }, onClick = { runtime.manual(true); runtime.navigate(item.getString("url")); history = false }) }
            }
        }, confirmButton = { TextButton(onClick = { history = false }) { Text(getString(R.string.local_settings_close)) } })
        state.approval?.let { file -> OpenCodeAlertDialog(onDismissRequest = { runtime.approveUpload(file.id, false) }, title = { Text(getString(R.string.local_browser_upload_title)) }, text = { Text(getString(R.string.local_browser_upload_consent, file.name, file.bytes, file.origin, file.sha256)) }, confirmButton = { TextButton(onClick = { runtime.approveUpload(file.id, true) }) { Text(getString(R.string.local_apklint_allow)) } }, dismissButton = { TextButton(onClick = { runtime.approveUpload(file.id, false) }) { Text(getString(R.string.local_apklint_deny)) } }) }
        val permissionId = state.permissionId
        val permissionOrigin = state.permissionOrigin
        val permissionResources = state.permissionResources
        if (permissionId.isNotEmpty() && permissionResources.isNotEmpty()) OpenCodeAlertDialog(onDismissRequest = { runtime.permission(permissionId, false) }, title = { Text(getString(R.string.local_browser_permissions)) }, text = { Text(permissionOrigin + "\n" + permissionResources.joinToString("\n")) }, confirmButton = { TextButton(enabled = permissionInFlight == null, onClick = {
            val needed = permissionResources.mapNotNull { when (it) { PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO; PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA; else -> null } }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (needed.isEmpty()) runtime.permission(permissionId, true) else {
                permissionInFlight = permissionId
                permissions.launch(needed.toTypedArray())
            }
        }) { Text(getString(R.string.local_browser_allow_once)) } }, dismissButton = { TextButton(onClick = { runtime.permission(permissionId, false) }) { Text(getString(R.string.local_apklint_deny)) } })
    }
}
