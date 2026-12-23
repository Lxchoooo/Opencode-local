package ai.opencode.app.local

import ai.opencode.core.io.readUpToCompat

import android.content.Context
import android.content.Intent
import android.widget.Toast
import ai.opencode.app.R
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONObject

/** Private hand-off. No large source text in Binder and no file:// grants. */
internal class ChatPreview(private val context: Context, private val browser: LocalBrowserClient) {
    suspend fun show(language: String, code: String, directory: String?) {
        val id = UUID.randomUUID().toString()
        val file = File(context.cacheDir, "web-$id.src")
        try {
            withContext(Dispatchers.IO) {
                require(code.toByteArray().size <= 2 * 1024 * 1024)
                if (directory != null) require(ChatDirectories(context).approved(File(directory)))
                file.writeText(code)
            }
            browser.execute("local_preview", JSONObject().put("id", id).put("language", language).put("directory", directory))
            context.startActivity(Intent(context, LocalBrowserActivity::class.java))
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { Toast.makeText(context, R.string.local_preview_failure, Toast.LENGTH_LONG).show() }
        finally { withContext(NonCancellable + Dispatchers.IO) { file.delete() } }
    }
}

internal data class PreviewPage(val assets: Map<String,String>) {
    companion object {
        private val reference = Regex("""(?i)<(?:script|link)\b[^>]{0,512}?\b(?:src|href)\s*=\s*["'](?:\./)?([a-z0-9_/-]{1,150}\.(?:js|mjs|css))(?:\?[^"']*)?["']""")
        fun read(context: Context, args: JSONObject): PreviewPage {
            val id = UUID.fromString(args.getString("id"))
            val file = File(context.cacheDir, "web-$id.src")
            require(file.isFile && file.length() <= 2 * 1024 * 1024)
            val root = File(context.noBackupFilesDir, "standalone/projects").canonicalFile
            val folder = args.optString("directory").takeIf { it.startsWith("/") }?.let(::File)?.canonicalFile
                ?.takeIf { it != root && it.isDirectory && it.path == args.optString("directory") }
            return build(args.getString("language"), file.readText(), folder)
        }
        fun build(lang: String, source: String, folder: File?): PreviewPage {
            val assets = linkedMapOf<String,String>()
            val head = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>OpenCode</title>"""
            assets["index.html"] = when (lang) {
                "html" -> source
                "css" -> {
                    assets["style.css"] = source
                    head + """<link rel="stylesheet" href="style.css"><main class="card"><h1>OpenCode</h1><p>Preview</p><input value="123"><button>OK</button></main>"""
                }
                "js" -> {
                    assets["main.js"] = source
                    head + """<style>body{color:#eee;background:#090909;font:16px monospace;padding:16px}pre{white-space:pre-wrap}</style><main id="app"></main><pre id="output"></pre>
                    <script>
                    const printLine=(...args)=>document.getElementById('output').textContent+=args.map(x=>{try{return typeof x==='object'?JSON.stringify(x):String(x)}catch(e){return String(x)}}).join(' ')+'\n';
                    for(const level of ['log','warn','error','info']){const original=console[level].bind(console);console[level]=(...a)=>{original(...a);printLine(...a)}}
                    addEventListener('error', e=>printLine(e.message || 'Error'));
                    addEventListener('unhandledrejection', e=>console.error(String(e.reason)));
                    </script><script type="module" src="main.js"></script>"""
                }
                else -> error("Unsupported preview")
            }
            // Only explicitly referenced public web assets. No directory serving, paths or file APIs.
            if (lang == "html" && folder != null) {
                var left = 3 * 1024 * 1024
                for (ref in reference.findAll(source).take(32)) {
                    val name = ref.groupValues[1]
                    if (name.startsWith('/') || name in assets) continue
                    val asset = File(folder, name)
                    if (asset != asset.canonicalFile || !asset.isFile || asset.length() !in 1..left.toLong()) continue
                    val bytes = asset.inputStream().use { it.readUpToCompat(left + 1) }
                    if (bytes.size > left) break
                    left -= bytes.size
                    assets[name] = String(bytes, Charsets.UTF_8)
                }
            }
            return PreviewPage(assets)
        }
    }
}

/** One immutable snapshot, accessible to the system browser only by its random local URL. */
internal class PreviewServer(val page: PreviewPage) : java.io.Closeable {
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val host = "127.0.0.1:${server.localPort}"
    private val base = "/${UUID.randomUUID()}/"
    val url = "http://$host${base}index.html"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val slots = java.util.concurrent.Semaphore(6)
    init {
        scope.launch {
            while (isActive && !server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                if (!slots.tryAcquire()) { client.close(); continue }
                launch {
                    try { runCatching { client.use { serve(it) } } }
                    finally { slots.release() }
                }
            }
        }
    }
    private fun serve(socket: Socket) {
        socket.soTimeout = 3000
        val input = socket.getInputStream().buffered()
        var remaining = 16384
        fun line(): String = buildString {
            while (--remaining > 0) {
                val b = input.read()
                if (b == 10) return@buildString
                require(b >= 0)
                if (b != 13) append(b.toChar())
            }
            error("Header limit")
        }
        val request = line().split(' ')
        var validHost = false
        while (true) {
            val header = line()
            if (header.isEmpty()) break
            if (header.startsWith("Host:", true)) validHost = header.substringAfter(':').trim() == host
        }
        val path = request.getOrNull(1).orEmpty().substringBefore('?')
        val key = path.removePrefix(base)
        val data = if (validHost && request.first() == "GET" && path.startsWith(base)) page.assets[key] else null
        val type = when (key.substringAfterLast('.').lowercase()) {
            "html" -> "text/html"
            "css" -> "text/css"
            else -> "text/javascript"
        }
        val body = data?.toByteArray() ?: ByteArray(0)
        val status = if (data == null) "404 Not Found" else "200 OK"
        val policy = "default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"
        socket.getOutputStream().buffered().apply {
            write(("HTTP/1.1 $status\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${body.size}\r\n" +
                "Connection: close\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nContent-Security-Policy: $policy\r\n\r\n").toByteArray())
            write(body)
            flush()
        }
    }
    override fun close() { server.close(); scope.cancel() }
}
