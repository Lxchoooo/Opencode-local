package ai.opencode.app.local

import ai.opencode.server.OpenCodeServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.Base64

class LocalSessionFiles(private val server: OpenCodeServer) {
    data class Session(val id: String, val title: String)
    private fun connection(path: String) = (URL(server.url + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
        instanceFollowRedirects = false; connectTimeout = 10000; readTimeout = 30000
        setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("${server.username}:${server.password}".toByteArray()))
    }
    suspend fun list(): List<Session> = withContext(Dispatchers.IO) {
        val c = connection("/api/session?limit=50")
        try {
            check(c.responseCode == 200)
            val bytes = c.inputStream.use { it.readNBytes(2 * 1048576 + 1) }
            require(bytes.size <= 2 * 1048576)
            val data = JSONObject(String(bytes, Charsets.UTF_8)).getJSONArray("data")
            (0 until data.length()).map { val value = data.getJSONObject(it); Session(value.getString("id"), value.optString("title").ifBlank { value.getString("id") }) }
        } finally { c.disconnect() }
    }
    internal suspend fun stageExport(id: String, staging: LocalSessionExportStaging): String = withContext(Dispatchers.IO) {
        require(id.matches(Regex("ses_[a-zA-Z0-9]+")))
        val connection = connection("/api/experimental/session/$id/export")
        try {
            check(connection.responseCode == 200)
            if (connection.contentLengthLong > LocalSessionTransfer.MaxBytes) {
                throw LocalSessionTransfer.TooLarge()
            }
            connection.inputStream.use(staging::stage)
        } finally {
            connection.disconnect()
        }
    }
}
