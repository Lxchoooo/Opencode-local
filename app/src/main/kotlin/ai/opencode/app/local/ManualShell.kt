package ai.opencode.app.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object ManualShell {
    data class Result(val exit: Int, val text: String)
    suspend fun run(command: String, root: Boolean = false): Result = withContext(Dispatchers.IO) {
        require(command.isNotBlank() && command.length <= 4096 && '\u0000' !in command)
        execute(if (root) listOf("su", "-c", command) else listOf("/system/bin/sh", "-c", command))
    }
    internal suspend fun execute(argv: List<String>, directory: java.io.File? = null): Result = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(argv).directory(directory).redirectErrorStream(true).start()
        process.outputStream.close()
        val reader = Executors.newSingleThreadExecutor()
        val result = reader.submit<String> {
            process.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) { val count = input.read(buffer); if (count < 0) break; if (output.size() < 65536) output.write(buffer, 0, minOf(count, 65536 - output.size())) }
                output.toString("UTF-8")
            }
        }
        try {
            // The timeout below is only for inherited pipes after the command has exited.
            val exit = runInterruptible { process.waitFor() }
            Result(exit, runInterruptible { result.get(2, TimeUnit.SECONDS) })
        } finally {
            if (process.isAlive) process.destroyForcibly()
            result.cancel(true)
            reader.shutdownNow()
            runCatching { process.inputStream.close() }
        }
    }
}
