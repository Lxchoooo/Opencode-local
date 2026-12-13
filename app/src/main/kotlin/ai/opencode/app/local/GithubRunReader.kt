package ai.opencode.app.local

import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class GithubRunReader(private val files: LocalFiles) {
    suspend fun read(resource: String): String = withContext(Dispatchers.IO) {
        require(Regex("/repos/[a-zA-Z0-9_-][a-zA-Z0-9_.-]*/[a-zA-Z0-9_-][a-zA-Z0-9_.-]*/actions/runs/[0-9]{1,20}(/jobs\\?per_page=10)?").matches(resource))
        val server = LocalIntegrations(files).read().optJSONObject("mcp")?.optJSONObject("servers")?.optJSONObject("github")
        val auth = server?.takeIf {
            it.optString("type") == "remote" && it.optBoolean("enabled",true) &&
                it.optString("url").trimEnd('/') in setOf("https://api.githubcopilot.com/mcp/x/all","https://api.githubcopilot.com/mcp")
        }?.optJSONObject("headers")?.optString("Authorization")?.takeIf { it.matches(Regex("Bearer [a-zA-Z0-9_.-]+")) }
        val request = URL("https://api.github.com$resource").openConnection() as HttpsURLConnection
        try {
            request.instanceFollowRedirects = false
            request.useCaches = false
            request.connectTimeout = 8000
            request.readTimeout = 12000
            request.setRequestProperty("Accept","application/vnd.github+json")
            if (auth != null) request.setRequestProperty("Authorization",auth)
            when (request.responseCode) {
                200 -> Unit
                401 -> error("Autenticação do GitHub recusada.")
                403,429 -> error("Acesso negado ou limite do GitHub atingido.")
                404 -> error("Execução ausente ou privada. Confira o acesso de leitura a Actions.")
                else -> error("Falha ao consultar o GitHub.")
            }
            val bytes = request.inputStream.use { it.readNBytes(512001) }
            require(bytes.size <= 512000) { "Resposta grande demais. Abra a execução no GitHub." }
            bytes.toString(Charsets.UTF_8)
        } finally {
            request.disconnect()
        }
    }
}
