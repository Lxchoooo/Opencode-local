package ai.opencode.app.local

import ai.opencode.core.dependencies.dependency
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.Executors

@RunWith(AndroidJUnit4::class)
class BrowserInstrumentedTest {
    private fun matching(node: android.view.accessibility.AccessibilityNodeInfo?, text: String): List<android.view.accessibility.AccessibilityNodeInfo> {
        if (node == null) return emptyList()
        val result = mutableListOf<android.view.accessibility.AccessibilityNodeInfo>()
        if (node.text?.toString()?.contains(text) == true || node.contentDescription?.toString()?.contains(text) == true) result.add(node)
        for (index in 0 until node.childCount) result.addAll(matching(node.getChild(index), text))
        return result
    }
    @Test fun realSystemWebViewIsControlledThroughSameMcpAsAgent() = runBlocking<Unit> {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixtureProject = File(context.noBackupFilesDir, "standalone/projects/browser-fixture-${java.util.UUID.randomUUID()}").apply { check(mkdirs()) }
        var browserClosed = false
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val executor = Executors.newCachedThreadPool()
        executor.execute {
            while (!server.isClosed) runCatching { val socket = server.accept(); executor.execute {
                socket.use { connection ->
                    val reader = connection.getInputStream().bufferedReader(); val request = reader.readLine().orEmpty()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val body = if (request.contains("/file.txt")) "browser-downloaded-fixture" else "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><title>Owned browser fixture</title></head><body><h1>Real WebView test</h1><p id='fixture-privacy'>Fixture text stays</p><p>Password: syntheticFixtureValue42</p><input id='text'><button id='apply' onclick=\"document.getElementById('result').textContent=document.getElementById('text').value\">Apply</button><p id='result'></p><a id='testlink' href='/second?link-test-secret=placeholder#anchor'>Fixture link</a><input type='file' id='upload'><p id='chosen'></p><script>document.getElementById('upload').onchange=e=>document.getElementById('chosen').textContent='chosen:'+e.target.files[0].size;</script><div style='height:2000px'>Scroll area</div></body></html>"
                    val bytes = body.toByteArray(); connection.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: ${if(request.contains("/file.txt")) "text/plain" else "text/html"}; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()); connection.getOutputStream().write(bytes)
                }
            } }
        }
        // TCG has no KVM: warm the real activity before enforcing production MCP deadlines.
        context.startActivity(android.content.Intent(context, LocalBrowserActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        withTimeout(160000) {
            while (matching(instrumentation.uiAutomation.rootInActiveWindow, "Assumir controle manual").isEmpty() && matching(instrumentation.uiAutomation.rootInActiveWindow, "Take manual control").isEmpty()) delay(300)
        }
        android.util.Log.i("BrowserFixture", "native UI ready")
        val bridge = dependency(LocalDeviceBridge)
        suspend fun call(name: String, args: JSONObject = JSONObject()): JSONObject = bridge.dispatch(JSONObject().put("id", 1).put("method", "tools/call").put("params", JSONObject().put("name", name).put("arguments", args))).getJSONObject("result")
        suspend fun json(name: String, args: JSONObject = JSONObject()): JSONObject { val result = call(name, args); assertFalse(result.toString(), result.optBoolean("isError")); return JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text")) }
            fun clickNativeText(text: String) {
                var scrolled = false
                val deadline = android.os.SystemClock.elapsedRealtime() + 15000
                while (android.os.SystemClock.elapsedRealtime() < deadline) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    val alternatives = when(text) {
                        context.getString(ai.opencode.app.R.string.local_browser_agent_control) -> listOf(text, "Return control to AI", "Devolver controle à IA")
                        context.getString(ai.opencode.app.R.string.local_apklint_allow) -> listOf(text, "Autorizar este arquivo", "Authorize this file", "Autorizar envio", "Autorizar este envio")
                        context.getString(ai.opencode.app.R.string.local_browser_options) -> listOf(text, "Options and permissions", "Opções e permissões")
                        context.getString(ai.opencode.app.R.string.local_browser_scripts) -> listOf(text, "Allow agent JavaScript on this site", "Permitir JavaScript do agente neste site")
                        else -> listOf(text)
                    }
                    val nodes = alternatives.flatMap { matching(root, it) }
                    for (node in nodes) {
                        var current: android.view.accessibility.AccessibilityNodeInfo? = node
                        repeat(5) { if (current?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true) return; current = current?.parent }
                    }
                    if (!scrolled && text == context.getString(ai.opencode.app.R.string.local_browser_options)) {
                        fun scrollToolbar(node: android.view.accessibility.AccessibilityNodeInfo?): Boolean {
                            if (node == null) return false
                            val bounds = android.graphics.Rect(); node.getBoundsInScreen(bounds)
                            if (node.isScrollable && bounds.top in 150..210 && node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
                            for (i in 0 until node.childCount) if (scrollToolbar(node.getChild(i))) return true
                            return false
                        }
                        scrolled = scrollToolbar(root)
                    }
                    android.os.SystemClock.sleep(200)
                }
                fail("Native action not found: $text")
            }
        try {
            val fixtureOrigin = "http://127.0.0.1:${server.localPort}"
            json("browser_open", JSONObject().put("url", "$fixtureOrigin/?navigation-test-secret=placeholder#anchor"))
            withTimeout(60000) { while (json("browser_status").optString("title") != "Owned browser fixture") delay(300) }
            val diagnostics = json("browser_status")
            assertEquals(fixtureOrigin, diagnostics.getString("url"))
            assertEquals("origin_only", diagnostics.getString("url_redaction"))
            assertFalse(diagnostics.toString().contains("navigation-test-secret"))
            assertFalse(json("browser_history").toString().contains("navigation-test-secret"))
            android.util.Log.i("BrowserFixture", "fixture page ready")
            json("browser_fill", JSONObject().put("selector", "#text").put("text", "Java fixture changed"))
            json("browser_click", JSONObject().put("selector", "#apply"))
            delay(500)
            instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                try { File(context.getExternalFilesDir(null), "v6-browser-ui.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } } finally { bitmap.recycle() }
            }
            val inspected = json("browser_inspect")
            assertTrue(inspected.getString("text").contains("Java fixture changed"))
            assertTrue(inspected.getBoolean("untrusted_page_metadata"))
            assertEquals("best_effort", inspected.getString("credential_redaction"))
            assertTrue(inspected.getString("text").contains("Fixture text stays"))
            assertTrue(inspected.getString("text").contains("Password: [redacted]"))
            assertFalse(inspected.toString().contains("syntheticFixtureValue42"))
            val elements = inspected.getJSONArray("elements")
            val link = (0 until elements.length()).map(elements::getJSONObject).first { it.optString("id") == "testlink" }
            assertEquals(fixtureOrigin, link.getString("href"))
            assertFalse(inspected.toString().contains("link-test-secret"))
            assertEquals("Java fixture changed", json("browser_inspect", JSONObject().put("selector", "#result")).getString("text"))
            assertEquals("#apply", (0 until inspected.getJSONArray("elements").length()).map { inspected.getJSONArray("elements").getJSONObject(it) }.first { it.optString("id") == "apply" }.getString("selector"))
            val script = call("browser_javascript", JSONObject().put("script", "document.title")); assertTrue("Arbitrary scripts need user authorization", script.getBoolean("isError"))
            clickNativeText(context.getString(ai.opencode.app.R.string.local_browser_options))
            clickNativeText(context.getString(ai.opencode.app.R.string.local_browser_scripts))
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            val authorized = json("browser_javascript", JSONObject().put("script", "document.title"))
            assertEquals("Owned browser fixture", org.json.JSONTokener(authorized.getString("result")).nextValue())
            val screen = call("browser_screenshot").getJSONArray("content").getJSONObject(0)
            assertEquals("image", screen.getString("type")); assertTrue(screen.getString("data").length > 100)
            android.util.Log.i("BrowserFixture", "DOM, click and screenshot verified")
            // Native page touch transfers ownership to the user, blocking further writes.
            val now = android.os.SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(now, now + 30, action, 180f, 580f, 0)
                try { instrumentation.uiAutomation.injectInputEvent(event, true) } finally { event.recycle() }
            }
            delay(500)
            assertTrue(json("browser_status").getBoolean("manual_control"))
            assertTrue(call("browser_fill", JSONObject().put("selector", "#text").put("text", "blocked")).getBoolean("isError"))
            assertTrue(call("browser_screenshot").getBoolean("isError"))
            assertTrue(call("browser_close").getBoolean("isError"))
            clickNativeText(context.getString(ai.opencode.app.R.string.local_browser_agent_control))
            delay(300)
            assertFalse(json("browser_status").getBoolean("manual_control"))
            val uploadProject = fixtureProject
            val uploadFile = File(uploadProject, "owned-test.txt").apply { writeText("owned-browser-fixture") }
            android.util.Log.i("BrowserFixture", "manual takeover verified")
            val pending = json("browser_upload", JSONObject().put("path", uploadFile.path).put("selector", "#upload"))
            assertTrue(pending.getBoolean("upload_authorization_pending"))
            clickNativeText(context.getString(ai.opencode.app.R.string.local_apklint_allow))
            withTimeout(15000) { while (!json("browser_inspect").getString("text").contains("chosen:${uploadFile.length()}")) delay(200) }
            android.util.Log.i("BrowserFixture", "approved file chooser verified")
            json("browser_scroll", JSONObject().put("y", 400))
            val current = json("browser_tabs").getString("active_tab")
            json("browser_tab", JSONObject().put("action", "new").put("url", "http://127.0.0.1:${server.localPort}/second"))
            json("browser_tab", JSONObject().put("action", "select").put("id", current))
            assertTrue(json("browser_tabs").getJSONArray("tabs").length() >= 2)
            assertTrue(json("browser_history").getJSONArray("history").length() > 0)
            val project = fixtureProject
            val transfer = json("browser_download", JSONObject().put("url", "http://127.0.0.1:${server.localPort}/file.txt").put("project_directory", project.path))
            val target = File(transfer.getString("destination"))
            withTimeout(30000) { while (!target.exists()) delay(100) }
            assertEquals("browser-downloaded-fixture", target.readText())
            withTimeout(15000) {
                while (true) {
                    val close = call("browser_close")
                    if (!close.optBoolean("isError")) { browserClosed = true; break }
                    assertTrue(close.toString(), close.getJSONArray("content").getJSONObject(0).getString("text").contains("Aguarde as transferências"))
                    delay(100)
                }
            }
        } finally {
            server.close(); executor.shutdownNow()
            if (!browserClosed) runCatching { json("browser_close") }
            fixtureProject.deleteRecursively()
        }
    }
}
