package ai.opencode.app.local

import ai.opencode.server.OpenCodeServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.net.Proxy
import java.util.concurrent.TimeUnit

class LocalTerminal(private val output: (String) -> Unit) {
    private val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).connectTimeout(5, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    private var server: OpenCodeServer? = null
    private var id: String? = null
    private var socket: WebSocket? = null
    private var generation = 0
    private fun request(path: String) = Request.Builder().url("${server!!.url}$path").header("Authorization", Credentials.basic(server!!.username, server!!.password))
    private suspend fun json(path: String, method: String, payload: String? = null): String = withContext(Dispatchers.IO) {
        val request = request(path).method(method, if (method in listOf("POST", "PUT")) (payload ?: "{}").toRequestBody("application/json".toMediaType()) else null).build()
        http.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Terminal request failed" }
            val source = response.body.source()
            check(!source.request(262145L)) { "Resposta de terminal excedeu 256 KiB" }
            source.readUtf8()
        }
    }
    suspend fun open(endpoint: OpenCodeServer, mode: String) {
        check(socket == null)
        server = endpoint
        val spec = JSONObject().put("command", "/system/bin/sh").put("title", mode)
        val script = when (mode) {
            "Linux" -> "exec linux"
            "Bash" -> "exec bash --noprofile --norc -i"
            "Android" -> null
            else -> error("Terminal inválido")
        }
        if (script != null) spec.put("args", org.json.JSONArray().put("-c").put(script))
        val value = JSONObject(json("/api/pty", "POST", spec.toString()))
        val pty = value.getJSONObject("data").getString("id")
        id = pty
        val lease = ++generation
        socket = http.newWebSocket(request("/api/pty/$pty/connect").build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { if (generation == lease) output(text) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (generation == lease && bytes.size > 0 && bytes[0].toInt() != 0) output(bytes.utf8())
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (generation == lease) output("\n[terminal desconectado]\n") }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (generation == lease) output("\n[terminal encerrado]\n") }
        })
    }
    fun write(value: String) { check(socket?.send(value) == true) { "Terminal disconnected" } }
    suspend fun resize(cols: Int, rows: Int) { id?.let { json("/api/pty/$it", "PUT", JSONObject().put("size", JSONObject().put("cols", cols.coerceIn(20, 300)).put("rows", rows.coerceIn(5, 150))).toString()) } }
    suspend fun close() {
        generation++
        socket?.close(1000, null); socket = null
        val previous = id; id = null
        if (previous != null) runCatching { json("/api/pty/$previous", "DELETE") }
        http.dispatcher.cancelAll(); http.connectionPool.evictAll()
    }
}
