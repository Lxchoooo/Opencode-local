package ai.opencode.app.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object ManualShell {
    data class Result(val exit: Int, val text: String)
    private val isolatedShell by lazy {
        val toolbox=java.io.File("/system/bin/toybox")
        toolbox.canExecute() && runCatching {
            ProcessBuilder(toolbox.path,"setsid","/system/bin/true").start().let { probe ->
                try {probe.waitFor()==0} finally {
                    probe.inputStream.close();probe.errorStream.close();probe.outputStream.close()
                }
            }
        }.getOrDefault(false)
    }
    suspend fun run(command: String, root: Boolean = false): Result = withContext(Dispatchers.IO) {
        require(command.isNotBlank() && command.length <= 4096 && '\u0000' !in command)
        execute(if (root) listOf("su", "-c", command) else listOf("/system/bin/sh", "-c", command))
    }
    internal suspend fun execute(argv: List<String>, directory: java.io.File? = null): Result = withContext(Dispatchers.IO) {
        val grouped=argv.firstOrNull()=="/system/bin/sh" && isolatedShell
        val command=if(grouped) listOf("/system/bin/toybox","setsid","/system/bin/sh","-c","printf '%s\\n' \"\$\$\"; IFS= read -r gate || exit 125; exec \"\$@\"","opencode-shell")+argv else argv
        val process = ProcessBuilder(command).directory(directory).redirectErrorStream(true).start()
        var completed=false
        val lifecycle=Any()
        var stopping=false
        var leader=0
        if(!grouped) process.outputStream.close()
        val reader = Executors.newSingleThreadExecutor()
        val result = reader.submit<String> {
            process.inputStream.use { input ->
                if(grouped) {
                    val prefix=StringBuilder()
                    while(true) {
                        val ch=input.read()
                        check(ch>=0) { "Shell session did not start" }
                        if(ch==10)break
                        require(ch in 48..57 && prefix.length<12)
                        prefix.append(ch.toChar())
                    }
                    synchronized(lifecycle) {
                        leader=prefix.toString().toInt().also {require(it>1)}
                        check(!stopping) { "Shell cancelled" }
                        process.outputStream.write("start\n".toByteArray())
                        process.outputStream.close()
                    }
                }
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) { val count = input.read(buffer); if (count < 0) break; if (output.size() < 65536) output.write(buffer, 0, minOf(count, 65536 - output.size())) }
                output.toString("UTF-8")
            }
        }
        try {
            // The timeout below is only for inherited pipes after the command has exited.
            val exit = runInterruptible { process.waitFor() }
            Result(exit, runInterruptible { result.get(2, TimeUnit.SECONDS) }).also { completed=true }
        } finally {
            synchronized(lifecycle) {
                stopping=true
                if(grouped && !completed && leader>1) runCatching {
                    android.system.Os.kill(-leader,android.system.OsConstants.SIGKILL)
                }
                if (process.isAlive) process.destroyForcibly()
            }
            result.cancel(true)
            reader.shutdownNow()
            runCatching { process.inputStream.close() }
        }
    }
}
