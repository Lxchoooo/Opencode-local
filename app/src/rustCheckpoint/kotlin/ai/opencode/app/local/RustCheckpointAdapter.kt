package ai.opencode.app.local

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Isolated, explicitly enabled test harness. Never invokes agent tools. */
internal class RustCheckpointAdapter private constructor(
    private val privateBase: File,
    private val executable: File,
) {
    data class Scope(val workspace: String, val task: String) {
        init {
            require(ID.matches(workspace) && ID.matches(task)) { "Invalid checkpoint scope" }
        }
    }

    enum class Action(val argument: String, val operation: Boolean = false) {
        Init("init"), Status("status"), Start("start", true), Recover("recover"),
        ConfirmApplied("confirm-applied", true), ConfirmNotApplied("confirm-not-applied", true),
        Complete("complete"), Cancel("cancel"),
    }

    enum class Phase { Ready, InFlight, NeedsReview, Completed, Cancelled }
    data class Snapshot(val phase: Phase, val lastOperation: ULong)

    class Unavailable : IOException("Checkpoint unavailable or result uncertain; do not retry automatically")

    // Worker thread only. Inspect a failed write, never replay it here.
    fun run(scope: Scope, action: Action, operation: ULong? = null): Snapshot {
        require((operation != null) == action.operation && operation != 0uL) { "Invalid checkpoint operation" }
        val storage = File(privateBase, "rust-checkpoint-fixture-v1")
        if (action == Action.Init && !storage.isDirectory && !storage.mkdir() && !storage.isDirectory) {
            throw Unavailable()
        }
        if (!storage.isDirectory || storage.canonicalFile != storage) throw Unavailable()
        val journal = File(storage, scope.workspace + "-" + scope.task + ".journal")
        val argv = mutableListOf(executable.path, "checkpoint-bound", journal.path, scope.workspace, scope.task, action.argument)
        if (operation != null) argv += operation.toString()
        val process = try {
            ProcessBuilder(argv).directory(privateBase).redirectErrorStream(true).start()
        } catch (_: IOException) {
            throw Unavailable()
        }
        try {
            process.outputStream.close()
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0) throw Unavailable()
            val text = process.inputStream.use { input ->
                val response = ByteArray(512)
                var used = 0
                while (used < response.size) {
                    val count = input.read(response, used, response.size - used)
                    if (count < 0) break
                    used += count
                }
                if (used == response.size) throw Unavailable()
                response.decodeToString(endIndex = used, throwOnInvalidSequence = true)
            }
            return parse(text)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw Unavailable()
        } catch (failure: IOException) {
            if (failure is Unavailable) throw failure
            throw Unavailable()
        } finally {
            if (process.isAlive) process.destroyForcibly()
            runCatching { process.inputStream.close() }
        }
    }

    companion object {
        private val ID = Regex("[0-9a-f]{32}")
        private val RESPONSE = Regex("""phase=(Ready|Completed|Cancelled|InFlight \{ id: ([1-9][0-9]*) \}|NeedsReview \{ id: ([1-9][0-9]*) \})\nlast_operation=(0|[1-9][0-9]*)\n""")

        fun open(context: Context, enabled: Boolean): RustCheckpointAdapter? {
            if (!enabled) return null
            val nativeDir = File(context.applicationInfo.nativeLibraryDir).canonicalFile
            val native = File(nativeDir, "libocrustcheckpoint.so")
            if (native.canonicalFile != native || !native.isFile || !native.canExecute()) throw Unavailable()
            return RustCheckpointAdapter(context.noBackupFilesDir.canonicalFile, native)
        }

        internal fun parse(text: String): Snapshot {
            val match = RESPONSE.matchEntire(text) ?: throw Unavailable()
            val (phase, active, uncertain, last) = match.destructured
            val operation = last.toULongOrNull() ?: throw Unavailable()
            val pending = active.ifEmpty { uncertain }
            if (pending.isNotEmpty() && pending.toULongOrNull() != operation) throw Unavailable()
            return Snapshot(Phase.valueOf(phase.substringBefore(' ')), operation)
        }
    }
}
