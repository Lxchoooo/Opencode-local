package ai.opencode.app.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object ManualShell {
    data class Result(val exit: Int, val text: String)
    suspend fun run(command: String, root: Boolean = false): Result = withContext(Dispatchers.IO) {
        require(command.isNotBlank() && command.length <= 4096 && '\u0000' !in command)
        val process = ProcessBuilder(if (root) listOf("su", "-c", command) else listOf("/system/bin/sh", "-c", command))
            .redirectErrorStream(true).start()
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
            check(process.waitFor(30, TimeUnit.SECONDS)) { "Tempo limite de 30 s; comando interrompido" }
            Result(process.exitValue(), result.get(2, TimeUnit.SECONDS))
        } finally {
            process.destroyForcibly(); process.inputStream.close(); result.cancel(true); reader.shutdownNow()
        }
    }
}
