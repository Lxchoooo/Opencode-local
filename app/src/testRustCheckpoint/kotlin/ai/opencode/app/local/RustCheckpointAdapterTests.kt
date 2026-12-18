package ai.opencode.app.local

import ai.opencode.app.local.RustCheckpointAdapter.Phase
import ai.opencode.app.local.RustCheckpointAdapter.Scope
import ai.opencode.app.local.RustCheckpointAdapter.Snapshot
import ai.opencode.app.local.RustCheckpointAdapter.Unavailable
import ai.opencode.feature.session.RustComposerDraft
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeNotNull
import org.junit.Assert.assertThrows
import org.junit.Test

class RustCheckpointAdapterTests {
    @Test fun parsesOnlyExactConsistentNativeReceipt() {
        assertEquals(Snapshot(Phase.Ready, 0uL), RustCheckpointAdapter.parse("phase=Ready\nlast_operation=0\n"))
        assertEquals(
            Snapshot(Phase.NeedsReview, ULong.MAX_VALUE),
            RustCheckpointAdapter.parse("phase=NeedsReview { id: 18446744073709551615 }\nlast_operation=18446744073709551615\n"),
        )
        for (bad in listOf(
            "phase=NeedsReview { id: 1 }\nlast_operation=2\n",
            "phase=InFlight { id: 18446744073709551616 }\nlast_operation=1\n",
            "phase=Ready\nlast_operation=0\nextra\n",
            "phase=InFlight\nlast_operation=1\n",
        )) assertThrows(Unavailable::class.java) { RustCheckpointAdapter.parse(bad) }
    }

    @Test fun acceptsOpaqueIdsButNotPathSyntax() {
        val id = "1".repeat(32)
        assertEquals(id, Scope(id, id).workspace)
        for (bad in listOf("../x", "0".repeat(31), "A".repeat(32), "1".repeat(33))) {
            assertThrows(IllegalArgumentException::class.java) { Scope(bad, id) }
            assertThrows(IllegalArgumentException::class.java) { Scope(id, bad) }
        }
    }

