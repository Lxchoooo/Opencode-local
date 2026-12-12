package ai.opencode.app.local

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Bounded real PSS snapshot. No root request or hidden background polling. All sizes are KiB. */
object LocalMemorySnapshot {
    internal data class Sample(val started:Long,val ticks:Long,val time:Long)
    private val previous=mutableMapOf<Int,Sample>()
    internal fun sample(stat:String,time:Long):Sample {
        // The process name may itself contain spaces and parentheses.
        val parts=stat.substringAfterLast(") ").split(' ')
        return Sample(parts[19].toLong(),parts[11].toLong()+parts[12].toLong(),time)
    }
    internal fun percent(old:Sample?,next:Sample,hz:Long):Double? {
        if(old==null || old.started!=next.started || hz<=0 || next.ticks<old.ticks) return null
        val elapsed=next.time-old.time
        if(elapsed !in 500L..60000L) return null
        return (next.ticks-old.ticks)*100000.0/(hz*elapsed)
    }
    @Synchronized fun capture(context: Context, enginePid: Long?): JSONObject {
        val ui = Process.myPid()
        val uid = Process.myUid()
        val engine = enginePid?.takeIf { it in 1..Int.MAX_VALUE }?.toInt()
        val pids = linkedSetOf(ui).apply { if (engine != null) add(engine) }
        File("/proc").listFiles()?.asSequence()?.mapNotNull { it.name.toIntOrNull() }
            ?.take(4096)?.forEach { pid ->
                if (pids.size < 64 && runCatching {
                    File("/proc/$pid/status").useLines { lines ->
                        lines.firstOrNull { it.startsWith("Uid:") }?.substringAfter(':')?.trim()?.substringBefore('\t')?.substringBefore(' ')?.toIntOrNull() == uid
                    }
                }.getOrDefault(false)) pids.add(pid)
            }
        val manager = context.getSystemService(ActivityManager::class.java)
        // Android may expose this app's isolated WebView renderer through its package list.
        val isolated = linkedSetOf<Int>()
        runCatching { manager.runningAppProcesses.orEmpty().filter { process ->
            process.processName.startsWith(context.packageName + ":") || process.pkgList?.contains(context.packageName) == true
        }.forEach { process -> if (pids.size < 64) { pids.add(process.pid); if (process.uid != uid) isolated.add(process.pid) } } }
        val infos = runCatching { manager.getProcessMemoryInfo(pids.toIntArray()) }.getOrNull()
        val rows = JSONArray()
        previous.keys.retainAll(pids)
        val hz=runCatching { android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK) }.getOrDefault(0L)
        var totalPss = 0L
        var measured = 0
        pids.forEachIndexed { index, pid ->
            val status = runCatching { File("/proc/$pid/status").readLines() }.getOrDefault(emptyList())
            fun value(lines: List<String>, key: String): Long? = lines.firstOrNull { it.startsWith("$key:") }
                ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()
            val rollup = runCatching { File("/proc/$pid/smaps_rollup").readLines() }.getOrDefault(emptyList())
            val pss = value(rollup, "Pss") ?: infos?.getOrNull(index)?.totalPss?.takeIf { it > 0 }?.toLong()
            if (pss != null) { totalPss += pss; measured++ }
            val cpu=runCatching {
                val next=sample(File("/proc/$pid/stat").readText(),android.os.SystemClock.elapsedRealtime())
                val old=previous.put(pid,next)
                percent(old,next,hz)
            }.getOrNull()
            rows.put(JSONObject().put("cpuPercentOfCore",cpu ?: JSONObject.NULL).put("pid", pid).put("role", when (pid) { ui -> "ui"; engine -> "engine"; in isolated -> "isolated-renderer"; else -> "app-or-engine-child" })
                .put("pssKiB", pss ?: JSONObject.NULL).put("rssKiB", value(status, "VmRSS") ?: JSONObject.NULL)
                .put("threads", value(status, "Threads") ?: JSONObject.NULL))
        }
        return JSONObject().put("timestampMs", System.currentTimeMillis()).put("unit", "KiB")
            .put("processes", rows).put("measuredPssProcesses", measured).put("observedProcesses", pids.size)
            .put("partialPssKiB", if (measured > 0) totalPss else JSONObject.NULL)
            .put("completePss", measured == pids.size).put("isolatedRendererProcesses", isolated.size).put("scope", "all-observable-app-and-engine-processes").put("note", "Point-in-time snapshot; unavailable values are null. RSS is not additive. Kernel visibility may hide child processes.")
    }
}
