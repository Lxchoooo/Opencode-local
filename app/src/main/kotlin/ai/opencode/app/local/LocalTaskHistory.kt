package ai.opencode.app.local

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/** Local metadata only. No command, page content, URL or tool result is stored. */
object LocalTaskHistory {
    data class Entry(val name: String, val id: String = UUID.randomUUID().toString(),
        val at: Long = System.currentTimeMillis(), val start: Long = SystemClock.elapsedRealtime(),
        val duration: Long? = null, val completed: Boolean? = null)
    private val rows = MutableStateFlow<List<Entry>>(emptyList())
    val tasks = rows.asStateFlow()
    fun start(name: String): Entry = Entry(name).also { entry ->
        rows.update { list -> (listOf(entry) + list).take(48) }
    }
    fun end(entry: Entry?, completed: Boolean) {
        if (entry == null) return
        val result = entry.copy(completed = completed, duration = SystemClock.elapsedRealtime() - entry.start)
        rows.update { list -> list.map { if (it.id == entry.id) result else it } }
    }
}
