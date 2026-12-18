package ai.opencode.app.local

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Holds a private, uncommitted copy while the person checks the summary. */
internal class RustArchiveImport private constructor(
    private val channel: FileChannel,
    private val draft: File,
    private val destination: File,
    val digest: String,
    val sessions: Long,
    val messages: Long,
) : Closeable {
    fun confirm() {
        check(channel.isOpen && !destination.exists())
        Files.move(draft.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        close()
    }

    override fun close() {
        if (channel.isOpen) {
            try {
                if (draft.exists()) draft.deleteRecursively()
            } finally {
                channel.close()
            }
        }
    }

    companion object {
        val names = setOf("backup.sqlite", "archive-v1.sqlite")
        private const val maxBytes = 128L * 1024 * 1024

        fun stage(base: File, executable: File, source: (String) -> InputStream): RustArchiveImport {
            require(base.canonicalFile == base && executable.canonicalFile == executable && executable.canExecute())
            val destination = File(base, "session-archive-v1")
            val draft = File(base, ".session-archive-pending")
            val channel = FileChannel.open(File(base, ".session-archive-lock").toPath(),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            var ownsDraft = false
            try {
                check(channel.tryLock() != null && !destination.exists())
                check(draft.canonicalFile == draft)
                ownsDraft = true
                if (draft.exists()) check(draft.deleteRecursively())
                check(draft.mkdir())
                val sha = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(65536)
                for (name in names) {
                    source(name).use { input ->
                        FileOutputStream(File(draft, name)).use { output ->
                            var size = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count == -1) break
                                size += count
                                require(count > 0 && size <= maxBytes)
                                if (name == "backup.sqlite") sha.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                            }
                            require(size > 0)
                            output.fd.sync()
                        }
                    }
                }
                val builder = ProcessBuilder(executable.path, "--verify-archive", draft.path).directory(base)
                builder.environment().clear()
                val process = builder.start()
                val result = try {
                    process.outputStream.close()
                    check(process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0)
                    JSONObject(process.inputStream.bufferedReader().use { it.readText() })
                } finally {
                    if (process.isAlive) process.destroyForcibly()
                }
                val digest = sha.digest().joinToString("") { "%02x".format(it) }
                check(result.getString("digest") == digest)
                return RustArchiveImport(channel, draft, destination, digest, result.getLong("sessions"), result.getLong("messages"))
            } catch (error: Throwable) {
                try {
                    if (ownsDraft) draft.deleteRecursively()
                } finally {
                    channel.close()
                }
                throw error
            }
        }
    }
}
