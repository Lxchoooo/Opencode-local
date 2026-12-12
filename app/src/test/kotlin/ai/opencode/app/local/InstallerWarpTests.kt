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
    @Test fun explicitQuotaOverridesGeneric429ButContextAndRateDoNotRotate() {
        assertEquals(InstallerWarpPolicy.ErrorKind.Quota, InstallerWarpPolicy.classify("FreeUsageLimitError: free usage limit", 429))
        assertEquals(InstallerWarpPolicy.ErrorKind.RateLimit, InstallerWarpPolicy.classify("Too many requests", 429))
        assertEquals(InstallerWarpPolicy.ErrorKind.Ignore, InstallerWarpPolicy.classify("context length exceeded; free usage limit", 400))
        assertEquals(InstallerWarpPolicy.ErrorKind.Other, InstallerWarpPolicy.classify("TLS certificate verification failed", 503))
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
    private class FakeWarp : QuotaWarpRecovery {
        override var lastFlipMs = 0L
        override var lastRotationMs = 0L
        val rotations = AtomicInteger(); var permit = true; val failed = AtomicInteger()
        override fun waiting(milliseconds: Long) {}
        override fun recoveryFailed() { failed.incrementAndGet() }
        override fun permitAutomaticRotation() = permit
        override suspend fun rotate(quota: Boolean): Boolean { rotations.incrementAndGet(); lastRotationMs = System.currentTimeMillis(); lastFlipMs = lastRotationMs; return true }
    }
    private fun fixture(status: Int = 429, message: String = "free usage limit", provider: String = "opencode", busyAfterFirst: Boolean = false,
                        permit: Boolean = true, postStatus: Int = 200, expected: Int) = runBlocking {
        val service = MockWebServer(); val warp = FakeWarp().also { it.permit = permit }
        val posts = AtomicInteger(); val snapshots = AtomicInteger(); val timestamp = System.currentTimeMillis()
        val event = JSONObject().put("type", "session.execution.failed").put("id", "evt_fixture_failure").put("created", timestamp)
            .put("data", JSONObject().put("sessionID", "ses_fixture").put("error", JSONObject().put("type", "ProviderError").put("status", status).put("message", message)))
        val started = JSONObject().put("type", "session.step.started").put("id", "evt_fixture_started").put("created", timestamp - 100)
            .put("data", JSONObject().put("sessionID", "ses_fixture").put("model", JSONObject().put("providerID", provider).put("id", "deepseek-free")))
        service.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.startsWith("/api/event") -> MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $started\n\ndata: $event\n\ndata: $event\n\n")
                request.path!!.endsWith("/prompt") -> {
                    val payload = JSONObject(request.body.readUtf8())
                    assertEquals(InstallerWarpPolicy.recoveryMessageId("evt_fixture_failure"), payload.getString("id"))
                    assertEquals("Continue.", payload.getString("text")); posts.incrementAndGet()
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
        service.start(); val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watcher = LocalQuotaWatcher(OpenCodeServer(url = service.url("/").toString().trimEnd('/'), username = "opencode", password = "fixture-only"), warp, owner) { true }
        try {
            watcher.start()
            val end = System.nanoTime() + 4000000000L
            while (System.nanoTime() < end && (if (expected > 0) posts.get() < expected else snapshots.get() == 0)) delay(25)
            delay(1200) // feed reconnects and repeats the same durable event: no second rotation or prompt
            assertEquals(expected, posts.get())
            assertEquals(if (expected > 0) 1 else 0, warp.rotations.get())
        } finally { watcher.stop(); owner.cancel(); service.shutdown() }
    }
    @Test fun freeZenQuotaRotatesAndResumesOnceAcrossDuplicateEvents() = fixture(expected = 1)
    @Test fun genericRateLimitDoesNotRotateOrResume() = fixture(message = "Too many requests", expected = 0)
    @Test fun paidProviderDoesNotTriggerFreeZenRecovery() = fixture(provider = "deepseek", expected = 0)
    @Test fun userStartingAnotherTurnCancelsAutomaticRecovery() = fixture(busyAfterFirst = true, expected = 0)
    @Test fun rotationBudgetStopsRecovery() = fixture(permit = false, expected = 0)
    @Test fun uncertainResumeIsNotAutomaticallyPostedAgain() = fixture(postStatus = 500, expected = 1)
}