    @Test fun explicitHostMockRestoresOnePromptAcrossCleanShutdown() {
        val binary = System.getenv("OPENCODE_TEST_MOCK_BINARY")
        assumeNotNull(binary)
        val base = Files.createTempDirectory("rust-mock").toFile().canonicalFile
        try {
            repeat(2) {
                RustMockEngine.launch(File(requireNotNull(binary)), base).use { engine ->
                    engine.prompt("msg_1", "Olá")
                    val rows = engine.messages()
                    assertEquals(1, rows.length())
                    assertEquals("Echo: Olá", rows.getJSONObject(0).getString("text"))
                }
            }
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun defaultSelectionDoesNotStartAProcessOrReplayAfterSwitching() {
        val binary = System.getenv("OPENCODE_TEST_MOCK_BINARY")
        assumeNotNull(binary)
        val exe = File(requireNotNull(binary))
        val base = Files.createTempDirectory("rust-select").toFile().canonicalFile
        try {
            assertEquals(null, RustMockEngine.select(exe, base))
            assertEquals(0, base.listFiles()?.size)
            assertThrows(IllegalArgumentException::class.java) { RustMockEngine.Loopback(0, "fixture") }
            assertThrows(IllegalArgumentException::class.java) { RustMockEngine.Loopback(1234, "x\ny") }
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 3000
                val local = RustMockEngine.Loopback(server.localPort, "fixture")
                val selection = RustMockEngine.Selection.Experimental(local)
                checkNotNull(RustMockEngine.select(exe, base, selection)).use { engine ->
                    engine.prompt("once", "Olá")
                    server.accept().use { socket ->
                        socket.soTimeout = 2000
                        assertEquals("POST /v1/chat/completions HTTP/1.1", socket.getInputStream().bufferedReader().readLine())
                        engine.close()
                    }
                }
                assertEquals(null, RustMockEngine.select(exe, base))
                checkNotNull(RustMockEngine.select(exe, base, selection)).use { engine ->
                    assertEquals("interrupted", engine.messages().getJSONObject(0).getString("state"))
                    engine.prompt("once", "Olá")
                    assertEquals("interrupted", engine.messages().getJSONObject(0).getString("state"))
                    server.soTimeout = 250
                    assertThrows(java.net.SocketTimeoutException::class.java) { server.accept().close() }
                }
            }
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun chatReconnectsAtCursorAndRecoversPermissionWithoutRepeating() {
        val binary = System.getenv("OPENCODE_TEST_MOCK_BINARY")
        assumeNotNull(binary)
        val exe = File(requireNotNull(binary))
        val base = Files.createTempDirectory("rust-chat").toFile().canonicalFile
        try {
            var cursor = 0L
            RustMockEngine.launch(exe, base).use { engine ->
                val chat = engine.createSession(id = "ses_test")
                chat.send("m1", "Olá")
                chat.events(0) { seq, event ->
                    cursor = seq
                    event.getString("type") != "message.delta"
                }
                val remaining = mutableListOf<String>()
                chat.events(cursor) { _, event ->
                    remaining.add(event.getString("type"))
                    remaining.size < 2
                }
                assertEquals(listOf("message.delta", "message.completed"), remaining)
                chat.send("m2", "/counter")
                assertEquals(0, engine.messages().length())
            }
            RustMockEngine.launch(exe, base).use { engine ->
                val chat = engine.Chat("ses_test")
                assertEquals("ask_m2", chat.permissions().getJSONObject(0).getString("id"))
                chat.reply("ask_m2", false)
                assertThrows(RustMockEngine.RequestFailure::class.java) { chat.reply("ask_m2", true) }
                chat.send("m3", "/counter")
                chat.reply("ask_m3", true)
                chat.reply("ask_m3", true)
                chat.send("m4", "/counter")
                val snapshot = chat.snapshot()
                val awaiting = snapshot.getJSONArray("pending").getJSONObject(0)
                chat.cancel(awaiting.getString("requestID"))
                chat.cancel("m4")
                val replayed = mutableListOf<String>()
                chat.events(snapshot.getLong("cursor")) { _, event ->
                    replayed.add(event.getString("type"))
                    false
                }
                assertEquals(listOf("message.cancelled"), replayed)
                assertThrows(RustMockEngine.RequestFailure::class.java) { chat.reply("ask_m4", true) }
                val rows = chat.snapshot().getJSONArray("data")
                assertEquals("denied", rows.getJSONObject(1).getString("state"))
                assertEquals("Counter: 1", rows.getJSONObject(2).getString("text"))
                assertEquals("cancelled", rows.getJSONObject(3).getString("state"))
                assertEquals(0, chat.permissions().length())
            }
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun importedTranscriptIsVerifiedBeforeASeparateChatCanContinue() {
        val binary = System.getenv("OPENCODE_TEST_MOCK_BINARY")
        val fixture = System.getenv("OPENCODE_TEST_ARCHIVE")
        assumeNotNull(binary, fixture)
        val exe = File(requireNotNull(binary))
        val folder = File(requireNotNull(fixture))
        val base = Files.createTempDirectory("rust-import").toFile().canonicalFile
        val destination = File(base, "session-archive-v1")
        fun stage() = RustArchiveImport.stage(base, exe) { File(folder, it).inputStream() }
        try {
            assertThrows(java.io.IOException::class.java) {
                RustArchiveImport.stage(base, exe) {
                    if (it == "archive-v1.sqlite") throw java.io.IOException("closed by picker")
                    File(folder, it).inputStream()
                }
            }
            assertEquals(false, destination.exists())
            File(base, ".session-archive-pending").mkdir()
            File(base, ".session-archive-pending/partial").writeText("interrupted")
            stage().use { assertEquals(1L, it.sessions) }
            assertEquals(false, destination.exists())
            assertThrows(IllegalStateException::class.java) {
                RustArchiveImport.stage(base, exe) {
                    val bytes = File(folder, it).readBytes()
                    // Change the backup header counter without changing transcript rows.
                    if (it == "backup.sqlite") bytes[63] = (bytes[63] + 1).toByte()
                    bytes.inputStream()
                }
            }
            val digest = stage().use {
                assertEquals(1L, it.messages)
                it.confirm()
                it.digest
            }
            assertThrows(IllegalStateException::class.java) { stage() }
            val selection = RustMockEngine.Selection.Experimental(archive = true)
            RustMockEngine.launch(exe, base, selection).use { engine ->
                val id = engine.archiveSessions().getJSONArray("data").getJSONObject(0).getString("id")
                val original = engine.archiveMessages(id).getJSONArray("data").getJSONObject(0)
                assertEquals("/counter", original.getJSONObject("data").getString("text"))
                val chat = engine.createSession(id, "ses_new")
                assertEquals(0, chat.permissions().length())
                assertEquals(0, chat.snapshot().getJSONArray("data").length())
                chat.send("unique", "Olá")
                assertEquals(1, engine.archiveMessages(id).getJSONArray("data").length())
            }
            RustMockEngine.launch(exe, base).use { engine ->
                val branch = engine.sessions().getJSONObject(0)
                assertEquals(digest, branch.getString("digest"))
                assertEquals("fixture", branch.getString("source"))
                assertEquals("Echo: Olá", engine.Chat("ses_new").snapshot().getJSONArray("data").getJSONObject(0).getString("text"))
            }
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                val config = RustMockEngine.Selection.Experimental(RustMockEngine.Loopback(server.localPort, "unit/model"), true)
                RustMockEngine.launch(exe, base, config).use { engine ->
                    val chat = engine.Chat("ses_new")
                    val review = requireNotNull(chat.contextPreview())
                    assertEquals(8, review.getInt("bytes"))
                    assertEquals(digest, review.getString("digest"))
                    assertEquals(null, engine.Chat("ses_mock").contextPreview())
                    assertThrows(IllegalArgumentException::class.java) {
                        engine.Chat("ses_mock").sendConfirmed("bad", "test", review)
                    }
                    server.soTimeout = 200
                    assertThrows(java.net.SocketTimeoutException::class.java) { server.accept().close() }
                    chat.sendConfirmed("checked", "continue", review)
                    server.soTimeout = 3000
                    server.accept().use { socket ->
                        socket.soTimeout = 2000
                        val reader = socket.getInputStream().bufferedReader()
                        var length = 0
                        while (true) {
                            val line = reader.readLine()
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:")) length = line.substringAfter(":").trim().toInt()
                        }
                        val body = buildString { repeat(length) { append(reader.read().toChar()) } }
                        val messages = org.json.JSONObject(body).getJSONArray("messages")
                        assertEquals(2, messages.length())
                        assertEquals("/counter", messages.getJSONObject(0).getString("content"))
                        assertEquals("continue", messages.getJSONObject(1).getString("content"))
                        chat.cancel("checked")
                        assertEquals(-1, reader.read())
                    }
                    assertEquals(0, chat.permissions().length())
                    chat.sendConfirmed("checked", "continue", review)
                    server.soTimeout = 200
                    assertThrows(java.net.SocketTimeoutException::class.java) { server.accept().close() }
                    val row = chat.snapshot().getJSONArray("data").getJSONObject(1)
                    assertEquals("cancelled", row.getString("state"))
                    assertEquals("[\"m1\"]", row.getString("contextIDs"))
                }
            }
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun scopedChatObservesAPartialProviderResponseBeforeCancelling() {
        val binary = System.getenv("OPENCODE_TEST_MOCK_BINARY")
        assumeNotNull(binary)
        val base = Files.createTempDirectory("rust-stream").toFile().canonicalFile
        try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 3000
                val local = RustMockEngine.Loopback(server.localPort, "unit/model")
                val choice = RustMockEngine.Selection.Experimental(local)
                RustMockEngine.launch(File(requireNotNull(binary)), base, choice).use { engine ->
                    val chat = engine.createSession()
                    val cursor = chat.snapshot().getLong("cursor")
                    chat.send("turn", "test")
                    server.accept().use { socket ->
                        socket.soTimeout = 3000
                        val reader = socket.getInputStream().bufferedReader()
                        var length = 0
                        while (true) {
                            val line = reader.readLine()
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:")) length = line.substringAfter(":").trim().toInt()
                        }
                        val body = buildString { repeat(length) { append(reader.read().toChar()) } }
                        assertEquals("unit/model", org.json.JSONObject(body).getString("model"))
                        val frame = """{"choices":[{"delta":{"content":"parcial"}}]}"""
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                            "Connection: close\r\n\r\ndata: $frame\n\n").toByteArray())
                        var observed = ""
                        chat.events(cursor) { _, event ->
                            if (event.getString("type") == "message.delta") observed = event.getString("data")
                            observed.isEmpty()
                        }
                        assertEquals("parcial", observed)
                        chat.cancel("turn")
                        assertEquals(-1, reader.read())
                        val row = chat.snapshot().getJSONArray("data").getJSONObject(0)
                        assertEquals("cancelled", row.getString("state"))
                        assertEquals("parcial", row.getString("text"))
                    }
                }
            }
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun draftHandoffIsExplicitSingleUseAndDoesNotSendUntilReview() {
        val raw = "olá do compositor"
        assertEquals(null, RustComposerDraft.offer(raw, plainTextOnly = false))
        assertEquals(null, RustComposerDraft.offer("á".repeat(2049), plainTextOnly = true))
        val old = requireNotNull(RustComposerDraft.offer(raw, true))
        RustComposerDraft.discard(old)
        assertEquals(null, RustComposerDraft.take(old))
        val ticket = requireNotNull(RustComposerDraft.offer(raw, true))
        assertEquals(null, RustComposerDraft.take("other"))
        val reviewed = requireNotNull(RustComposerDraft.take(ticket))
        assertEquals(raw, reviewed)
        assertEquals(null, RustComposerDraft.take(ticket))
        val binary = System.getenv("OPENCODE_TEST_MOCK_BINARY")
        assumeNotNull(binary)
        val base = Files.createTempDirectory("rust-draft").toFile().canonicalFile
        try {
            val exe = File(requireNotNull(binary))
            assertEquals(null, RustMockEngine.select(exe, base))
            assertEquals(0, base.listFiles()?.size)
            RustMockEngine.launch(exe, base).use { engine ->
                val chat = engine.createSession()
                assertEquals(0, chat.snapshot().getJSONArray("data").length())
                chat.send("entry", reviewed)
                assertEquals("Echo: $raw", chat.snapshot().getJSONArray("data").getJSONObject(0).getString("text"))
            }
            assertEquals(null, RustMockEngine.select(exe, base))
        } finally {
            base.deleteRecursively()
        }
    }
}
