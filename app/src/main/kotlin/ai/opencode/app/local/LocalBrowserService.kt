package ai.opencode.app.local

import ai.opencode.core.dependencies.dependency
import android.app.Service
import android.content.Intent
import android.os.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class LocalBrowserService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mutex = Mutex()
    private var client: Messenger? = null
    private val runtime by lazy { dependency(LocalBrowserRuntime) }
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.what != LocalBrowserClient.REQUEST) false
        else {
            val reply = message.replyTo; client = reply
            val bundle = Bundle(message.data)
            scope.launch {
                val result = try { mutex.withLock { runtime.execute(bundle.getString("method").orEmpty(), JSONObject(bundle.getString("args") ?: "{}")) } }
                catch (_: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    JSONObject().put("error", "A operação do navegador excedeu o tempo limite")
                }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { JSONObject().put("error", BrowserDiagnosticPrivacy.errorText(e.message)) }
                runCatching { reply.send(Message.obtain(null, LocalBrowserClient.REQUEST).apply { data = Bundle().apply { putString("id", bundle.getString("id")); putString("result", result.toString()) } }) }
            }
            true
        }
    })
    override fun onCreate() {
        super.onCreate()
        runtime.onRelease = { runCatching { client?.send(Message.obtain(null, LocalBrowserClient.CLOSED)) }; stopSelf() }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
    override fun onBind(intent: Intent?): IBinder = messenger.binder
    override fun onDestroy() {
        runtime.destroy(); scope.cancel(); super.onDestroy()
        if (android.app.Application.getProcessName().endsWith(":browser")) Handler(Looper.getMainLooper()).postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 300)
    }
}
