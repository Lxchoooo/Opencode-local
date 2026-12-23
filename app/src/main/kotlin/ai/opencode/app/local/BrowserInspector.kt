package ai.opencode.app.local

import ai.opencode.app.R
import ai.opencode.core.ui.*
import ai.opencode.feature.settings.SettingsToggleRow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch

@Composable
internal fun BrowserInspector(runtime: LocalBrowserRuntime, state: LocalBrowserRuntime.State,
                              debug: Boolean, setDebug: (Boolean) -> Unit, close: () -> Unit) {
    val palette = OpenCodeTheme.colors
    val site = BrowserWorkbench.site(state.url)
    var panel by remember { mutableIntStateOf(0) }
    val panels = listOf(R.string.local_dev_console, R.string.local_dev_dom, R.string.local_dev_network,
        R.string.local_dev_scripts, R.string.local_dev_connect)
    Column(Modifier.fillMaxSize().background(palette.canvas), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.local_dev_dev), Modifier.padding(start = 16.dp), style = OpenCodeTextStyles.headline)
            Text(site, Modifier.weight(1f).padding(horizontal = 12.dp), style = OpenCodeTextStyles.footnote,
                color = palette.secondaryText, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.MiddleEllipsis)
            OpenCodeIconButton(SFSymbol.LaptopcomputerAndIphone, stringResource(R.string.local_dev_connect),
                { panel = 4 }, style = OpenCodeIconButtonStyle.Standard)
            OpenCodeIconButton(SFSymbol.Xmark, stringResource(R.string.local_settings_close), close, style = OpenCodeIconButtonStyle.Standard)
        }
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().horizontalScroll(rememberScrollState())) {
            panels.forEachIndexed { index, label ->
                Column(Modifier.clickable { panel = index }.heightIn(min = 48.dp),
                    verticalArrangement = Arrangement.Center) {
                    Text(stringResource(label), Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                        style = OpenCodeTextStyles.footnote.copy(fontWeight = FontWeight.Medium),
                        color = if (index == panel) palette.text else palette.secondaryText)
                    Box(Modifier.padding(start = 13.dp).width(24.dp).height(2.dp)
                        .background(if (panel == index) palette.text else palette.canvas))
                }
            }
        }
        HorizontalDivider(color = palette.border)
        key(site, state.active) {
            InspectorBody(runtime, state, panel, site, debug, setDebug)
        }
    }
}

