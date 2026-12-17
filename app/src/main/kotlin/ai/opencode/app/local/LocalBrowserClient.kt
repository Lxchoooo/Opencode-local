package ai.opencode.app.local

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import android.content.*
import android.os.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class LocalBrowserClient(private val context: Context) {
    private var remote: Messenger? = null
    private var connected: CompletableDeferred<Unit>? = null
    private var bound = false
    private var reopenAfter = 0L
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val replies = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.what == CLOSED) { release(); true }
        else { val id = message.data.getString("id"); val response = message.data.getString("result") ?: "{}"; pending.remove(id)?.complete(JSONObject(response)); true }
    })
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) { remote = Messenger(binder); connected?.complete(Unit) }
        override fun onServiceDisconnected(name: ComponentName?) { remote = null; connected = CompletableDeferred(); pending.values.forEach { it.completeExceptionally(IllegalStateException("Navegador interrompido; arquivos do projeto foram preservados")) }; pending.clear() }
        override fun onBindingDied(name: ComponentName?) { release() }
    }
    suspend fun execute(method: String, arguments: JSONObject): JSONObject = withContext(Dispatchers.Main) {
        try {
            request(method, arguments)
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            error("A operação do navegador excedeu o tempo limite")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw IllegalStateException(BrowserDiagnosticPrivacy.errorText(error.message))
        }
    }

    private suspend fun request(method: String, arguments: JSONObject): JSONObject {
        if (!bound) {
            val remaining = reopenAfter - SystemClock.elapsedRealtime(); if (remaining > 0) delay(remaining)
            connected = CompletableDeferred()
            bound = context.bindService(Intent(context, LocalBrowserService::class.java), connection, Context.BIND_AUTO_CREATE)
            check(bound) { "Não foi possível iniciar o navegador" }
        }
        if (remote == null) withTimeout(20000) { connected!!.await() }
        val id = UUID.randomUUID().toString(); val result = CompletableDeferred<JSONObject>(); pending[id] = result
        try {
            remote!!.send(Message.obtain(null, REQUEST).apply { replyTo = replies; data = Bundle().apply { putString("id", id); putString("method", method); putString("args", arguments.toString()) } })
            val response = withTimeout(110000) { result.await() }
            check(!response.has("error")) { response.optString("error") }
            if (method == "browser_close") release()
            return response
        } finally { pending.remove(id) }
    }
    private fun release() {
        reopenAfter = SystemClock.elapsedRealtime() + 800
        remote = null
        if (bound) runCatching { context.unbindService(connection) }
        bound = false; connected?.cancel(); connected = null
        pending.values.forEach { it.completeExceptionally(IllegalStateException("Navegador fechado para liberar memória")) }; pending.clear()
    }
    companion object Key : DependencyKey<LocalBrowserClient> {
        const val REQUEST = 1; const val CLOSED = 2
        override val liveValue get() = LocalBrowserClient(dependency(AppContext))
        override val testValue get(): LocalBrowserClient = error("Browser requires explicit injection in tests")
    }
}
