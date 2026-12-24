package ai.opencode.app.local

import ai.opencode.core.io.readUpToCompat

import ai.opencode.server.OpenCodeServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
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
            val bytes = c.inputStream.use { it.readUpToCompat(2 * 1048576 + 1) }
            require(bytes.size <= 2 * 1048576)
            val data = JSONObject(String(bytes, Charsets.UTF_8)).getJSONArray("data")
            (0 until data.length()).map { val value = data.getJSONObject(it); Session(value.getString("id"), value.optString("title").ifBlank { value.getString("id") }) }
        } finally { c.disconnect() }
    }
    suspend fun export(id: String, directory: File): File = withContext(Dispatchers.IO) {
        require(id.matches(Regex("ses_[a-zA-Z0-9_-]{1,128}")))
        val target = File.createTempFile("session-", ".json", directory)
        val c = connection("/api/experimental/session/$id/export")
        try {
            check(c.responseCode == 200)
            val limit=(Runtime.getRuntime().maxMemory()/12).coerceAtMost(32L*1024*1024).toInt()
            val bytes=c.inputStream.use { it.readUpToCompat(limit+1) }
            require(bytes.size<=limit) { "Conversa grande demais para exportar neste aparelho." }
            val client = ai.opencode.core.dependencies.dependency(ai.opencode.server.OpenCodeClient)
            val tree = ai.opencode.feature.session.SessionTreeExport.collect(client,server,id,bytes)
            target.writeBytes(ai.opencode.feature.session.ExportPrivacy.encoded(tree))
            target
        } catch (e: Exception) { target.delete(); throw e }
        finally { c.disconnect() }
    }
}
