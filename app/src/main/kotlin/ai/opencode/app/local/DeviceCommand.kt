package ai.opencode.app.local

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import org.json.JSONObject
import java.util.UUID

/** Only the inner shell runs user code. The outer shell checks its identity and witnesses its return code. */
internal class DeviceCommand(val route: String, command: String) {
    private val expected = when (route) {
        "adb", "shizuku" -> 2000
        "root", "adb_root" -> 0
        else -> error("Unknown route. Choose adb, root or adb_root.")
    }
    private val marker = "OC_" + UUID.randomUUID().toString().replace("-", "")
    val script: String
    init {
        require(command.isNotBlank() && command.length <= 4096 && '\u0000' !in command)
        val literal = command.replace("'", "'\\''")
        script = """u=${'$'}(/system/bin/id -u) || exit 126
r=126
if [ "${'$'}u" = "$expected" ]; then
  /system/bin/sh -c '$literal'
  r=${'$'}?
fi
printf '\n$marker:%s:%s\n' "${'$'}u" "${'$'}r"
"""
        require(script.length <= 4096) { "Command too long after quoting. Shorten it." }
    }

    fun receipt(output: String, transportExit: Int? = null): JSONObject {
        val tail = Regex("""\r?\n$marker:([0-9]+):([0-9]{1,3})\r?\n?(?=(?:\r?\n\[(?:Prévia|Saída parcial) · [^\r\n]+])?\z)""")
            .find(output, (output.length - 2048).coerceAtLeast(0))
        val uid = tail?.groupValues?.get(1)?.toIntOrNull()
        val exit = tail?.groupValues?.get(2)?.toIntOrNull()?.takeIf { it in 0..255 }
        val status = when {
            transportExit != null && transportExit != 0 -> "transport_failed"
            uid == null || exit == null -> "unknown"
            uid != expected -> "uid_refused"
            exit != 0 -> "command_failed"
            else -> "completed"
        }
        return JSONObject().put("route", route).put("status", status).put("ok", status == "completed")
            .put("uid", uid ?: JSONObject.NULL).put("exit", if (uid == expected && exit != null) exit else JSONObject.NULL)
            .put("transportExit", transportExit).put("retryAutomatically", false)
            .put("output", if (tail != null) output.removeRange(tail.range) else output)
    }

    companion object {
        fun diagnostic(name: String): String = when (name) {
            "identity" -> "/system/bin/id"
            "display" -> "wm size && wm density"
            "storage" -> "df -k /data"
            "memory" -> "head -n 8 /proc/meminfo"
            "battery" -> "dumpsys battery"
            "thermal" -> "dumpsys thermalservice"
            else -> error("Choose identity, display, storage, memory, battery or thermal.")
        }
        fun overview(context: Context): JSONObject {
            val manager = context.getSystemService(ActivityManager::class.java)
            val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
            val power = context.getSystemService(PowerManager::class.java)
            val battery = context.getSystemService(BatteryManager::class.java)
            val metrics = context.resources.displayMetrics
            return JSONObject().put("route", "app").put("sdk", Build.VERSION.SDK_INT)
                .put("ramTotalMiB", memory.totalMem shr 20).put("ramAvailableMiB", memory.availMem shr 20)
                .put("lowMemory", memory.lowMemory).put("lowRamDevice", manager.isLowRamDevice)
                .put("budget", MemoryBudget.level.value.name).put("storageFreeMiB", context.filesDir.usableSpace shr 20)
                .put("batteryPercent", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 })
                .put("batterySaver", power.isPowerSaveMode).put("thermalStatus", power.currentThermalStatus)
                .put("appWidthPx", metrics.widthPixels).put("appHeightPx", metrics.heightPixels)
        }
    }
}
