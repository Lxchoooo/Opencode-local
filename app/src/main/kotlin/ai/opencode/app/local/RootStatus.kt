package ai.opencode.app.local

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** A transient proof for one explicit route. Never cache credentials or raw shell output. */
internal class RootStatus(private val timeoutMs: Long = 12000) {
    private val pending = Mutex()

    suspend fun check(
        route: String,
        allowed: () -> Boolean,
        connected: () -> Boolean,
        limited: () -> Boolean,
        run: suspend (DeviceCommand) -> JSONObject,
    ): JSONObject {
        require(route == "root" || route == "adb_root")
        fun result(state: String): JSONObject {
            val granted = allowed()
            val restricted = limited()
            val status = when {
                !granted -> "disabled"
                route == "adb_root" && !connected() -> "disconnected"
                else -> state
            }
            val verified = status == "verified"
            return JSONObject().put("route", route).put("status", status)
                .put("chatAllowed", granted).put("rootVerified", verified)
                .put("uid", if (verified) 0 else JSONObject.NULL)
                .put("exit", if (verified) 0 else JSONObject.NULL)
                .put("diagnosticsOnly", restricted).put("shellAvailable", verified && !restricted)
                .put("checkedAtMs", System.currentTimeMillis()).put("retryAutomatically", false)
        }
        if (!allowed()) return result("disabled")
        if (route == "adb_root" && !connected()) return result("disconnected")
        if (!pending.tryLock()) return result("busy")
        return try {
            val proof = withTimeoutOrNull(timeoutMs) {
                run(DeviceCommand(route, "/system/bin/id -u"))
            } ?: return result("timeout")
            val confirmed = proof.optBoolean("ok") && proof.optString("status") == "completed" &&
                proof.optInt("uid",-1) == 0 && proof.optInt("exit",-1) == 0 &&
                proof.optString("route") == route && proof.optString("output").trim() == "0"
            result(if (confirmed) "verified" else "unverified")
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            result("unverified")
        } finally {
            pending.unlock()
        }
    }
}