@Composable
private fun InspectorBody(runtime: LocalBrowserRuntime, state: LocalBrowserRuntime.State, panel: Int,
                          site: String, debug: Boolean, setDebug: (Boolean) -> Unit) {
    val palette = OpenCodeTheme.colors
    val mono = OpenCodeTextStyles.footnote.copy(fontFamily = OpenCodeFonts.monospace)
    val scope = rememberCoroutineScope()
    val bench = runtime.workbench
    var query by remember { mutableStateOf("body") }
    var code by remember { mutableStateOf("document.title") }
    var extension by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var scripts by remember { mutableStateOf(bench.scripts(site)) }
    val output = remember { mutableStateMapOf<Int, String>() }
    val invalid = stringResource(R.string.local_dev_invalid)
    val limit = stringResource(R.string.local_dev_limit)
    val error = stringResource(R.string.local_dev_error)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { bench.read(uri, site) }.onSuccess {
                extension = it.second
                name = it.first ?: uri.lastPathSegment.orEmpty().substringAfterLast('/').substringAfterLast(':').take(64)
                output.remove(3)
            }.onFailure { output[3] = invalid }
        }
    }
    fun run(mode: String, value: String = "") {
        if (busy) return
        busy = true
        val destination = panel
        scope.launch {
            try {
                output[destination] = runtime.inspect(site, mode, value)
            } catch (e: Exception) {
                output[destination] = e.message?.take(600) ?: error
            } finally { busy = false }
        }
    }
    LaunchedEffect(panel, state.progress == 100) {
        if (site.isNotBlank() && state.progress == 100 && panel in 1..2 && output[panel] == null)
            run(if (panel == 1) "dom" else "network", query)
    }
    key(panel) {
        val scroll = rememberScrollState()
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(scroll)
            .padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (site.isEmpty() && panel != 4) {
                Text(stringResource(R.string.local_dev_no_site), color = palette.secondaryText)
                return@Column
            }
            when (panel) {
                0 -> {
                    OpenCodeTextField(code, { code = it.take(24000) }, Modifier.fillMaxWidth(),
                        label = "JavaScript", textStyle = mono, minLines = 2, maxLines = 7)
                    Row {
                        TextButton({ run("js", code) }, enabled = !busy && code.isNotBlank()) {
                            OpenCodeIcon(SFSymbol.PlayFill, null, size = 16.dp)
                            Text(stringResource(R.string.local_dev_run), Modifier.padding(start = 8.dp))
                        }
                        TextButton({ runtime.clearConsole(); output.remove(0) }) { Text(stringResource(R.string.local_dev_clear)) }
                    }
                }
                1 -> {
                    OpenCodeTextField(query, { query = it.take(512) }, Modifier.fillMaxWidth(),
                        label = stringResource(R.string.local_dev_selector), textStyle = mono, singleLine = true)
                    Row {
                        TextButton({ run("dom", query) }, enabled = !busy) { Text(stringResource(R.string.local_dev_inspect)) }
                        TextButton({ run("page") }, enabled = !busy) { Text("DOM") }
                        TextButton({ run("issues") }, enabled = !busy) { Text("Layout") }
                    }
                }
                2 -> {
                    Text(stringResource(R.string.local_dev_resources), color = palette.secondaryText, style = OpenCodeTextStyles.footnote)
                    TextButton({ run("network") }, enabled = !busy) { Text(stringResource(R.string.local_dev_reload)) }
                }
                3 -> {
                    Text(stringResource(R.string.local_dev_hint), color = palette.secondaryText, style = OpenCodeTextStyles.footnote)
                    TextButton({ picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.local_dev_import)) }
                    OpenCodeTextField(name, { name = it.take(64) }, Modifier.fillMaxWidth(),
                        label = stringResource(R.string.local_dev_name), singleLine = true)
                    OpenCodeTextField(extension, { extension = it.take(24000) }, Modifier.fillMaxWidth(),
                        label = "JavaScript", textStyle = mono, minLines = 2, maxLines = 7)
                    Row {
                        TextButton({
                            runCatching { bench.save(site, name, extension) }.onSuccess {
                                scripts = bench.scripts(site)
                                name = ""; extension = ""; output.remove(3)
                            }.onFailure { output[3] = limit }
                        }) { Text(stringResource(R.string.local_dev_save)) }
                        TextButton({ run("js", extension) }, enabled = !busy && extension.isNotBlank()) { Text(stringResource(R.string.local_dev_run)) }
                    }
                }
                4 -> {
                    SettingsToggleRow(stringResource(R.string.local_browser_scripts), state.scriptAllowed,
                        { runtime.allowScripts(it) }, enabled = site.isNotBlank())
                    Text(stringResource(R.string.local_dev_ai_help), style = OpenCodeTextStyles.footnote, color = palette.secondaryText)
                    HorizontalDivider(color = palette.border)
                    SettingsToggleRow(stringResource(R.string.local_dev_remote), debug, setDebug)
                    Text(stringResource(R.string.local_dev_usb), style = OpenCodeTextStyles.footnote, color = palette.secondaryText)
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            output[panel]?.let { result ->
                SelectionContainer {
                    Text(result, Modifier.fillMaxWidth().background(palette.codeBand, OpenCodeShape.control)
                        .border(Dp.Hairline, palette.border, OpenCodeShape.control).padding(12.dp), style = mono)
                }
            }
            if (panel == 0) {
                val messages by runtime.console.collectAsState()
                HorizontalDivider(color = palette.border)
                Text(stringResource(R.string.local_dev_log), style = OpenCodeTextStyles.subheadline)
                if (messages.isEmpty()) Text(stringResource(R.string.local_dev_empty), style = OpenCodeTextStyles.footnote, color = palette.secondaryText)
                else SelectionContainer { Text(messages.asReversed().joinToString("\n\n"), style = mono, color = palette.secondaryText) }
            }
            if (panel == 3) scripts.forEach { script ->
                key(script.id) {
                    HorizontalDivider(color = palette.border)
                    Text(script.name, style = OpenCodeTextStyles.subheadline)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton({ name = script.name; extension = script.source; scope.launch { scroll.scrollTo(0) } }) { Text(stringResource(R.string.local_dev_review)) }
                        TextButton({ run("js", script.source) }, enabled = !busy) { Text(stringResource(R.string.local_dev_run)) }
                        TextButton({ bench.remove(site, script.id); scripts = bench.scripts(site) }) { Text(stringResource(R.string.local_dev_remove)) }
                    }
                    var allowed by remember(state.scriptAllowed, state.url, state.progress == 100) { mutableStateOf(bench.allowed(script.id)) }
                    SettingsToggleRow(stringResource(R.string.local_dev_share), allowed && state.scriptAllowed,
                        { bench.share(script.id, it); allowed = it }, enabled = state.scriptAllowed)
                }
            }
        }
    }
}
