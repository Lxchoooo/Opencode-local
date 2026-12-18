package ai.opencode.app.local

import ai.opencode.feature.session.RustComposerDraft
import android.app.Activity
import android.os.Looper
import android.view.View
import android.widget.TextView
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 37])
class PanelSmoke {
    @Test fun settingsWithoutBinaryReturnsWithoutSubmitting() {
        val ticket = requireNotNull(RustComposerDraft.offer("do not submit", true))
        val intent = android.content.Intent().putExtra(RustComposerDraft.Extra, ticket)
        val controller = Robolectric.buildActivity(RustPreviewActivity::class.java, intent).setup()
        val activity = controller.get()
        try {
            val root = activity.window.decorView
            check(!activity.intent.hasExtra(RustComposerDraft.Extra))
            check(RustComposerDraft.take(ticket) == null)
            check(root.findViewWithTag<View>("preview_echo") == null)
            check(root.findViewWithTag<View>("preview_provider") == null)
            check(root.findViewWithTag<View>("preview_bun").performClick())
            check(activity.isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun explicitSendAndRecovery() = exercise(null)

    @Test fun cancelPartialStream() {
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { exercise(it) }
    }

    @Test fun finalUsageSurvivesReconnect() {
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { exercise(it, finish = true) }
    }

    @Test fun importReviewAndCancel() {
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { exercise(it, true) }
    }

    private fun exercise(provider: java.net.ServerSocket?, archive: Boolean = false, finish: Boolean = false) {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        val native = File(activity.cacheDir, "native").apply { mkdirs() }
        val binary = File(requireNotNull(System.getenv("OPENCODE_TEST_MOCK_BINARY"))).copyTo(File(native, "libocrustmock.so"))
        check(binary.setExecutable(true))
        activity.applicationInfo.nativeLibraryDir = native.path
        activity.applicationContext.applicationInfo.nativeLibraryDir = native.path
        val layout = ai.opencode.feature.session.RustSessionPanel.layout(activity)
        val panel = if (System.getenv("PANEL_RESOURCES") == "1") {
            activity.layoutInflater.inflate(requireNotNull(layout), null, false) as RustPreviewPanel
        } else {
            check(layout == null)
            RustPreviewPanel(activity)
        }
        activity.setContentView(panel)
        var exited = false
        fun await(tag: String, ready: (TextView) -> Boolean = { true }): TextView {
            repeat(300) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val view = panel.findViewWithTag<TextView>("preview_$tag")
                if (view != null && view.isEnabled && ready(view)) return view
                Thread.sleep(20)
            }
            error("Timed out waiting for $tag")
        }
        fun click(tag: String) = check(await(tag).performClick())
        try {
            var picker: android.content.Intent? = null
            var attempts = 0
            panel.open(requireNotNull(RustComposerDraft.offer("Olá", true)), {
                when (++attempts) {
                    1 -> throw android.content.ActivityNotFoundException()
                    2 -> throw SecurityException()
                    else -> picker = it
                }
            }, { exited = true })
            if (archive) {
                val status = await("status")
                val initial = status.text.toString()
                click("pick")
                val unavailable = status.text.toString()
                check(unavailable != initial)
                click("pick")
                val denied = status.text.toString()
                check(denied != unavailable)
                click("pick")
                panel.documents(null)
                panel.documents(android.content.Intent())
                check(status.text.toString() == denied)
                val resolver = Shadows.shadowOf(activity.contentResolver)
                val source = File(requireNotNull(System.getenv("PANEL_ARCHIVE")))
                val target = File(activity.noBackupFilesDir, "session-archive-v1")
                fun select() {
                    click("pick")
                    val request = requireNotNull(picker)
                    check(request.action == android.content.Intent.ACTION_OPEN_DOCUMENT)
                    check(request.getBooleanExtra(android.content.Intent.EXTRA_LOCAL_ONLY, false))
                    check(request.getBooleanExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, false))
                    picker = null
                    val items = RustArchiveImport.names.map { name ->
                        val uri = android.net.Uri.parse("content://fixture/$name")
                        resolver.setCursor(uri, object : org.robolectric.fakes.BaseCursor() {
                            override fun close() = Unit
                            override fun moveToFirst() = true
                            override fun getString(columnIndex: Int) = name
                        })
                        resolver.registerInputStreamSupplier(uri) { File(source, name).inputStream() }
                        android.content.ClipData.Item(uri)
                    }
                    panel.documents(android.content.Intent().apply {
                        clipData = android.content.ClipData("test", arrayOf("*/*"), items.first()).apply { addItem(items.last()) }
                    })
                    await("copy")
                    check(!target.exists())
                }
                select()
                click("discard")
                await("pick")
                check(!target.exists() && !File(activity.noBackupFilesDir, ".session-archive-pending").exists())
                select()
                click("copy")
                (await("archive") as android.widget.CheckBox).apply { performClick(); check(isChecked) }
                for (name in RustArchiveImport.names) {
                    check(File(source, name).readBytes().contentEquals(File(target, name).readBytes()))
                }
            }
            if (provider != null) {
                await("port").text = provider.localPort.toString()
                await("model").text = "unit/model"
                click("provider")
                if (archive) {
                    click("history")
                    click("source")
                    click("continue")
                } else click("new")
                await("send")
                await("prompt").text = "test"
                if (archive) {
                    click("context")
                    click("edit")
                    await("send")
                    check(await("prompt").text.toString() == "test")
                    click("context")
                    await("confirm")
                    provider.soTimeout = 200
                    try {
                        provider.accept().use { error("Sent before confirmation") }
                    } catch (_: java.net.SocketTimeoutException) { }
                    click("confirm")
                } else click("send")
                provider.soTimeout = 5000
                provider.accept().use { socket ->
                    socket.soTimeout = 3000
                    val reader = socket.getInputStream().bufferedReader()
                    val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    val length = headers.single { it.startsWith("Content-Length:") }.substringAfter(":").trim().toInt()
                    val body = buildString { repeat(length) { append(reader.read().toChar()) } }
                    check(org.json.JSONObject(body).getString("model") == "unit/model")
                    check(body.contains("sample") == archive && !body.contains("/counter"))
                    val frame = """{"choices":[{"delta":{"content":"parcial"}}]}"""
                    socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                        "Connection: close\r\n\r\ndata: $frame\n\n").toByteArray())
                    await("output") { it.text.toString() == "parcial" }
                    if (!archive) {
                        val stop = """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""
                        val trailer = """{"choices":[],"usage":{"prompt_tokens":4,"completion_tokens":2,"total_tokens":6}}"""
                        socket.getOutputStream().write("data: $stop\n\ndata: $trailer\n\n".toByteArray())
                    }
                    if (finish) {
                        socket.getOutputStream().write("data: [DONE]\n\n".toByteArray())
                    } else click("abort")
                    repeat(2) { attempt ->
                        if (attempt == 1) click("reconnect")
                        await("send")
                        check(await("output").text.toString() == "parcial")
                        check(panel.findViewWithTag<View>("preview_abort") == null)
                        if (finish) {
                            val tokens = await("usage").text.toString()
                            check(Regex("[0-9]+").findAll(tokens).map { it.value }.toList() == listOf("4", "2", "6"))
                        } else check(panel.findViewWithTag<View>("preview_usage") == null)
                    }
                }
                if (finish) {
                    await("prompt").text = "followup"
                    click("context")
                    await("confirm")
                    provider.soTimeout = 300
                    try {
                        provider.accept().use { error("Duplicate provider request after completion") }
                    } catch (_: java.net.SocketTimeoutException) { }
                    click("confirm")
                    provider.soTimeout = 5000
                    provider.accept().use { socket ->
                        socket.soTimeout = 3000
                        val reader = socket.getInputStream().bufferedReader()
                        val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        val length = headers.single { it.startsWith("Content-Length:") }.substringAfter(":").trim().toInt()
                        val body = buildString { repeat(length) { append(reader.read().toChar()) } }
                        val messages = org.json.JSONObject(body).getJSONArray("messages")
                        val pairs = (0 until messages.length()).map {
                            val item = messages.getJSONObject(it)
                            item.getString("role") to item.getString("content")
                        }
                        check(pairs == listOf("user" to "test", "assistant" to "parcial", "user" to "followup"))
                        val frame = """{"choices":[{"delta":{"content":"second"},"finish_reason":"stop"}]}"""
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                            "Connection: close\r\n\r\ndata: $frame\n\ndata: [DONE]\n\n").toByteArray())
                    }
                    await("output") { it.text.toString() == "second" }
                    await("send")
                    click("reconnect")
                    await("send")
                    check(await("output").text.toString() == "second")
                }
                if (archive) {
                    val child = requireNotNull(panel.runningChild)
                    click("bun")
                    check(exited)
                    panel.close()
                    check(child.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) && child.exitValue() == 0)
                    val selection = RustMockEngine.Selection.Experimental(
                        RustMockEngine.Loopback(provider.localPort, "unit/model"), true,
                    )
                    RustMockEngine.launch(binary.canonicalFile, activity.noBackupFilesDir.canonicalFile, selection).use { engine ->
                        val chats = engine.sessions()
                        val origin = (0 until chats.length()).map { chats.getJSONObject(it) }
                            .single { it.optString("source") == "origin" }
                        val chat = engine.Chat(origin.getString("id"))
                        val review = requireNotNull(chat.contextPreview())
                        check(review.getString("digest") == origin.getString("digest"))
                        val before = chat.snapshot()
                        val rows = before.getJSONArray("data")
                        check(rows.length() == 1)
                        val row = rows.getJSONObject(0)
                        check(row.getString("state") == "cancelled" && row.getString("text") == "parcial")
                        val key = row.getString("requestID")
                        chat.sendConfirmed(key, "test", review)
                        val conflict = runCatching { chat.send(key, "test") }.exceptionOrNull()
                        check(conflict is RustMockEngine.RequestFailure && conflict.status == 409)
                        val after = chat.snapshot()
                        check(before.getLong("cursor") == after.getLong("cursor"))
                        check(rows.toString() == after.getJSONArray("data").toString())
                        check(chat.permissions().length() == 0)
                        provider.soTimeout = 300
                        try {
                            provider.accept().use { error("Replayed cancelled turn") }
                        } catch (_: java.net.SocketTimeoutException) { }
                    }
                    val source = File(requireNotNull(System.getenv("PANEL_ARCHIVE")))
                    val target = File(activity.noBackupFilesDir, "session-archive-v1")
                    for (name in RustArchiveImport.names) {
                        check(File(source, name).readBytes().contentEquals(File(target, name).readBytes()))
                    }
                }
                return
            }
            click("echo")
            click("new")
            await("send")
            check(await("prompt").text.toString() == "Olá")
            check(panel.findViewWithTag<View>("preview_output") == null)
            click("send")
            check(await("output").text.toString() == "Echo: Olá")
            check(panel.findViewWithTag<View>("preview_usage") == null)
            click("reconnect")
            await("send")
            check(await("output").text.toString() == "Echo: Olá")
            await("prompt").text = "/counter"
            click("send")
            val old = await("send")
            click("deny")
            await("send") { it !== old }
            check(panel.findViewWithTag<View>("preview_allow") == null)
            await("prompt").text = "/counter"
            click("send")
            click("cancel_request")
            await("send") { panel.findViewWithTag<View>("preview_allow") == null }
            await("prompt").text = "/counter"
            click("send")
            click("allow")
            await("output") { it.text.toString() == "Counter: 1" }
            click("reconnect")
            check(await("output").text.toString() == "Counter: 1")
            val child = requireNotNull(panel.runningChild)
            check(child.isAlive)
            click("bun")
            check(exited)
            panel.close()
            verifyClosedRust(activity.noBackupFilesDir, child, listOf("Olá", "/counter", "/counter", "/counter"))
        } finally {
            panel.close()
            panel.close()
            controller.pause().stop().destroy()
        }
    }
}
