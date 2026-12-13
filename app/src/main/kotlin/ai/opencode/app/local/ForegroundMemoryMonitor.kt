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
        fun append(snapshot:JSONObject):History {
            val rows=snapshot.getJSONArray("processes")
            val engine=(0 until rows.length()).map { rows.getJSONObject(it) }.firstOrNull { it.optString("role")=="engine" }
            val sample=Reading(snapshot.getLong("timestampMs"),snapshot.optLong("partialPssKiB",-1).takeIf { it>0 },
                engine?.optLong("pssKiB",-1)?.takeIf { it>0 },snapshot.getInt("measuredPssProcesses"),snapshot.getInt("observedProcesses"))
            return History(points.takeLast(59)+sample,snapshot.toString(2))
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
