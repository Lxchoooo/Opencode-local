package ai.opencode.app.local

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Only proof of local su, independent of the ADB connection and its identity. */
internal class RootAccessProbe(
    private val timeoutMs: Long = 12000,
    private val checkUid: suspend () -> ManualShell.Result = {
        ManualShell.run("/system/bin/id -u", root = true)
    },
) {
    private val guard = Mutex()
    @Volatile var verified = false
        private set

    suspend fun refresh(): Boolean = guard.withLock {
        verified = false
        val result = try {
            withTimeoutOrNull(timeoutMs) { checkUid() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { null }
        verified = result != null && result.exit == 0 && result.text.trim() == "0"
        verified
    }

    fun enabled(preference: Boolean?): Boolean = verified && preference != false
}
