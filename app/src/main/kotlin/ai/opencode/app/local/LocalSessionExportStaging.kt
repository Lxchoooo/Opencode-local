package ai.opencode.app.local

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.FileTime
import java.util.UUID

/** One-use private JSON exports held while Android's document picker owns the screen. */
internal class LocalSessionExportStaging(
    cacheDirectory: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val directory = File(cacheDirectory.canonicalFile, "session-json-exports").toPath()

    class Unavailable : IOException()
    class Full : IOException()

    fun stage(input: InputStream): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        val draft = path(id, "part")
        synchronized(lock) {
            Files.createDirectories(directory)
            if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw Unavailable()
            pruneLocked()
            if (managedFilesLocked().size >= maxPending) throw Full()
            Files.createFile(draft)
        }
        try {
            Files.newOutputStream(draft, NOFOLLOW_LINKS, WRITE).use { output ->
                LocalSessionTransfer.write(input, output)
            }
            if (Files.size(draft) !in 1L..LocalSessionTransfer.MaxBytes.toLong()) throw Unavailable()
            Files.setLastModifiedTime(draft, FileTime.fromMillis(now()))
            synchronized(lock) { Files.move(draft, path(id, "json"), ATOMIC_MOVE) }
            return id
        } finally {
            Files.deleteIfExists(draft)
        }
    }

    fun deliver(id: String, openDestination: () -> OutputStream) {
        if (!isTicket(id)) throw Unavailable()
        val pending = path(id, "json")
        val sending = path(id, "sending")
        synchronized(lock) {
            if (!Files.isDirectory(directory, NOFOLLOW_LINKS) ||
                !Files.isRegularFile(pending, NOFOLLOW_LINKS) ||
                expired(Files.getLastModifiedTime(pending, NOFOLLOW_LINKS)) ||
                Files.size(pending) !in 1L..LocalSessionTransfer.MaxBytes.toLong()
            ) throw Unavailable()
            Files.setLastModifiedTime(pending, FileTime.fromMillis(now()))
            Files.move(pending, sending, ATOMIC_MOVE)
        }

        try {
            Files.newInputStream(sending, NOFOLLOW_LINKS).use { input ->
                openDestination().use { output -> LocalSessionTransfer.write(input, output) }
            }
        } finally {
            Files.deleteIfExists(sending)
        }
    }

    fun discard(id: String) {
        if (!isTicket(id)) return
        synchronized(lock) {
            if (Files.isDirectory(directory, NOFOLLOW_LINKS)) Files.deleteIfExists(path(id, "json"))
        }
    }

    fun prune() = synchronized(lock) {
        if (Files.isDirectory(directory, NOFOLLOW_LINKS)) pruneLocked()
    }

    private fun pruneLocked() {
        for (file in managedFilesLocked()) {
            if (expired(Files.getLastModifiedTime(file, NOFOLLOW_LINKS))) Files.deleteIfExists(file)
        }
    }

    private fun managedFilesLocked() = Files.newDirectoryStream(directory).use { entries ->
        entries.filter { entry -> namePattern.matches(entry.fileName.toString()) && Files.isRegularFile(entry, NOFOLLOW_LINKS) }
    }

    private fun expired(time: FileTime): Boolean {
        val timestamp = time.toMillis()
        val currentTime = now()
        return timestamp <= 0 || timestamp < currentTime - retention || timestamp > currentTime + retention
    }

    private fun path(id: String, suffix: String) = directory.resolve("$id.$suffix")

    companion object {
        private val lock = Any()
        private val ticketPattern = Regex("[0-9a-f]{32}")
        private val namePattern = Regex("[0-9a-f]{32}\\.(json|part|sending)")
        private const val maxPending = 4
        private const val retention = 24L * 60 * 60 * 1000

        fun isTicket(value: String) = ticketPattern.matches(value)
    }
}
