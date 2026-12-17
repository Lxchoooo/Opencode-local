package ai.opencode.app.local

import ai.opencode.server.OpenCodeServer
import kotlinx.coroutines.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class InstallerWarpTests {
    @Test fun quotaAndGeneric429RecoverButContextAndOtherErrorsDoNot() {
        assertEquals(InstallerWarpPolicy.ErrorKind.Quota, InstallerWarpPolicy.classify("FreeUsageLimitError: free usage limit", 429))
        assertEquals(InstallerWarpPolicy.ErrorKind.Quota, InstallerWarpPolicy.classify("", null, "provider.free-limit"))
        assertEquals(InstallerWarpPolicy.ErrorKind.RateLimit, InstallerWarpPolicy.classify("Too many requests", 429))
        assertEquals(InstallerWarpPolicy.ErrorKind.Ignore, InstallerWarpPolicy.classify("context length exceeded; free usage limit", 400))
        assertEquals(InstallerWarpPolicy.ErrorKind.Ignore, InstallerWarpPolicy.classify("invalid model: free usage limit", 400))
        assertEquals(InstallerWarpPolicy.ErrorKind.Other, InstallerWarpPolicy.classify("TLS certificate verification failed", 503))
        assertTrue(InstallerWarpPolicy.recoverable(InstallerWarpPolicy.ErrorKind.Quota))
        assertTrue(InstallerWarpPolicy.recoverable(InstallerWarpPolicy.ErrorKind.RateLimit))
        assertFalse(InstallerWarpPolicy.recoverable(InstallerWarpPolicy.ErrorKind.Ignore))
        assertFalse(InstallerWarpPolicy.recoverable(InstallerWarpPolicy.ErrorKind.Other))
    }

    @Test fun rotationDecisionHonorsCooldownAndPause() {
        assertTrue(InstallerWarpPolicy.decision(now = 10_000, last = 0, streak = 0, pending = true).run)
        val cooling = InstallerWarpPolicy.decision(now = 10_000, last = 9_000, streak = 0, pending = true)
        assertFalse(cooling.run)
        assertEquals(2_000L, cooling.waitMs)
        assertEquals(0L, InstallerWarpPolicy.decision(now = 10_000, last = 9_000, streak = 0, pending = false).waitMs)
        val paused = InstallerWarpPolicy.decision(now = 100_000, last = 10_000, streak = 10, pending = true)
        assertFalse(paused.run)
        assertTrue(paused.pause)
        assertEquals(InstallerWarpPolicy.PAUSE_MS, paused.waitMs)
        assertTrue(InstallerWarpPolicy.decision(now = 100_000, last = 10_000, streak = 9, pending = true).run)
    }

    @Test fun recoveryBackoffIsBoundedAndDoesNotBusyLoop() {
        assertEquals(5000L, InstallerWarpPolicy.recoveryDelay(1))
        assertEquals(10000L, InstallerWarpPolicy.recoveryDelay(2))
        assertEquals(300000L, InstallerWarpPolicy.recoveryDelay(100))
        assertEquals(15, InstallerWarpPolicy.attempts(null))
        assertEquals(15, InstallerWarpPolicy.attempts(1))
        assertEquals(50, InstallerWarpPolicy.attempts(99))
        assertEquals(180000L, InstallerWarpPolicy.LIMIT_RETRY_MS)
        assertEquals(3, InstallerWarpPolicy.LIMIT_RETRIES)
    }

    @Test fun endpointsFollowInfinite2661AndProbeIdentifiersAreStable() {
        assertEquals(12, InstallerWarpPolicy.endpoints.size)
        assertTrue("162.159.192.1:854" in InstallerWarpPolicy.endpoints)
        assertTrue("162.159.193.1:4500" in InstallerWarpPolicy.endpoints)
        assertTrue("162.159.192.1:500" in InstallerWarpPolicy.endpoints)
        assertEquals(1280, InstallerWarpPolicy.WARP_MTU)
        assertEquals(15, InstallerWarpPolicy.WARP_KEEPALIVE)
        assertEquals("opencode/deepseek-v4.1-flash-free", InstallerWarpPolicy.PROBE_MODEL)
        val id = InstallerWarpPolicy.probeSessionId()
        assertTrue(id.startsWith("ses_probe"))
        assertEquals(30, id.length)
        assertTrue(id.matches(Regex("ses_[A-Za-z0-9_]{1,120}")))
        assertNotEquals(id, InstallerWarpPolicy.probeSessionId())
        val message = InstallerWarpPolicy.recoveryMessageId("evt_fixture_failure")
        assertTrue(message.startsWith("msg_warp_"))
        assertEquals(message, InstallerWarpPolicy.recoveryMessageId("evt_fixture_failure"))
        assertNotEquals(message, InstallerWarpPolicy.recoveryMessageId("evt_other"))
    }

    @Test fun profileRejectsCommandsAndPublicListenersAndCanonicalizesIpv6() {
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { 1 })
        val profile = "[Interface]\nPrivateKey = $key\nAddress = 172.16.0.2/32\nDNS = 1.1.1.1\n[Peer]\nPublicKey = $key\nAllowedIPs = 0.0.0.0/0\nEndpoint = engage.cloudflareclient.com:2408\n"
        val generated = InstallerWarpPolicy.withEndpoint(InstallerWarpPolicy.profile(profile), InstallerWarpPolicy.endpoints[0], 40011)
        assertTrue(generated.contains("BindAddress = 127.0.0.1:40011"))
        assertTrue(generated.contains("MTU = 1280"))
        assertTrue(generated.contains("PersistentKeepalive = 15"))
        assertTrue(generated.contains("Endpoint = 162.159.192.1"))
        assertThrows(IllegalArgumentException::class.java) { InstallerWarpPolicy.profile(profile + "PostUp = sh bad.sh\n") }
        assertThrows(IllegalArgumentException::class.java) { InstallerWarpPolicy.profile(profile + "[http]\nBindAddress = 0.0.0.0:8080\n") }
        assertEquals(InstallerWarpPolicy.networkKey("2606:4700:0:1::123"), InstallerWarpPolicy.networkKey("2606:4700:0000:0001:0:0:0:456"))
        assertNotEquals(InstallerWarpPolicy.networkKey("2606:4700:0:1::123"), InstallerWarpPolicy.networkKey("2606:4700:0:2::123"))
    }

    @Test fun switchboardChangesNewConnectionsAndKeepsExistingOnes() {
        fun backend(letter: Int): Pair<ServerSocket, Thread> {
            val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            val thread = Thread { server.accept().use { socket -> socket.soTimeout = 3000; repeat(2) { if (socket.getInputStream().read() >= 0) { socket.getOutputStream().write(letter); socket.getOutputStream().flush() } } } }
            thread.isDaemon = true; thread.start(); return server to thread
        }
        val (a, at) = backend(65); val (b, bt) = backend(66)
        try {
            WarpSwitchboard(0).use { front ->
                front.select(a.localPort)
                Socket("127.0.0.1", front.port).use { first ->
                    first.soTimeout = 3000; first.getOutputStream().write(1); assertEquals(65, first.getInputStream().read())
                    front.select(b.localPort)
                    Socket("127.0.0.1", front.port).use { second ->
                        second.soTimeout = 3000; second.getOutputStream().write(1); assertEquals(66, second.getInputStream().read())
                        first.getOutputStream().write(2); assertEquals(65, first.getInputStream().read())
                        second.getOutputStream().write(2); assertEquals(66, second.getInputStream().read())
                    }
                }
            }
        } finally { a.close(); b.close(); at.join(3500); bt.join(3500) }
    }

    @Test fun switchboardFailsClosedWithoutBackendAndClosesActiveSockets() {
        val backend = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val accepted = java.util.concurrent.CountDownLatch(1)
        val closed = java.util.concurrent.CountDownLatch(1)
        val worker = Thread {
            backend.accept().use { socket ->
                accepted.countDown()
                socket.soTimeout = 5000
                if (socket.getInputStream().read() == -1) closed.countDown()
            }
        }.apply { isDaemon = true; start() }
        val front = WarpSwitchboard(0)
        try {
            Socket("127.0.0.1", front.port).use { client ->
                client.soTimeout = 3000
                assertEquals(-1, client.getInputStream().read())
            }
            front.select(backend.localPort)
            Socket("127.0.0.1", front.port).use { client ->
                client.soTimeout = 3000
                assertTrue(accepted.await(3, java.util.concurrent.TimeUnit.SECONDS))
                front.clear()
                assertEquals(-1, client.getInputStream().read())
                assertTrue(closed.await(3, java.util.concurrent.TimeUnit.SECONDS))
                Socket("127.0.0.1", front.port).use { blocked ->
                    blocked.soTimeout = 3000
                    assertEquals(-1, blocked.getInputStream().read())
                }
            }
        } finally { front.close(); backend.close(); worker.join(3500) }
    }

    private class FakeWarp : QuotaWarpRecovery {
        override var lastFlipMs = 0L
        override var lastRotationMs = 0L
        val rotations = AtomicInteger()
        var permit = true
        val failed = AtomicInteger()
        override fun waiting(milliseconds: Long) {}
        override fun recoveryFailed() { failed.incrementAndGet() }
        override fun permitAutomaticRotation() = permit
        override suspend fun rotate(quota: Boolean): Boolean {
            rotations.incrementAndGet()
            lastRotationMs = System.currentTimeMillis()
            lastFlipMs = lastRotationMs
            return true
        }
    }

    private data class FixtureResult(
        val posts: Int,
        val rotations: Int,
        val failed: Int,
        val probeCreates: Int,
        val probePrompts: Int,
        val probePolls: Int,
        val probeDeletes: Int,
        val snapshots: Int,
    )

    private fun watcherFixture(
        eventType: String = "session.execution.failed",
        errorType: String = "ProviderError",
        status: Int? = 429,
        message: String = "free usage limit",
        modelProvider: String = "opencode",
        modelId: String = "deepseek-v4.1-flash-free",
        busyAfterFirst: Boolean = false,
        permit: Boolean = true,
        postStatus: Int = 200,
        probeOutcome: String = "ok",
        duplicateEvent: Boolean = true,
        useProperties: Boolean = false,
        waitFor: (FixtureResult) -> Boolean,
    ) = runBlocking {
        val service = MockWebServer()
        val warp = FakeWarp().also { it.permit = permit }
        val posts = AtomicInteger()
        val snapshots = AtomicInteger()
        val probeCreates = AtomicInteger()
        val probePrompts = AtomicInteger()
        val probePolls = AtomicInteger()
        val probeDeletes = AtomicInteger()
        val timestamp = System.currentTimeMillis()
        val error = JSONObject().put("type", errorType).put("message", message)
        if (status != null) error.put("status", status)
        val data = JSONObject().put("sessionID", "ses_fixture").put("error", error)
        val failure = JSONObject().put("type", eventType).put("id", "evt_fixture_failure").put("created", timestamp)
        if (eventType == "session.error" && useProperties) failure.put("properties", data) else failure.put("data", data)
        val started = JSONObject().put("type", "session.step.started").put("id", "evt_fixture_started").put("created", timestamp - 100)
            .put("data", JSONObject().put("sessionID", "ses_fixture").put("model", JSONObject().put("providerID", modelProvider).put("id", modelId)))
        val sse = buildString {
            append("data: $started\n\n")
            append("data: $failure\n\n")
            if (duplicateEvent) append("data: $failure\n\n")
        }
        service.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/event") -> MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse)
                    request.method == "POST" && path == "/api/session" -> {
                        probeCreates.incrementAndGet()
                        MockResponse().setBody("{\"data\":{\"id\":\"ses_probe_fixture\"}}")
                    }
                    request.method == "POST" && path == "/api/session/ses_probe_fixture/prompt" -> {
                        probePrompts.incrementAndGet()
                        val payload = JSONObject(request.body.readUtf8())
                        assertEquals(InstallerWarpPolicy.PROBE_PROMPT, payload.getString("text"))
                        MockResponse().setBody("{\"data\":{}}")
                    }
                    path.startsWith("/api/session/ses_probe_fixture/message") -> {
                        probePolls.incrementAndGet()
                        when (probeOutcome) {
                            "ok" -> MockResponse().setBody("{\"data\":[{\"type\":\"assistant\",\"content\":[{\"type\":\"text\",\"text\":\"pong\"}]}]}")
                            "limit" -> MockResponse().setBody("{\"data\":[{\"type\":\"assistant\",\"content\":[],\"error\":{\"type\":\"provider.free-limit\",\"message\":\"Free usage limit reached.\"}}]}")
                            else -> MockResponse().setBody("{\"data\":[{\"type\":\"assistant\",\"content\":[],\"error\":{\"type\":\"provider.transport\",\"message\":\"ECONNRESET network error\"}}]}")
                        }
                    }
                    request.method == "DELETE" && path == "/api/session/ses_probe_fixture" -> {
                        probeDeletes.incrementAndGet()
                        MockResponse().setBody("{}")
                    }
                    path == "/api/session/ses_fixture/prompt" -> {
                        val payload = JSONObject(request.body.readUtf8())
                        assertEquals(InstallerWarpPolicy.recoveryMessageId("evt_fixture_failure"), payload.getString("id"))
                        assertEquals("Continue.", payload.getString("text"))
                        posts.incrementAndGet()
                        MockResponse().setResponseCode(postStatus).setBody("{\"data\":{}}")
                    }
                    path == "/api/session/ses_fixture" -> {
                        val n = snapshots.incrementAndGet()
                        val time = JSONObject().put("idle", timestamp).put("busy", if (busyAfterFirst && n > 1) timestamp + 1 else timestamp - 500)
                        val info = JSONObject().put("outcome", "failed").put("time", time)
                        MockResponse().setBody(JSONObject().put("data", info).toString())
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        service.start()
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watcher = LocalQuotaWatcher(OpenCodeServer(url = service.url("/").toString().trimEnd('/'), username = "opencode", password = "fixture-only"), warp, owner) { true }
        fun result() = FixtureResult(posts.get(), warp.rotations.get(), warp.failed.get(), probeCreates.get(), probePrompts.get(), probePolls.get(), probeDeletes.get(), snapshots.get())
        try {
            watcher.start()
            withTimeout(7_000) {
                while (!waitFor(result())) delay(25)
            }
            delay(1300)
            result()
        } finally {
            watcher.stop()
            owner.cancel()
            service.shutdown()
        }
    }

    @Test fun freeQuotaRotatesProbesAndResumesOnceAcrossDuplicateEvents() {
        val result = watcherFixture(waitFor = { it.posts >= 1 })
        assertEquals(1, result.posts)
        assertEquals(1, result.rotations)
        assertEquals(1, result.probeCreates)
        assertEquals(1, result.probePrompts)
        assertEquals(1, result.probeDeletes)
    }

    @Test fun genericHttp429RotatesAndResumes() {
        val result = watcherFixture(message = "Too many requests", waitFor = { it.posts >= 1 })
        assertEquals(1, result.posts)
        assertEquals(1, result.rotations)
        assertEquals(1, result.probeDeletes)
    }

    @Test fun providerFreeLimitTypeTriggersWithoutStatus() {
        val result = watcherFixture(errorType = "provider.free-limit", status = null, message = "Free usage limit reached.", waitFor = { it.posts >= 1 })
        assertEquals(1, result.posts)
        assertEquals(1, result.rotations)
    }

    @Test fun sessionErrorUsingPropertiesShapeRecovers() {
        val result = watcherFixture(eventType = "session.error", useProperties = true, message = "Too many requests", waitFor = { it.posts >= 1 })
        assertEquals(1, result.posts)
        assertEquals(1, result.rotations)
    }

    @Test fun paidProviderDoesNotTriggerFreeQuotaRecovery() {
        val result = watcherFixture(modelProvider = "deepseek", waitFor = { it.snapshots >= 1 })
        assertEquals(0, result.posts)
        assertEquals(0, result.rotations)
        assertEquals(0, result.probeCreates)
    }

    @Test fun contextErrorDoesNotRotateOrResume() {
        val result = watcherFixture(message = "context length exceeded; free usage limit", status = 400, waitFor = { true })
        assertEquals(0, result.posts)
        assertEquals(0, result.rotations)
        assertEquals(0, result.probeCreates)
    }

    @Test fun userStartingAnotherTurnCancelsAutomaticRecovery() {
        val result = watcherFixture(busyAfterFirst = true, waitFor = { it.snapshots >= 2 || it.rotations > 0 || it.posts > 0 })
        assertEquals(0, result.posts)
        assertEquals(0, result.rotations)
    }

    @Test fun rotationBudgetStopsRecovery() {
        val result = watcherFixture(permit = false, waitFor = { it.failed >= 1 || it.rotations > 0 || it.posts > 0 })
        assertEquals(0, result.posts)
        assertEquals(0, result.rotations)
        assertEquals(1, result.failed)
    }

    @Test fun uncertainResumeIsNotAutomaticallyPostedAgain() {
        val result = watcherFixture(postStatus = 500, waitFor = { it.posts >= 1 })
        assertEquals(1, result.posts)
        assertEquals(1, result.rotations)
        assertEquals(1, result.probeDeletes)
    }

    @Test fun failedProbeDoesNotResumeAndReportsFailure() {
        val result = watcherFixture(probeOutcome = "limit", waitFor = { it.failed >= 1 })
        assertEquals(0, result.posts)
        assertEquals(1, result.rotations)
        assertEquals(1, result.probeCreates)
        assertEquals(1, result.probeDeletes)
        assertTrue(result.failed >= 1)
    }

    @Test fun retryScheduledRotatesWithoutPostingContinue() {
        val result = watcherFixture(eventType = "session.retry.scheduled", errorType = "provider.free-limit", status = null, message = "Free usage limit reached.", waitFor = { it.probeDeletes >= 1 })
        assertEquals(0, result.posts)
        assertEquals(1, result.rotations)
        assertEquals(1, result.probeCreates)
        assertEquals(1, result.probeDeletes)
    }
}
