package ai.opencode.app.local

import ai.opencode.server.OpenCodeServer
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Automatically rotates WARP after a structured free-quota failure and resumes the same chat after its reset window. */
interface QuotaWarpRecovery {
    val lastFlipMs: Long
    val lastRotationMs: Long
    fun waiting(milliseconds: Long)
    fun recoveryFailed()
    fun recoveryFinished()
    fun permitAutomaticRotation(): Boolean
    suspend fun rotate(quota: Boolean): Boolean
}

/**
 * Watches only the structured `session.execution.failed` error type `provider.free-limit`.
 * Never searches chat/tool text or replays a failed HTTP inference request.
 */
class LocalQuotaWatcher(
    private val server: OpenCodeServer,
    private val warp: QuotaWarpRecovery,
    parent: CoroutineScope,
    private val allowed: () -> Boolean = { LocalNetworkSettings.warpEnabled() && LocalNetworkSettings.warpAuto() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val base = server.url.trimEnd('/')
    private val job = SupervisorJob(parent.coroutineContext[Job])
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .proxy(java.net.Proxy.NO_PROXY)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private val auth = "Basic " + Base64.getEncoder().encodeToString("${server.username}:${server.password}".toByteArray())
    private val seen = LinkedHashSet<String>()
    private val active = ConcurrentHashMap<String, Job>()
    @Volatile private var stream: Call? = null
    @Volatile private var stopped = false

    fun start() {
        scope.launch { follow() }
    }

    private suspend fun follow() {
        var backoff = 1000L
        while (currentCoroutineContext().isActive && !stopped) {
            try {
                val url = "$base/api/event".toHttpUrl().newBuilder()
                    .addQueryParameter("types", "session.execution.failed")
                    .build()
                val call = client.newCall(Request.Builder().url(url).header("Authorization", auth).build())
                stream = call
                currentCoroutineContext().ensureActive()
                call.execute().use { response ->
                    check(response.isSuccessful)
                    backoff = 1000
                    val source = checkNotNull(response.body).source()
                    while (!source.exhausted()) {
                        val line = source.readUtf8LineStrict(262144)
                        if (!line.startsWith("data:")) continue
                        val event = runCatching { JSONObject(line.substringAfter(':').trim()) }.getOrNull() ?: continue
                        if (event.optString("type") == "session.execution.failed") handle(event)
                    }
                }
                if (!stopped) delay(1000)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (stopped || !currentCoroutineContext().isActive) break
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30000)
            } finally {
                stream?.cancel()
                stream = null
            }
        }
    }

    private fun handle(event: JSONObject) {
        val id = event.optString("id")
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,200}"))) return
        val data = event.optJSONObject("data") ?: return
        val error = data.optJSONObject("error") ?: return
        if (error.optString("type") != "provider.free-limit") return
        val session = data.optString("sessionID")
        if (!session.matches(Regex("ses_[A-Za-z0-9_]{1,120}"))) return
        if (!allowed()) return
        val created = event.optLong("created", 0)
        val current = now()
        if (created <= 0 || current - created !in -5000L..600000L) return
        if (!firstSeen(id)) return

        val recovery = scope.launch(start = CoroutineStart.LAZY) {
            try {
                recover(id, session, created, error)
            } finally {
                val self = currentCoroutineContext()[Job]
                active.computeIfPresent(session) { _, existing -> if (existing === self) null else existing }
            }
        }
        val previous = active.put(session, recovery)
        previous?.cancel()
        recovery.invokeOnCompletion {
            active.computeIfPresent(session) { _, existing -> if (existing === recovery) null else existing }
        }
        recovery.start()
    }

    private fun firstSeen(id: String): Boolean = synchronized(seen) {
        if (!seen.add(id)) return false
        if (seen.size > 256) seen.remove(seen.first())
        true
    }

    private suspend fun recover(eventID: String, session: String, created: Long, error: JSONObject) {
        var failed = false
        try {
            if (!allowed()) return
            val before = snapshot(session)
            if (!idleFailure(before)) return
            val idle = before.getJSONObject("time").optLong("idle")
            if (kotlin.math.abs(idle - created) > 2000) return
            val resetAt = resetAt(created, error)
            val gap = if (warp.lastFlipMs > 0) 20_000L - (now() - warp.lastFlipMs) else 0L
            if (gap > 0) {
                warp.waiting(gap)
                if (!waitUntil(now() + gap, session, idle)) return
                if (!allowed()) return
            }
            if (!sameFailure(snapshot(session), idle)) return
            // A failure queued on the old route can use the route already verified by a recent recovery.
            if (warp.lastRotationMs == 0L || created > warp.lastRotationMs + 15_000) {
                if (!warp.permitAutomaticRotation()) {
                    failed = true
                    warp.recoveryFailed()
                    return
                }
                warp.rotate(quota = true)
            }
            if (!allowed()) return
            if (resetAt != null) {
                val remaining = resetAt - now()
                if (remaining > 0) {
                    warp.waiting(remaining)
                    if (!waitUntil(resetAt, session, idle)) return
                    if (!allowed()) return
                }
            }
            if (!sameFailure(snapshot(session), idle)) return
            // Deterministic durable ID: an uncertain reply cannot create a duplicate message if explicitly retried.
            request("/api/session/$session/prompt", JSONObject()
                .put("id", InstallerWarpPolicy.recoveryMessageId(eventID))
                .put("text", "Continue.")
                .put("metadata", JSONObject().put("standalone-warp-recovery", eventID)))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
            warp.recoveryFailed()
        } finally {
            if (!failed) warp.recoveryFinished()
        }
    }

    /** Waits for the quota window while staying cancellable on stop, disabling, or a new turn in the session. */
    private suspend fun waitUntil(deadline: Long, session: String, idle: Long): Boolean {
        var nextCheck = now() + 5000L
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!allowed()) return false
            val current = now()
            val remaining = deadline - current
            if (remaining <= 0) return true
            if (current >= nextCheck) {
                nextCheck = current + 5000L
                val info = runCatching { snapshot(session) }.getOrNull()
                if (info != null && !sameFailure(info, idle)) return false
            }
            delay(minOf(remaining, 250L))
        }
    }

    private fun resetAt(created: Long, error: JSONObject): Long? {
        val value = (error.opt("retryAfterMs") as? Number)?.toDouble() ?: return null
        if (!value.isFinite() || value < 0 || value > MAX_RETRY_AFTER_MS) return null
        val delay = value.toLong()
        if (created > Long.MAX_VALUE - delay) return null
        return created + delay
    }

    private fun idleFailure(info: JSONObject): Boolean {
        val time = info.optJSONObject("time") ?: return false
        if (!time.has("idle")) return false
        val idle = time.optLong("idle", 0)
        return idle > 0 && info.optString("outcome") == "failed" && time.optLong("busy", 0) <= idle
    }

    private fun sameFailure(info: JSONObject, idle: Long): Boolean =
        idleFailure(info) && info.getJSONObject("time").optLong("idle") == idle

    private suspend fun snapshot(id: String): JSONObject = request("/api/session/$id").getJSONObject("data")

    private suspend fun request(path: String, payload: JSONObject? = null): JSONObject = suspendCancellableCoroutine { continuation ->
        val builder = Request.Builder().url(base + path).header("Authorization", auth)
        if (payload != null) builder.post(payload.toString().toRequestBody("application/json".toMediaType()))
        val call = client.newCall(builder.build())
        call.timeout().timeout(15, TimeUnit.SECONDS)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        check(it.isSuccessful)
                        val bytes = it.body?.byteStream()?.readNBytes(262145) ?: error("Missing response")
                        check(bytes.size <= 262144)
                        JSONObject(bytes.toString(Charsets.UTF_8))
                    }
                }
                if (continuation.isActive) result.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
            }
        })
    }

    fun stop() {
        stopped = true
        stream?.cancel()
        job.cancel()
        active.clear()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    private companion object {
        const val MAX_RETRY_AFTER_MS = 45L * 86_400_000L
    }
}
