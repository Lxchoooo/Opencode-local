package ai.opencode.app.local

import android.content.Context
import java.io.Closeable
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Worker-thread fixture only. No registration with the device bridge or automatic fallback. */
internal class RustMockEngine private constructor(
    internal val process: Process,
    private val origin: String,
    private val authorization: String,
) : Closeable {
    /** Selecting Bun leaves startup to the existing client. A failed launch never forwards a prompt. */
    sealed interface Selection {
        data object Bun : Selection
        data class Experimental(val provider: Loopback? = null, val archive: Boolean = false) : Selection
    }

    data class Loopback(val port: Int, val model: String) {
        init {
            require(port in 1..65535 && model.matches(Regex("[A-Za-z0-9_./:-]{1,128}")))
        }
    }

    private fun request(path: String, body: JSONObject? = null, authenticated: Boolean = true): Pair<Int, String> {
        val connection = URL(origin + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.connectTimeout = 2000
            connection.readTimeout = 3000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (authenticated) connection.setRequestProperty("Authorization", authorization)
            if (body != null) {
                val bytes = body.toString().toByteArray()
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            if (code != 200) return code to ""
            return code to connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    class RequestFailure(val status: Int) : java.io.IOException()

    private fun call(path: String, body: JSONObject? = null): JSONObject {
        val (code, text) = request(path, body)
        if (code != 200) throw RequestFailure(code)
        return JSONObject(text)
    }

    fun sessions() = call("/api/session").getJSONArray("data")

    fun createSession(source: String? = null, id: String = "ses_" + java.util.UUID.randomUUID().toString().replace("-", "")): Chat {
        val chat = Chat(id)
        val payload = JSONObject().put("id", id)
        if (source != null) payload.put("source", source)
        val result = call("/api/session", payload).getJSONObject("data")
        check(result.getString("id") == id)
        if (source != null) check(result.getString("source") == source)
        return chat
    }

    inner class Chat(val id: String) {
        init { require(id.matches(Regex("ses_[A-Za-z0-9_]{1,60}"))) }
        private val path = "/api/session/$id/"

        fun snapshot() = call(path + "message")
        fun permissions() = call(path + "permission").getJSONArray("data")

        fun send(key: String, text: String) {
            require(key.matches(Regex("[A-Za-z0-9_-]{1,64}")) && text.isNotBlank() && text.toByteArray().size <= 4096)
            call(path + "prompt", JSONObject().put("id", key).put("text", text))
        }

        fun contextPreview(): JSONObject? = call(path + "context").optJSONObject("data")

        fun sendConfirmed(key: String, text: String, preview: JSONObject) {
            require(key.matches(Regex("[A-Za-z0-9_-]{1,64}")) && text.isNotBlank() && text.toByteArray().size <= 4096)
            require(preview.getString("chat") == id && preview.getJSONArray("entries").length() in 1..6)
            call(path + "prompt", JSONObject().put("id", key).put("text", text)
                .put("context", preview).put("confirmed", true))
        }

        fun cancel(key: String) {
            call(path + "abort", JSONObject().put("requestID", key))
        }

        fun reply(approval: String, allow: Boolean) {
            require(approval.matches(Regex("ask_[A-Za-z0-9_-]{1,64}")))
            call(path + "permission/$approval/reply", JSONObject().put("decision", if (allow) "once" else "reject"))
        }

        /** A reconnect resumes observation only. The caller owns the last consumed sequence. */
        fun events(after: Long, subscribed: () -> Boolean = { true }, consume: (Long, JSONObject) -> Boolean) {
            require(after >= 0)
            val stream = URL("$origin/api/event").openConnection(Proxy.NO_PROXY) as HttpURLConnection
            try {
                stream.instanceFollowRedirects = false
                stream.connectTimeout = 2000
                stream.readTimeout = 18000
                stream.useCaches = false
                stream.setRequestProperty("Authorization", authorization)
                stream.setRequestProperty("Last-Event-ID", after.toString())
                stream.setRequestProperty("X-Session-ID", id)
                val code = stream.responseCode
                if (code != 200) throw RequestFailure(code)
                stream.inputStream.bufferedReader().use { reader ->
                    var cursor = after
                    var seq = 0L
                    while (subscribed()) {
                        val line = reader.readLine() ?: break
                        when {
                            line.startsWith("id: ") -> seq = line.substring(4).toLong()
                            line.startsWith("data: ") -> {
                                val event = JSONObject(line.substring(6))
                                check(seq > cursor && event.getString("sessionID") == id)
                                if (!consume(seq, event)) return
                                cursor = seq
                            }
                        }
                    }
                }
            } finally {
                stream.disconnect()
            }
        }
    }

    fun prompt(id: String, text: String) = Chat("ses_mock").send(id, text)
    fun messages() = Chat("ses_mock").snapshot().getJSONArray("data")

    fun archiveParts(id: String, offset: Int = 0): JSONObject {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        return archivePage("message/$id/part", offset)
    }

    fun archiveSessions(offset: Int = 0) = archivePage("session", offset)

    fun archiveMessages(id: String, offset: Int = 0): JSONObject {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        return archivePage("session/$id/message", offset)
    }

    private fun archivePage(resource: String, offset: Int): JSONObject {
        require(offset >= 0)
        val (code, body) = request("/api/archive/$resource?offset=$offset")
        check(code == 200)
        return JSONObject(body).also { check(it.getBoolean("readOnly")) }
    }

    override fun close() {
        try {
            if (process.isAlive) runCatching { request("/shutdown", JSONObject()) }
            process.waitFor(2, TimeUnit.SECONDS)
        } finally {
            runCatching { process.outputStream.close() }
            if (process.isAlive) process.destroyForcibly()
        }
    }

    companion object {
        fun open(context: Context, enabled: Boolean) =
            open(context, if (enabled) Selection.Experimental() else Selection.Bun)

        fun open(context: Context, selection: Selection = Selection.Bun): RustMockEngine? {
            if (selection == Selection.Bun) return null
            val native = File(context.applicationInfo.nativeLibraryDir).canonicalFile
            return select(File(native, "libocrustmock.so"), context.noBackupFilesDir.canonicalFile, selection)
        }

        internal fun select(executable: File, base: File, selection: Selection = Selection.Bun): RustMockEngine? =
            when (selection) {
                Selection.Bun -> null
                is Selection.Experimental -> launch(executable, base, selection)
            }

        internal fun launch(
            executable: File,
            base: File,
            selection: Selection.Experimental = Selection.Experimental(),
        ): RustMockEngine {
            require(executable.canonicalFile == executable && executable.isFile && executable.canExecute())
            val storage = File(base, "rust-mock-v1")
            check((storage.isDirectory || storage.mkdir()) && storage.canonicalFile == storage)
            val encoder = Base64.getEncoder()
            val password = encoder.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
            val auth = "Basic " + encoder.encodeToString("opencode:$password".toByteArray())
            val args = mutableListOf(executable.path, "--supervised", "--experimental-mock", storage.path)
            selection.provider?.let { args.addAll(listOf(it.port.toString(), it.model)) }
            if (selection.archive) {
                val archive = File(base, "session-archive-v1")
                require(archive.isDirectory && archive.canonicalFile == archive)
                args.addAll(listOf("--archive", archive.path))
            }
            val builder = ProcessBuilder(args).directory(storage)
            builder.environment().clear()
            val child = builder.start()
            val reader = Executors.newSingleThreadExecutor()
            try {
                child.outputStream.write((auth + "\n").toByteArray())
                child.outputStream.flush()
                val line = reader.submit<String?> { child.inputStream.bufferedReader().use { it.readLine() } }
                    .get(5, TimeUnit.SECONDS)
                if (line == null) {
                    val exited = child.waitFor(1, TimeUnit.SECONDS)
                    val stderr = if (exited) child.errorStream.use { String(it.readNBytes(2048), Charsets.UTF_8) } else ""
                    // Fixed labels only: never expose raw stderr, paths or authorization.
                    val stage = Regex("rust-preview-stage=(auth|lock-open|lock-owner|sqlite-open|sqlite-schema|recovery|bind)")
                        .findAll(stderr).lastOrNull()?.groupValues?.get(1) ?: "before-main"
                    val reason = if (stderr.contains("CANNOT LINK EXECUTABLE")) "linker" else "no-handshake"
                    val status = if (exited) child.exitValue().toString() else "running"
                    error("Rust preview startup failed ($reason, stage=$stage, exit=$status)")
                }
                val origin = JSONObject(line).getString("url")
                require(origin.matches(Regex("http://127[.]0[.]0[.]1:[0-9]{1,5}")))
                val engine = RustMockEngine(child, origin, auth)
                check(engine.request("/api/info", authenticated = false).first == 401)
                val info = JSONObject(engine.request("/api/info").second)
                check(info.getString("version") == "rust-mock-v1")
                val model = info.getJSONObject("model")
                check(model.getString("id") == (selection.provider?.model ?: "echo"))
                check(model.getString("providerID") == if (selection.provider == null) "fixture" else "loopback")
                check(engine.request("/api/session", JSONObject()).first == 200)
                return engine
            } catch (error: Throwable) {
                child.destroyForcibly()
                throw error
            } finally {
                reader.shutdownNow()
            }
        }
    }
}
