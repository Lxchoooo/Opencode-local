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
import androidx.compose.ui.Alignment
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
    private var debugEnabled by mutableStateOf(false)
    private var launchError by mutableStateOf("")
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> lifecycleScope.launch { runCatching { runtime.manualUpload(uri) }.onFailure { launchError = it.message.orEmpty() } } }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { values -> runtime.permission(values.isNotEmpty() && values.values.all { it }) }
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(); super.onCreate(savedInstanceState)
        setContent { OpenCodeAppTheme { Content() } }
    }
    private fun attach() {
        runCatching { browser = runtime.attach(this) }.onFailure { launchError = it.message ?: "Android System WebView indisponível" }
        runtime.onPicker = { types -> picker.launch(types) }
        runtime.onViewChanged = { browser = it }
        intent.dataString?.let { value ->
            intent.data = null
            runCatching { runtime.navigate(value) }.onFailure { launchError = it.message.orEmpty() }
        }
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) startService(Intent(this, LocalBrowserService::class.java))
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
                }
            }
        }
    }
    override fun onStop() { runtime.visibility(false); debugEnabled = false; super.onStop() }
    override fun onDestroy() { runtime.detach(this); super.onDestroy() }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun Content() {
        val state by runtime.state.collectAsState()
        var address by remember { mutableStateOf(state.url) }
        var menu by remember { mutableStateOf(false) }
        var history by remember { mutableStateOf(false) }
        var tabs by remember { mutableStateOf(false) }
        var inspector by remember { mutableStateOf(false) }
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        fun go() {
            runtime.manual(true)
            focus.clearFocus()
            keyboard?.hide()
            val text = address.trim()
            if (text.isEmpty()) return
            val url = when {
                text == "about:blank" || text.contains("://") -> text
                text.startsWith("localhost:") || text.startsWith("127.0.0.1:") || text == "localhost" -> "http://$text"
                text.contains(' ') || '.' !in text -> "https://www.google.com/search?q=" + java.net.URLEncoder.encode(text, "UTF-8")
                else -> "https://$text"
            }
            launchError = ""
            runCatching { runtime.navigate(url) }.onFailure { launchError = it.message.orEmpty() }
        }
        androidx.activity.compose.BackHandler(enabled = inspector) { inspector = false }
        LaunchedEffect(state.url) { address = state.url.takeUnless { it == "about:blank" }.orEmpty() }
        MaterialTheme(typography = SettingsText.typography) {
            Scaffold(containerColor = OpenCodeTheme.colors.canvas) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!inspector) {
                        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            OpenCodeIconButton(SFSymbol.ChevronDown, getString(R.string.local_preview_resume), { finish() }, style = OpenCodeIconButtonStyle.Standard)
                            OpenCodeTextField(value = address, onValueChange = { runtime.manual(true); address = it },
                                placeholder = getString(R.string.local_browser_address), singleLine = true, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { go() }),
                                textStyle = OpenCodeTextStyles.footnote,
                                trailingIcon = { OpenCodeIconButton(SFSymbol.ArrowRight, getString(R.string.local_browser_go), { go() }, style = OpenCodeIconButtonStyle.Standard) })
                            OpenCodeIconButton(SFSymbol.Ellipsis, getString(R.string.local_browser_options), { menu = true }, style = OpenCodeIconButtonStyle.Standard)
                        }
                        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                            OpenCodeIconButton(SFSymbol.ChevronLeft, getString(R.string.local_browser_back), { runtime.manual(true); runtime.goBack() }, style = OpenCodeIconButtonStyle.Standard)
                            OpenCodeIconButton(SFSymbol.ChevronRight, getString(R.string.local_browser_forward), { runtime.manual(true); runtime.goForward() }, style = OpenCodeIconButtonStyle.Standard)
                            OpenCodeIconButton(SFSymbol.ArrowClockwise, getString(R.string.local_reload), {
                                runtime.manual(true)
                                runCatching { runtime.reload(this@LocalBrowserActivity); browser = runtime.attach(this@LocalBrowserActivity) }
                                    .onFailure { launchError = it.message.orEmpty() }
                            }, style = OpenCodeIconButtonStyle.Standard)
                            TextButton(onClick = { tabs = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                OpenCodeIcon(SFSymbol.SquareStack, getString(R.string.local_browser_tabs, state.tabs.size), size = 18.dp)
                                Text(state.tabs.size.toString(), Modifier.padding(start = 4.dp), style = OpenCodeTextStyles.footnote)
                            }
                            TextButton(onClick = { runtime.manual(!state.manual) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Text(getString(if (state.manual) R.string.local_dev_manual else R.string.local_dev_agent), style = OpenCodeTextStyles.footnote)
                            }
                            OpenCodeIconButton(SFSymbol.Terminal, getString(R.string.local_dev_dev),
                                { focus.clearFocus(); keyboard?.hide(); inspector = true }, style = OpenCodeIconButtonStyle.Standard, enabled = browser != null)
                        }
                        if (debugEnabled) TextButton(onClick = { runtime.debugging(false); debugEnabled = false }) {
                            OpenCodeIcon(SFSymbol.LaptopcomputerAndIphone, null, size = 16.dp)
                            Text(getString(R.string.local_dev_stop_usb), Modifier.padding(start = 6.dp), style = OpenCodeTextStyles.footnote)
                        }
                        if (state.progress < 100) LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                        else HorizontalDivider(color = OpenCodeTheme.colors.border)
                        if (launchError.isNotEmpty() || state.notice.isNotEmpty()) Text(launchError.ifEmpty { state.notice }, style = SettingsText.summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        browser?.let { view -> key(view) {
                            AndroidView(factory = { (view.parent as? android.view.ViewGroup)?.removeView(view); view },
                                update = { it.visibility = if (inspector || state.url == "about:blank") android.view.View.INVISIBLE else android.view.View.VISIBLE },
                                modifier = Modifier.fillMaxSize())
                        } }
                        if (inspector) {
                            BrowserInspector(runtime, state, debugEnabled, { enabled ->
                                runCatching { runtime.debugging(enabled); debugEnabled = enabled }
                                    .onFailure { launchError = it.message.orEmpty() }
                            }) { inspector = false }
                        } else if (state.url == "about:blank") {
                            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                OpenCodeIcon(SFSymbol.Globe, null, size = 32.dp, tint = OpenCodeTheme.colors.tertiaryText)
                                Text(getString(R.string.local_browser_title), style = OpenCodeTextStyles.headline)
                                TextButton({ inspector = true }, enabled = browser != null) { Text(getString(R.string.local_dev_dev)) }
                            }
                        }
                    }
                }
            }
        }
        if (menu) OpenCodeAlertDialog(onDismissRequest = { menu = false }, title = { Text(getString(R.string.local_browser_options)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(BrowserWorkbench.site(state.url), style = SettingsText.summary)
                SettingsButtonRow(title = getString(R.string.local_dev_dev), onClick = { menu = false; inspector = true })
                SettingsButtonRow(title = getString(if (state.manual) R.string.local_browser_agent_control else R.string.local_browser_manual_control), onClick = { runtime.manual(!state.manual); menu = false })
                SettingsToggleRow(title = "Versão para computador na próxima navegação",
                    checked = state.tabs.any { it.id == state.active && it.desktop }, enabled = state.progress !in 1..99,
                    onCheckedChange = { runtime.requestDesktop(it) })
                SettingsToggleRow(title = getString(R.string.local_browser_scripts), checked = state.scriptAllowed, onCheckedChange = { runtime.allowScripts(it) }, enabled = BrowserWorkbench.site(state.url).isNotEmpty())
                if (state.url.startsWith("https://") || state.url.startsWith("http://")) {
                    SettingsButtonRow(title = getString(R.string.local_preview_external), onClick = {
                        menu = false
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(state.url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
                            .onFailure { launchError = it.message.orEmpty() }
                    })
                }
                SettingsButtonRow(title = getString(R.string.local_preview_close), onClick = {
                    menu = false
                    runCatching { runtime.closeByUser() }.onFailure { launchError = it.message.orEmpty() }
                })
                SettingsButtonRow(title = getString(R.string.local_browser_history), onClick = { menu = false; history = true })
                SettingsButtonRow(title = getString(R.string.local_browser_clear_history), onClick = { runtime.clearHistory() })
                SettingsButtonRow(title = getString(R.string.local_browser_clear_cookies), onClick = { runtime.clearSiteData() })
                state.transfers.forEach { item -> Text("${item.stage} · ${item.bytes}/${item.total}\n${item.file.ifBlank { item.error }}", style = SettingsText.summary) }
            }
        }, confirmButton = { TextButton(onClick = { menu = false }) { Text(getString(R.string.local_settings_close)) } })
        if (tabs) OpenCodeAlertDialog(onDismissRequest = { tabs = false }, title = { Text(getString(R.string.local_browser_tabs, state.tabs.size)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingsButtonRow(title = getString(R.string.local_browser_new_tab), onClick = { runtime.manual(true); runCatching { runtime.newTab() }.onFailure { launchError = it.message.orEmpty() }; tabs = false })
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
        state.approval?.let { file -> OpenCodeAlertDialog(onDismissRequest = { runtime.approveUpload(false) }, title = { Text(getString(R.string.local_browser_upload_title)) }, text = { Text(getString(R.string.local_browser_upload_consent, file.name, file.bytes, file.origin, file.sha256)) }, confirmButton = { TextButton(onClick = { runtime.approveUpload(true) }) { Text(getString(R.string.local_apklint_allow)) } }, dismissButton = { TextButton(onClick = { runtime.approveUpload(false) }) { Text(getString(R.string.local_apklint_deny)) } }) }
        if (state.permissionResources.isNotEmpty()) OpenCodeAlertDialog(onDismissRequest = { runtime.permission(false) }, title = { Text(getString(R.string.local_browser_permissions)) }, text = { Text(state.permissionOrigin + "\n" + state.permissionResources.joinToString("\n")) }, confirmButton = { TextButton(onClick = {
            val needed = state.permissionResources.mapNotNull { when (it) { PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO; PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA; else -> null } }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (needed.isEmpty()) runtime.permission(true) else permissions.launch(needed.toTypedArray())
        }) { Text(getString(R.string.local_browser_allow_once)) } }, dismissButton = { TextButton(onClick = { runtime.permission(false) }) { Text(getString(R.string.local_apklint_deny)) } })
    }
}
