package ai.opencode.app.local

import ai.opencode.server.OpenCodeServer
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Watches only structured failures. Never searches chat/tool text or replays a failed HTTP inference request. */
interface QuotaWarpRecovery {
    val lastFlipMs: Long
    val lastRotationMs: Long
    fun waiting(milliseconds: Long)
    fun recoveryFailed()
    fun permitAutomaticRotation(): Boolean
    suspend fun rotate(quota: Boolean = false): Boolean
}

class LocalQuotaWatcher(private val server: OpenCodeServer, private val warp: QuotaWarpRecovery, parent: CoroutineScope,
    private val allowed: () -> Boolean = { LocalNetworkSettings.warpEnabled() && LocalNetworkSettings.warpAuto() }) {
    private val job = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val client = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).connectTimeout(5, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS).followRedirects(false).build()
    private val auth = "Basic " + Base64.getEncoder().encodeToString("opencode:${server.password}".toByteArray())
    private val failures = Channel<JSONObject>(16, BufferOverflow.DROP_OLDEST)
    private val models = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
    private val seen = linkedSetOf<String>()
    @Volatile private var stream: Call? = null
    fun start() {
        scope.launch { for (failure in failures) runCatching { recover(failure) }.onFailure { if (it !is CancellationException) warp.recoveryFailed() } }
        scope.launch {
            var backoff = 1000L
            while (isActive) {
                try {
                    val url = "${server.url}/api/event".toHttpUrl().newBuilder().addQueryParameter("types", "session.step.started").addQueryParameter("types", "session.execution.failed").build()
                    val call = client.newCall(Request.Builder().url(url).header("Authorization", auth).build()); stream = call
                    call.execute().use { response ->
                        check(response.isSuccessful); backoff = 1000
                        val source = checkNotNull(response.body).source()
                        while (isActive && !source.exhausted()) {
                            val line = source.readUtf8LineStrict(262144)
                            if (!line.startsWith("data:")) continue
                            val event = runCatching { JSONObject(line.substringAfter(':').trim()) }.getOrNull() ?: continue
                            val data = event.optJSONObject("data") ?: continue
                            val session = data.optString("sessionID")
                            if (!session.matches(Regex("ses_[A-Za-z0-9_]{1,120}"))) continue
                            when (event.optString("type")) {
                                "session.step.started" -> data.optJSONObject("model")?.let { if (models.size >= 128) models.clear(); models[session] = it }
                                "session.execution.failed" -> failures.trySend(event)
                            }
                        }
                    }
                    if (isActive) delay(1000)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { if (isActive) delay(backoff); backoff = (backoff * 2).coerceAtMost(30000) }
                finally { stream?.cancel(); stream = null }
            }
        }
    }
    private suspend fun recover(event: JSONObject) {
        if (!allowed()) return
        val id = event.optString("id"); if (id.isBlank() || id in seen) return
        seen.add(id); if (seen.size > 256) seen.remove(seen.first())
        val data = event.getJSONObject("data"); val error = data.getJSONObject("error")
        val text = error.optString("type") + " " + error.optString("message") + " " + error.optJSONObject("response")?.optString("body").orEmpty().take(16384)
        val status = error.optInt("status", 0).takeIf { it != 0 }
        if (InstallerWarpPolicy.classify(text, status) != InstallerWarpPolicy.ErrorKind.Quota) return
        val session = data.getString("sessionID")
        val before = snapshot(session)
        val model = models[session] ?: before.optJSONObject("model") ?: return
        if (model.optString("providerID") != "opencode" || !model.optString("id").contains("deepseek", true)) return
        if (!model.optString("id").contains("free", true) && !text.contains("free", true)) return
        if (!idleFailure(before)) return
        val idle = before.getJSONObject("time").optLong("idle")
        val created = event.optLong("created", 0)
        if (kotlin.math.abs(idle - created) > 2) return
        if (created <= 0 || System.currentTimeMillis() - created !in 0..600000L) return
        val wait = maxOf(error.optLong("retryAfterMs", 0), 20000 - (System.currentTimeMillis() - warp.lastFlipMs)).coerceAtLeast(0)
        if (wait > 0) { warp.waiting(wait); delay(wait) }
        currentCoroutineContext().ensureActive()
        if (!allowed()) return
        if (!sameFailure(snapshot(session), idle)) return
        // A failure queued on the old route may use a route already verified by the preceding recovery.
        if (warp.lastRotationMs == 0L || created > warp.lastRotationMs + 15000) {
            if (!warp.permitAutomaticRotation()) { warp.recoveryFailed(); return }
            warp.rotate(quota = true)
        }
        currentCoroutineContext().ensureActive()
        if (!allowed() || !sameFailure(snapshot(session), idle)) return
        // Deterministic durable ID: an uncertain reply cannot create a duplicate message if explicitly retried.
        request("/api/session/$session/prompt", JSONObject().put("id", InstallerWarpPolicy.recoveryMessageId(id)).put("text", "Continue.").put("metadata", JSONObject().put("standalone-warp-recovery", id)))
    }
    private fun idleFailure(info: JSONObject): Boolean {
        val time = info.optJSONObject("time") ?: return false
        return info.optString("outcome") == "failed" && time.has("idle") && time.optLong("busy", 0) <= time.optLong("idle")
    }
    private fun sameFailure(info: JSONObject, idle: Long): Boolean = idleFailure(info) && info.getJSONObject("time").optLong("idle") == idle
    private suspend fun snapshot(id: String): JSONObject = request("/api/session/$id").getJSONObject("data")
    private suspend fun request(path: String, payload: JSONObject? = null): JSONObject = suspendCancellableCoroutine { continuation ->
        val builder = Request.Builder().url(server.url + path).header("Authorization", auth)
        if (payload != null) builder.post(payload.toString().toRequestBody("application/json".toMediaType()))
        val call = client.newCall(builder.build()); call.timeout().timeout(15, TimeUnit.SECONDS)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching { response.use {
                    check(it.isSuccessful)
                    val bytes = it.body?.byteStream()?.readNBytes(262145) ?: error("Missing response")
                    check(bytes.size <= 262144); JSONObject(bytes.toString(Charsets.UTF_8))
                } }
                if (continuation.isActive) result.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
            }
        })
    }
    fun stop() { stream?.cancel(); job.cancel(); failures.close(); client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
}
