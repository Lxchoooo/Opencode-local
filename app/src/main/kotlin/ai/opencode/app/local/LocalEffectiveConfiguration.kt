package ai.opencode.app.local

import ai.opencode.core.io.readUpToCompat

import ai.opencode.server.OpenCodeServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.Base64

object LocalEffectiveConfiguration {
    suspend fun read(server: OpenCodeServer): String = withContext(Dispatchers.IO) {
        fun get(path: String): Any {
            val connection = URL(server.url + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
            try {
                connection.connectTimeout = 10000; connection.readTimeout = 60000
                connection.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("${server.username}:${server.password}".toByteArray()))
                check(connection.responseCode == 200) { "Não foi possível consultar a configuração do motor: HTTP ${connection.responseCode}" }
                val bytes = connection.inputStream.use { it.readUpToCompat(2 * 1024 * 1024 + 1) }
                require(bytes.size <= 2 * 1024 * 1024) { "Resposta de configuração excede 2 MiB" }
                return org.json.JSONTokener(bytes.toString(Charsets.UTF_8)).nextValue()
            } finally { connection.disconnect() }
        }
        JSONObject().put("configurationSources", get("/api/config")).put("agents", get("/api/agent")).toString(2)
    }
}
