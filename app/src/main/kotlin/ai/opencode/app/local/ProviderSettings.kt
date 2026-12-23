package ai.opencode.app.local

import ai.opencode.core.io.readUpToCompat

import ai.opencode.app.R
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.ui.*
import ai.opencode.feature.settings.*
import ai.opencode.server.OpenCodeServer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.Base64

private data class Account(val id: String, val label: String, val method: String)
private data class Provider(val id: String, val name: String, val accounts: List<Account>)

private class Catalog(val server: OpenCodeServer) {
    private fun request(path: String, verb: String = "GET", body: JSONObject? = null): JSONObject? {
        require(server.isManagedLocalEngine() && server.url.matches(Regex("http://127[.]0[.]0[.]1:[0-9]+")))
        val c = URL(server.url + "/api/" + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            c.connectTimeout = 5000
            c.readTimeout = 45000
            c.instanceFollowRedirects = false
            c.requestMethod = verb
            c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("${server.username}:${server.password}".toByteArray()))
            if (body != null) {
                val bytes = body.toString().toByteArray()
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            check(c.responseCode in 200..299)
            if (verb != "GET") return null
            val bytes = c.inputStream.use { it.readUpToCompat(2097153) }
            check(bytes.size <= 2097152)
            return JSONObject(bytes.decodeToString())
        } finally { c.disconnect() }
    }

    suspend fun list(): List<Provider> {
        repeat(20) {
            val rows = request("integration")!!.getJSONArray("data")
            val result = buildList {
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val methods = row.getJSONArray("methods")
                    if ((0 until methods.length()).none {
                        val m = methods.getJSONObject(it)
                        m.getString("type") == "key" && m.isNull("form")
                    }) continue
                    val connections = row.getJSONArray("connections")
                    val accounts = (0 until connections.length()).mapNotNull {
                        val item = connections.getJSONObject(it)
                        if (item.getString("type") != "credential") null
                        else Account(item.getString("id"), item.getString("label"), item.getString("method"))
                    }
                    add(Provider(row.getString("id"), row.getString("name"), accounts))
                }
            }
            if (result.isNotEmpty()) return result.sortedWith(compareBy({ it.accounts.isEmpty() }, { it.id != "openrouter" }, { it.name.lowercase() }))
            delay(750)
        }
        error("Empty catalog")
    }
    private fun segment(id: String): String {
        require(id.isNotBlank() && id != "." && id != "..")
        return android.net.Uri.encode(id)
    }
    fun connect(provider: Provider, key: String) {
        ai.opencode.feature.session.SecretFilter.register(arrayOf(key.trim()))
        request("integration/${segment(provider.id)}/connect/key", "POST", JSONObject().put("key", key.trim()))
    }
    fun activate(account: Account) { request("credential/${segment(account.id)}/activate", "POST") }
    fun remove(account: Account) { request("credential/${segment(account.id)}", "DELETE") }
}

@Composable
internal fun ProviderSettings(state: LazyListState) {
    var items by remember { mutableStateOf(emptyList<Provider>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var key by remember(selected) { mutableStateOf("") }
    var removing by remember(selected) { mutableStateOf<Account?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val engine = remember { dependency(LocalEngineClient) }
    fun update(action: (Catalog.() -> Unit)? = null) {
        if (busy) return
        busy = true
        message = 0
        scope.launch {
            try {
                val catalog = Catalog(engine.start())
                if (action != null) {
                    withContext(Dispatchers.IO) { catalog.action() }
                    key = ""
                    removing = null
                    message = R.string.providers_updated
                }
                items = withContext(Dispatchers.IO) { catalog.list() }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = if (message == 0) R.string.providers_error else R.string.providers_reload_needed }
            finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { update() }
    val current = items.find { it.id == selected }
    BackHandler(current != null) { if (removing != null) removing = null else selected = null }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    LazyColumn(state = state, contentPadding = PaddingValues(bottom = 24.dp)) {
        if (message != 0) item { SettingsSection { SettingsRow(stringResource(message), null, showsChevron = false) } }
        if (current == null) {
            item {
                OpenCodeTextField(query, { query = it }, label = stringResource(R.string.providers_search),
                    singleLine = true, modifier = Modifier.fillMaxWidth().padding(16.dp))
                SettingsSection {
                    SettingsButtonRow(title = stringResource(R.string.local_reload), enabled = !busy, onClick = { update() })
                }
            }
            items(items.filter { it.name.contains(query, true) || it.id.contains(query, true) }, key = { it.id }) { row ->
                SettingsSection {
                    SettingsRow(row.name, null, value = row.id, badge = row.accounts.size.takeIf { it > 0 }?.toString()) {
                        selected = row.id
                        scope.launch { state.scrollToItem(0) }
                    }
                }
            }
        } else {
            item {
                SettingsSection(header = current.name, description = stringResource(R.string.providers_note)) {
                    OpenCodeTextField(key, { key = it }, label = stringResource(R.string.providers_key),
                        enabled = !busy, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().padding(16.dp))
                    SettingsButtonRow(title = stringResource(R.string.providers_add), enabled = !busy && key.isNotBlank(), onClick = {
                        val input = key
                        update { connect(current, input) }
                    })
                }
            }
            items(current.accounts, key = { it.id }) { account ->
                SettingsSection(header = account.label, description = account.method) {
                    SettingsButtonRow(title = stringResource(R.string.providers_activate), enabled = !busy, onClick = { update { activate(account) } })
                    SettingsDivider()
                    if (removing == account) {
                        SettingsRow(stringResource(R.string.providers_warning), null, showsChevron = false)
                        SettingsButtonRow(title = stringResource(R.string.providers_confirm), enabled = !busy, onClick = { update { remove(account) } })
                        SettingsButtonRow(title = stringResource(R.string.local_settings_cancel), enabled = !busy, onClick = { removing = null })
                    } else SettingsButtonRow(title = stringResource(R.string.providers_delete), enabled = !busy, onClick = { removing = account })
                }
            }
            item { SettingsSection { SettingsButtonRow(title = stringResource(R.string.providers_title), enabled = !busy, onClick = { selected = null }) } }
        }
    }
}
