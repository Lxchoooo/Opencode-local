package ai.opencode.app.local

import ai.opencode.core.dependencies.dependency
import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/** Opt-in, process lifetime only. Never capture an Activity or start the engine. */
internal object ForegroundMemoryMonitor {
    data class Reading(val time:Long, val pss:Long?, val engine:Long?, val measured:Int, val observed:Int) {
        val comparable get() = pss!=null && engine!=null && measured==observed && observed>1
    }
    data class History(val points:List<Reading> = emptyList(),val details:String="") {
        // Keep the chart compact. Only scalar readings survive for the longer export window.
        fun p95KiB(): Long? {
            val ordered = points.filter { it.comparable }.mapNotNull { it.pss }.sorted()
            if (ordered.size < 20) return null
            return ordered[(ordered.size * 95 + 99) / 100 - 1]
        }
        fun csv(): String = buildString {
            appendLine("timestamp_ms,visible_pss_kib,engine_pss_kib,measured,observed,comparable")
            for (sample in points) {
                append(sample.time).append(',').append(sample.pss ?: "").append(',')
                append(sample.engine ?: "").append(',').append(sample.measured).append(',')
                append(sample.observed).append(',').appendLine(sample.comparable)
            }
        }
        fun append(snapshot:JSONObject):History {
            val rows=snapshot.getJSONArray("processes")
            val engine=(0 until rows.length()).map { rows.getJSONObject(it) }.firstOrNull { it.optString("role")=="engine" }
            val sample=Reading(snapshot.getLong("timestampMs"),snapshot.optLong("partialPssKiB",-1).takeIf { it>0 },
                engine?.optLong("pssKiB",-1)?.takeIf { it>0 },snapshot.getInt("measuredPssProcesses"),snapshot.getInt("observedProcesses"))
            return History(points.takeLast(180)+sample,snapshot.toString(2))
        }
    }

    private val samples=MutableStateFlow(History())
    val history=samples.asStateFlow()
    private val enabled=MutableStateFlow(false)
    val running=enabled.asStateFlow()
    private var worker:Job?=null

    fun clear() { samples.value=History() }

    suspend fun measure(context:Context) {
        val result=withContext(Dispatchers.IO) {
            LocalMemorySnapshot.capture(context.applicationContext,dependency(LocalEngineClient).pid())
        }
        samples.update { it.append(result) }
        val reading = samples.value.points.lastOrNull()
        withContext(Dispatchers.IO) {
            runCatching { MemoryBudget.refresh(context.applicationContext, reading?.takeIf { it.comparable }?.pss) }
        }
    }

    @androidx.annotation.MainThread
    fun enable(context:Context,on:Boolean) {
        if(enabled.value==on) return
        worker?.cancel()
        worker=null
        enabled.value=on
        if(!on) return
        val app=context.applicationContext
        val owner=ProcessLifecycleOwner.get()
        worker=owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while(isActive) {
                    try { measure(app) }
                    catch(e:CancellationException) { throw e }
                    catch(_:Exception) { enabled.value=false; this@launch.cancel(); return@repeatOnLifecycle }
                    delay(10_000)
                }
            }
        }
    }
}
