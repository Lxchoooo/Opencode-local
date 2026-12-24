package ai.opencode.app.local

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rikka.shizuku.Shizuku
import kotlin.system.exitProcess

// This service is started by Shizuku, never exported as an Android component.
class ChatShellService : IChatShell.Stub() {
    override fun destroy() = exitProcess(0)
    override fun runCommand(script: String): String {
        check(android.os.Process.myUid() == 2000)
        require(script.length in 1..4096)
        val p = ProcessBuilder("/system/bin/sh","-c",script).redirectErrorStream(true).start()
        try {
            p.outputStream.close()
            val tail = StringBuilder()
            p.inputStream.bufferedReader().use { input ->
                val buf = CharArray(4096)
                while (true) {
                    val count = input.read(buf)
                    if (count < 0) break
                    tail.append(buf,0,count)
                    if (tail.length > 65536) tail.delete(0,tail.length-65536)
                }
            }
            return tail.toString()
        } finally { p.destroyForcibly() }
    }
}

internal object ShizukuLink {
    private val lock = Mutex()
    fun ready() = runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == 0 && Shizuku.getUid() == 2000 }.getOrDefault(false)
    suspend fun execute(context: Context, script: String, allowed: () -> Boolean): String = lock.withLock {
        check(allowed() && ready()) { "Abra Shizuku e root e autorize o Shizuku no modo ADB." }
        val result = CompletableDeferred<IChatShell>()
        val args = Shizuku.UserServiceArgs(ComponentName(context,ChatShellService::class.java))
            .daemon(false).processNameSuffix("oc_chat").version(ai.opencode.app.BuildConfig.VERSION_CODE)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                result.complete(IChatShell.Stub.asInterface(binder))
            }
            override fun onServiceDisconnected(name: ComponentName) {
                result.completeExceptionally(IllegalStateException("Shizuku desconectado"))
            }
        }
        try {
            Shizuku.bindUserService(args,connection)
            val remote = withTimeout(12000) { result.await() }
            withContext(Dispatchers.IO) {
                check(allowed() && ready())
                remote.runCommand(script)
            }
        } finally { runCatching { Shizuku.unbindUserService(args,connection,true) } }
    }
}
