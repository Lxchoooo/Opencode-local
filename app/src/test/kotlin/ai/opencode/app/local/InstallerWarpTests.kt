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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class InstallerWarpTests {
    @Test fun recoveryMessageIdIsDeterministicAndValid() {
        val first = InstallerWarpPolicy.recoveryMessageId("evt_fixture_failure")
        assertTrue(first.matches(Regex("msg_warp_[0-9a-f]{32}")))
        assertEquals(first, InstallerWarpPolicy.recoveryMessageId("evt_fixture_failure"))
        assertNotEquals(first, InstallerWarpPolicy.recoveryMessageId("evt_other_failure"))
    }
    @Test fun profileRejectsCommandsAndPublicListenersAndCanonicalizesIpv6() {
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { 1 })
        val profile = "[Interface]\nPrivateKey = $key\nAddress = 172.16.0.2/32\nDNS = 1.1.1.1\n[Peer]\nPublicKey = $key\nAllowedIPs = 0.0.0.0/0\nEndpoint = engage.cloudflareclient.com:2408\n"
        assertTrue(InstallerWarpPolicy.withEndpoint(InstallerWarpPolicy.profile(profile), InstallerWarpPolicy.endpoints[0], 40011).contains("BindAddress = 127.0.0.1:40011"))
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

    private class FakeWarp(permit: Boolean = true, private val onRotate: () -> Unit = {}) : QuotaWarpRecovery {
        @Volatile var permit = permit
        override var lastFlipMs = 0L
        override var lastRotationMs = 0L
        val rotations = AtomicInteger()
        val failed = AtomicInteger()
        val finished = AtomicInteger()
        val waits = CopyOnWriteArrayList<Long>()
        @Volatile var rotationAt = 0L
        override fun waiting(milliseconds: Long) { waits.add(milliseconds) }
        override fun recoveryFailed() { failed.incrementAndGet() }
        override fun recoveryFinished() { finished.incrementAndGet() }
        override fun permitAutomaticRotation() = permit
        override suspend fun rotate(quota: Boolean): Boolean {
            rotations.incrementAndGet()
            onRotate()
            rotationAt = System.currentTimeMillis()
            lastFlipMs = rotationAt; lastRotationMs = rotationAt
            return true
        }
    }

    private data class Observation(
        val timestamp: Long,
        val prompts: List<Pair<Long, JSONObject>>,
        val warp: FakeWarp,
        val snapshots: Int,
    )

    private fun fixture(
        errorType: String = "provider.free-limit",
        message: String = "Free usage limit reached. Connect a provider or subscribe to OpenCode Go to keep going, or switch models.",
        status: Int? = 429,
        retryAfterMs: Long? = null,
        permit: Boolean = true,
        postStatus: Int = 200,
        expectedPosts: Int,
        expectedRotations: Int = if (expectedPosts > 0) 1 else 0,
        expectedFailed: Int? = null,
        busyAfterFirst: Boolean = false,
        allowed: Boolean = true,
        quiet: Boolean = false,
        disableRecoveryOnRotate: Boolean = false,
    ): Observation = runBlocking {
        val service = MockWebServer()
        val allowedNow = java.util.concurrent.atomic.AtomicBoolean(allowed)
        val warp = FakeWarp(permit) { if (disableRecoveryOnRotate) allowedNow.set(false) }
        val prompts = CopyOnWriteArrayList<Pair<Long, JSONObject>>()
        val snapshots = AtomicInteger()
        val timestamp = System.currentTimeMillis()
        val error = JSONObject().put("type", errorType).put("message", message)
            .put("response", JSONObject().put("body", "{\"type\":\"error\",\"error\":{\"type\":\"FreeUsageLimitError\",\"message\":\"Rate limit exceeded.\"}}"))
        if (status != null) error.put("status", status)
        if (retryAfterMs != null) error.put("retryAfterMs", retryAfterMs)
        val event = JSONObject().put("type", "session.execution.failed").put("id", "evt_fixture_failure").put("created", timestamp)
            .put("data", JSONObject().put("sessionID", "ses_fixture").put("error", error))
        service.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.startsWith("/api/event") -> MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $event\n\ndata: $event\n\n")
                request.path!!.endsWith("/prompt") -> {
                    prompts.add(System.currentTimeMillis() to JSONObject(request.body!!.readUtf8()))
                    MockResponse().setResponseCode(postStatus).setBody("{\"data\":{}}")
                }
                else -> {
                    val n = snapshots.incrementAndGet()
                    val time = JSONObject().put("idle", timestamp).put("busy", if (busyAfterFirst && n > 1) timestamp + 1 else timestamp - 500)
                    val info = JSONObject().put("outcome", "failed").put("time", time)
                    MockResponse().setBody(JSONObject().put("data", info).toString())
                }
            }
        }
        service.start()
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watcher = LocalQuotaWatcher(
            server = OpenCodeServer(url = service.url("/").toString().trimEnd('/'), username = "opencode", password = "fixture-only"),
            warp = warp,
            parent = owner,
            allowed = { allowedNow.get() },
        )
        try {
            watcher.start()
            fun done(): Boolean = when {
                expectedPosts > 0 -> prompts.size >= expectedPosts && warp.rotations.get() >= expectedRotations
                expectedFailed != null && expectedFailed > 0 -> warp.failed.get() >= expectedFailed
                !permit -> warp.failed.get() >= 1
                busyAfterFirst -> snapshots.get() >= 2
                expectedRotations > 0 -> warp.rotations.get() >= expectedRotations
                else -> false
            }
            val end = System.nanoTime() + (if (quiet) 900_000_000L else 10_000_000_000L)
            while (System.nanoTime() < end && !done()) delay(25)
            if (!quiet) delay(1200) // feed reconnects and repeats the same durable event: no second rotation or prompt
            val observation = Observation(timestamp, prompts.toList(), warp, snapshots.get())
            assertEquals(expectedPosts, observation.prompts.size)
            assertEquals(expectedRotations, warp.rotations.get())
            if (expectedFailed != null) assertEquals(expectedFailed, warp.failed.get())
            for ((_, payload) in observation.prompts) {
                assertEquals(InstallerWarpPolicy.recoveryMessageId("evt_fixture_failure"), payload.getString("id"))
                assertEquals("Continue.", payload.getString("text"))
                assertEquals("evt_fixture_failure", payload.getJSONObject("metadata").getString("standalone-warp-recovery"))
            }
            observation
        } finally { watcher.stop(); owner.cancel(); service.shutdown() }
    }

    @Test fun freeQuotaRotatesAndResumesOnceAcrossDuplicateEvents() {
        fixture(expectedPosts = 1)
    }

    @Test fun structuredFreeLimitTriggersWithoutTextOrModelHeuristics() {
        fixture(message = "upstream refused", status = null, expectedPosts = 1)
    }

    @Test fun genericRateLimitWithFreeMessageDoesNotRotateOrResume() {
        fixture(errorType = "provider.rate-limit", message = "FreeUsageLimitError: free usage limit", status = 429, expectedPosts = 0, quiet = true)
    }

    @Test fun freeLimitHonorsRetryAfterBeforeResuming() {
        val retryAfterMs = 2500L
        val result = fixture(retryAfterMs = retryAfterMs, expectedPosts = 1)
        assertTrue("waiting phase was not reported", result.warp.waits.isNotEmpty())
        assertTrue("rotation should happen before the quota window ends", result.warp.rotationAt > 0 && result.warp.rotationAt < result.timestamp + retryAfterMs)
        val postedAt = result.prompts.single().first
        assertTrue("resume happened before retryAfterMs elapsed", postedAt >= result.timestamp + retryAfterMs)
    }

    @Test fun userStartingAnotherTurnCancelsBeforeRotationOrResume() {
        fixture(busyAfterFirst = true, expectedPosts = 0)
    }

    @Test fun rotationBudgetStopsRecovery() {
        fixture(permit = false, expectedPosts = 0, expectedFailed = 1)
    }

    @Test fun automaticRecoveryDisabledDoesNotRotateOrResume() {
        fixture(allowed = false, expectedPosts = 0, quiet = true)
    }

    @Test fun disablingRecoveryDuringQuotaWaitCancelsResume() {
        fixture(retryAfterMs = 500L, expectedPosts = 0, expectedRotations = 1, disableRecoveryOnRotate = true)
    }

    @Test fun genericHttp429WithQuotaTextDoesNotTriggerStructuredRecovery() {
        fixture(errorType = "provider.error", message = "Free quota exceeded (HTTP 429)", status = 429, expectedPosts = 0, quiet = true)
    }

    @Test fun negativeRetryAfterIsIgnoredInsteadOfDelayingResume() {
        fixture(retryAfterMs = -1L, expectedPosts = 1)
    }

    @Test fun uncertainResumeIsNotAutomaticallyPostedAgain() {
        fixture(postStatus = 500, expectedPosts = 1, expectedFailed = 1)
    }
}
