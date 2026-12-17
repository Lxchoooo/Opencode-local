package ai.opencode.app.local

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.locks.ReentrantLock

/** A project becomes visible only after the entire source tree has been copied and validated. */
internal class WorkspaceImport(private val storage: File, private val limits: Limits = Limits()) {
    data class Entry(val id: String, val name: String, val directory: Boolean)
    interface Source {
        fun forEachChild(parent: String, visit: (Entry) -> Unit)
        fun open(id: String): InputStream
    }

    data class Limits(val entries: Int = 10_000, val bytes: Long = 256L * 1024 * 1024, val depth: Int = 32)
    data class Result(val directory: File, val files: Int, val folders: Int, val bytes: Long)
    class LimitExceeded : IOException()
    class InvalidTree : IOException()

    fun copy(source: Source, rootId: String, checkCancelled: () -> Unit = {}): Result {
        val base = storage.canonicalFile.toPath()
        val projects = privateDirectory(base.resolve("projects"))
        return withImportLock(base, checkCancelled) {
            val staging = privateDirectory(base.resolve("project-import-staging"))
            removeInterruptedCopies(staging, checkCancelled)
            copyLocked(source, rootId, projects, staging, checkCancelled)
        }
    }

    private fun copyLocked(
        source: Source,
        rootId: String,
        projects: Path,
        staging: Path,
        checkCancelled: () -> Unit,
    ): Result {
        checkCancelled()
        val pending = Files.createTempDirectory(staging, "copy-")
        val directoriesSeen = HashSet<String>()
        val buffer = ByteArray(64 * 1024)
        var entries = 0
        var files = 0
        var folders = 0
        var bytes = 0L
        var moved = false

        fun walk(parent: String, directory: Path, depth: Int) {
            checkCancelled()
            if (depth >= limits.depth) throw LimitExceeded()
            if (parent.isEmpty() || !directoriesSeen.add(parent)) throw InvalidTree()
            source.forEachChild(parent) { child ->
                checkCancelled()
                if (++entries > limits.entries) throw LimitExceeded()
                if (child.id.isEmpty() || !validName(child.name)) throw InvalidTree()
                val target = directory.resolve(child.name)
                if (Files.exists(target, NOFOLLOW_LINKS)) throw InvalidTree()
                if (child.directory) {
                    Files.createDirectory(target)
                    walk(child.id, target, depth + 1)
                    folders++
                } else {
                    source.open(child.id).use { input ->
                        Files.newOutputStream(target, CREATE_NEW, WRITE).use { output ->
                            while (true) {
                                checkCancelled()
                                val n = input.read(buffer)
                                if (n < 0) break
                                if (n == 0) throw InvalidTree()
                                if (n.toLong() > limits.bytes - bytes) throw LimitExceeded()
                                output.write(buffer, 0, n)
                                bytes += n
                            }
                        }
                    }
                    files++
                }
            }
        }

        try {
            walk(rootId, pending, 0)
            val destination = projects.resolve("import-" + UUID.randomUUID())
            if (Files.exists(destination, NOFOLLOW_LINKS)) throw IOException("Import destination already exists")
            checkCancelled()
            // Do not fall back: an interrupted non-atomic copy could publish an incomplete project.
            Files.move(pending, destination, ATOMIC_MOVE)
            moved = true
            return Result(destination.toFile(), files, folders, bytes)
        } finally {
            if (!moved) runCatching { deleteStagingTree(pending) }
        }
    }

    private fun <T> withImportLock(base: Path, checkCancelled: () -> Unit, action: () -> T): T {
        // POSIX locks are process scoped. Keep one open lock channel per process as well.
        check(!processLock.isHeldByCurrentThread) { "Workspace imports cannot be nested" }
        do {
            checkCancelled()
        } while (!processLock.tryLock(50, MILLISECONDS))
        try {
            // Keep this inode at a stable path and never follow a symlink for the lock.
            return FileChannel.open(base.resolve("project-import.lock"), CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
                checkCancelled()
                var lock = channel.tryLock()
                while (lock == null) {
                    Thread.sleep(50)
                    checkCancelled()
                    lock = channel.tryLock()
                }
                lock.use { action() }
            }
        } finally {
            processLock.unlock()
        }
    }

    private fun removeInterruptedCopies(staging: Path, checkCancelled: () -> Unit) {
        // A process kill releases both locks but can leave an unpublished private directory.
        // A different import cannot have a live stage while both locks are held here.
        Files.newDirectoryStream(staging).use { children ->
            for (child in children) {
                checkCancelled()
                if (tempCopyName.matches(child.fileName.toString()) && Files.isDirectory(child, NOFOLLOW_LINKS)) {
                    deleteStagingTree(child, checkCancelled)
                }
            }
        }
    }

    private fun privateDirectory(path: Path): Path {
        Files.createDirectories(path)
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw IOException("Invalid project storage")
        return path
    }

    private fun validName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it == '\u0000' }

    private fun deleteStagingTree(path: Path, checkCancelled: () -> Unit = {}) {
        // The default visitor does not follow symlinks.
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled()
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled()
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                checkCancelled()
                Files.deleteIfExists(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private companion object {
        val processLock = ReentrantLock()
        // Android/OpenJDK createTempDirectory appends a decimal random long.
        val tempCopyName = Regex("copy-[0-9]{1,20}")
    }
}
