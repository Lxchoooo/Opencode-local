package ai.opencode.app.local

import java.io.Closeable
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URL
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.json.JSONObject

/** One isolated, keyless loopback fixture shared by device instrumentation and Linux. */
internal class BunRoundTrip : Closeable {
    private val listener = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    private val turns = CopyOnWriteArrayList<String>()
    @Volatile private var failure: Throwable? = null
    private val worker = thread(isDaemon = true) {
        try {
            while (!listener.isClosed) listener.accept().use { socket ->
                socket.soTimeout = 10000
                val input = socket.getInputStream().buffered()
                fun line(): String = buildString {
                    while (true) {
                        val byte = input.read()
                        check(byte >= 0 && length < 8192)
                        if (byte == 10) break
                        if (byte != 13) append(byte.toChar())
                    }
                }
                check(line().startsWith("POST /v1/chat/completions "))
                val size = generateSequence { line() }.takeWhile { it.isNotEmpty() }.take(128)
                    .single { it.startsWith("Content-Length:", true) }.substringAfter(':').trim().toInt()
                require(size in 1..2097152)
                val bytes = ByteArray(size)
                java.io.DataInputStream(input).readFully(bytes)
                val raw = bytes.decodeToString()
                check("RustOnlyDraft" !in raw && "/counter" !in raw)
                val request = JSONObject(raw)
                check(request.getString("model") == "chat" && request.getBoolean("stream"))
                val messages = request.getJSONArray("messages")
                val text = messages.getJSONObject(messages.length() - 1).getString("content")
                val answer = when {
                    text.contains("Reply with only the title") -> "Disposable"
                    text == "BunBefore" -> "ReplyBefore".also { turns.add(text) }
                    text == "BunAfter" -> "ReplyAfter".also {
                        check("BunBefore" in raw && "ReplyBefore" in raw)
                        turns.add(text)
                    }
                    else -> error("Unexpected provider request")
                }
                socket.getOutputStream().bufferedWriter().use { output ->
                    output.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n")
                    output.write("""data: {"id":"chat-$answer","object":"chat.completion.chunk","created":1,"model":"chat","choices":[{"index":0,"delta":{"role":"assistant","content":"$answer"},"finish_reason":null}]}""" + "\n\n")
                    output.write("""data: {"id":"chat-$answer","object":"chat.completion.chunk","created":1,"model":"chat","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n")
                }
            }
        } catch (error: Throwable) {
            if (!listener.isClosed) failure = error
        }
    }

    fun configure(home: File): File {
        val file = File(home, ".config/opencode/opencode.json")
        file.parentFile!!.mkdirs()
        check(file.createNewFile())
        file.writeText("""{"model":"fixture/chat","providers":{"fixture":{"name":"Local fixture","package":"@opencode/ai/providers/openai-compatible","settings":{"baseURL":"http://127.0.0.1:${listener.localPort}/v1","apiKey":"synthetic"},"models":{"chat":{"name":"Fixture","limit":{"context":16384,"output":1024}}}}}}""")
        return file
    }

    private lateinit var origin: String
    private lateinit var auth: String
    fun connect(url: String, password: String) {
        check(URL(url).host == "127.0.0.1")
        origin = url.trimEnd('/')
        auth = "Basic " + Base64.getEncoder().encodeToString("opencode:$password".toByteArray())
    }

    fun api(path: String, body: String? = null): JSONObject {
        failure?.let { throw it }
        val conn = URL("$origin/api/$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Authorization", auth)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            check(conn.responseCode in 200..299) { "Bun HTTP ${conn.responseCode}" }
            return JSONObject(conn.inputStream.bufferedReader().use { it.readText() }.ifBlank { "{}" })
        } finally { conn.disconnect() }
    }

    private var firstIds = emptyList<String>()
    private var session = ""
    fun verify(after: Boolean) {
        val expected = if (after) listOf("BunBefore", "BunAfter") else listOf("BunBefore")
        repeat(300) {
            val sessions = api("session").getJSONArray("data")
            check(sessions.length() <= 1)
            if (sessions.length() == 1) {
                val id = sessions.getJSONObject(0).getString("id")
                if (session.isEmpty()) session = id
                check(session == id)
                val data = api("session/$id/message").getJSONArray("data")
                val rows = (data.length() - 1 downTo 0).map { data.getJSONObject(it) }
                check("RustOnlyDraft" !in data.toString() && "/counter" !in data.toString())
                val users = rows.filter { it.getString("type") == "user" }.map { it.getString("text") }
                check(expected.take(users.size) == users && expected.take(turns.size) == turns)
                if (users == expected && rows.last().optString("outcome") == "succeeded") {
                    check(rows.count { it.getString("type") == "idle" } == expected.size)
                    // The app can persist its agent/model choices before the first prompt.
                    // Keep their IDs in the immutable prefix, never ignore arbitrary messages.
                    val setup = rows.takeWhile { it.getString("type") in setOf("agent-switched", "model-switched") }
                    check(setup.distinctBy { it.getString("type") }.size == setup.size)
                    val conversation = rows.drop(setup.size)
                    check(conversation.map { it.getString("type") } == expected.flatMap { listOf("user", "assistant", "idle") })
                    val ids = rows.map { it.getString("id") }
                    check(ids.distinct().size == ids.size && ids.take(firstIds.size) == firstIds)
                    if (firstIds.isEmpty()) firstIds = ids
                    expected.indices.forEach { index ->
                        val reply = conversation[index * 3 + 1]
                        check(reply.getJSONObject("model").getString("providerID") == "fixture")
                        val parts = reply.getJSONArray("content")
                        check(parts.length() == 1 && parts.getJSONObject(0).getString("type") == "text")
                        check(parts.getJSONObject(0).getString("text") == expected[index].replace("Bun", "Reply"))
                    }
                    check(turns == expected)
                    return
                }
            }
            Thread.sleep(300)
        }
        error("Bun transcript did not settle")
    }

    override fun close() {
        listener.close()
        worker.join(12000)
        check(!worker.isAlive)
        failure?.let { throw it }
    }
}
