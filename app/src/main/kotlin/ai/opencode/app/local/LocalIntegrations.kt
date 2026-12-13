package ai.opencode.app.local

import ai.opencode.core.ui.*
import ai.opencode.feature.settings.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

internal class LocalIntegrations(private val files: LocalFiles) {
    private val path = "home/.config/opencode/opencode.json"
    fun read(): JSONObject = files.read(path).text.let { if(it.isBlank()) JSONObject() else JSONObject(it) }
    private fun update(block: (JSONObject) -> Unit) {
        require(!files.resolve("home/.config/opencode/opencode.jsonc").exists()) { "Edite o arquivo JSONC existente para preservar comentários e precedência." }
        val document = files.read(path)
        val value = if(document.text.isBlank()) JSONObject() else JSONObject(document.text)
        block(value)
        files.save(document,value.toString(2))
    }
    fun remote(name: String, url: String, token: String) {
        require(name.matches(Regex("[a-zA-Z][a-zA-Z0-9_-]{0,63}")) && name!="android_device")
        val uri=URI(url)
        require(uri.scheme=="https" && !uri.host.isNullOrBlank() && uri.userInfo==null && uri.fragment==null)
        require(token.none { it=='\r' || it=='\n' })
        update { config ->
            require(!config.has("mcp") || config.optJSONObject("mcp")!=null)
            val mcp=config.optJSONObject("mcp") ?: JSONObject()
            require(!mcp.has("servers") || mcp.optJSONObject("servers")!=null)
            val servers=mcp.optJSONObject("servers") ?: JSONObject()
            require(!servers.has(name)) { "Já existe um servidor com esse nome. Edite o JSON para alterar." }
            val server=JSONObject().put("type","remote").put("url",url)
            if(token.isNotBlank()) server.put("oauth",false).put("headers",JSONObject().put("Authorization","Bearer "+token))
            servers.put(name,server); config.put("mcp",mcp.put("servers",servers))
        }
    }
    fun addPlugin(name: String) {
        require(name.matches(Regex("(@[a-zA-Z0-9_-]+/)?[a-zA-Z0-9_-]+(@[a-zA-Z0-9._+-]+)?")))
        update { config ->
            require(!config.has("plugins") || config.optJSONArray("plugins")!=null)
            val plugins=config.optJSONArray("plugins") ?: JSONArray()
            require((0 until plugins.length()).none { plugins.optString(it)==name }) { "Plugin já configurado" }
            plugins.put(name);config.put("plugins",plugins)
        }
    }
}

@Composable internal fun IntegrationSettings(device: LocalDeviceSettings, edit: (String) -> Unit) {
    val service=remember { LocalIntegrations(device.files) }
    val context=androidx.compose.ui.platform.LocalContext.current
    val scope=rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var plugin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun save(action: () -> Unit) {
        if(busy)return
        busy=true
        scope.launch {
            try { withContext(Dispatchers.IO) { action() };token="";message="Salvo. Aplique e reinicie o motor nas configurações para carregar a integração." }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { message="Não foi possível salvar. Confira os campos e a configuração existente." }
            finally { busy=false }
        }
    }
    LazyColumn(contentPadding=PaddingValues(bottom=24.dp)) {
        item { SettingsSection(header="Servidores MCP",description="Adicione ferramentas para o agente. As permissões da conta definem quais ações poderão ser executadas.") {
            SettingsButtonRow(title="Preencher GitHub com todas as ferramentas",enabled=!busy,onClick={name="github";url="https://api.githubcopilot.com/mcp/x/all"})
            SettingsButtonRow(title="Criar token no GitHub",enabled=!busy,onClick={
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse("https://github.com/settings/personal-access-tokens/new")))
            })
            SettingsRow(title="Para criar repositórios, editar código e compilar na nuvem, conceda ao token acesso aos repositórios desejados e permissões de escrita em Contents, Administration, Actions, Workflows, Issues e Pull requests, conforme as ações pretendidas. As regras da organização e os limites do GitHub continuam aplicáveis.",symbol=null,showsChevron=false)
            OpenCodeTextField(name,{name=it},label="Nome",modifier=Modifier.fillMaxWidth().padding(16.dp))
            OpenCodeTextField(url,{url=it},label="URL HTTPS",modifier=Modifier.fillMaxWidth().padding(16.dp))
            OpenCodeTextField(token,{token=it},label="Token Bearer opcional",visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth().padding(16.dp))
            SettingsRow(title="O token fica no arquivo privado de configuração. Sem token, o motor tenta o fluxo de autenticação do servidor. GitHub Copilot em Provedores não concede acesso aos repositórios.",symbol=null,showsChevron=false)
            SettingsButtonRow(title="Adicionar servidor",enabled=!busy&&name.isNotBlank()&&url.isNotBlank(),onClick={val n=name;val u=url;val t=token;save { service.remote(n,u,t) }})
        } }
        item { SettingsSection(header="Plugins",description="Plugins executam código no motor com o acesso do aplicativo. Confira o pacote e sua compatibilidade com Android ARM64 antes de instalar.") {
            OpenCodeTextField(plugin,{plugin=it},label="Pacote npm, com versão opcional",modifier=Modifier.fillMaxWidth().padding(16.dp))
            SettingsButtonRow(title="Adicionar plugin",enabled=!busy&&plugin.isNotBlank(),onClick={val p=plugin;save { service.addPlugin(p) }})
            SettingsButtonRow(title="Editar, remover ou revisar a configuração completa",enabled=!busy,onClick={edit(device.globalConfig())})
            if(message.isNotBlank()) SettingsRow(title=message,symbol=null,showsChevron=false)
        } }
    }
}
