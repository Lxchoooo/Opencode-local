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
        val duration: Long? = null, val completed: Boolean? = null, val cancelled:Boolean = false)
    private data class Active(val name:String, val request:Any?, val job:kotlinx.coroutines.Job)
    private val running = java.util.concurrent.ConcurrentHashMap<String,Active>()
    fun register(entry:Entry, request:Any?, job:kotlinx.coroutines.Job) {
        running[entry.id] = Active(entry.name,request,job)
    }
    fun cancel(id:String) { running[id]?.job?.cancel() }
    fun cancelRequest(id:Any) { running.values.filter { it.request==id }.forEach { it.job.cancel() } }
    fun revoke(vararg names:String) { running.values.filter { it.name in names }.forEach { it.job.cancel() } }
    private val rows = MutableStateFlow<List<Entry>>(emptyList())
    val tasks = rows.asStateFlow()
    fun start(name: String): Entry = Entry(name).also { entry ->
        rows.update { list -> listOf(entry) + list.filter { it.completed==null } + list.filter { it.completed!=null }.take(47) }
    }
    fun end(entry: Entry?, completed: Boolean) {
        if (entry == null) return
        val result = entry.copy(cancelled=running.remove(entry.id)?.job?.isCancelled==true, completed = completed, duration = SystemClock.elapsedRealtime() - entry.start)
        rows.update { list -> list.map { if (it.id == entry.id) result else it } }
    }
}
