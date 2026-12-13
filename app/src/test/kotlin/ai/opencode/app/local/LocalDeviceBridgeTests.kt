package ai.opencode.app.local

import android.app.Application
import org.robolectric.RuntimeEnvironment
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalDeviceBridgeTests {
    private fun fixture(body: (LocalDeviceBridge) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("standalone-device-tools", 0).edit().clear().commit()
        val bridge = LocalDeviceBridge(context, WirelessAdb())
        try { body(bridge) } finally { bridge.close() }
    }
    @Test fun adbRootPermissionIsIndependentOfLocalRoot() = fixture { bridge ->
        runBlocking {
            suspend fun call(name: String) = bridge.dispatch(JSONObject().put("id", 1).put("method", "tools/call")
                .put("params", JSONObject().put("name", name).put("arguments", JSONObject().put("command", "id"))))
                .getJSONObject("result")
            suspend fun status() = JSONObject(call("adb_status").getJSONArray("content").getJSONObject(0).getString("text"))
            bridge.allowRoot = false
            bridge.allowAdb = true
            bridge.allowAdbRoot = true
            val enabled = status()
            assertTrue(enabled.getBoolean("adbRootChatAllowed"))
            assertFalse(enabled.getBoolean("rootChatAllowed"))
            assertFalse(enabled.getBoolean("connected"))
            assertTrue(call("adb_root_shell").getBoolean("isError"))
            assertTrue(call("root_shell").getBoolean("isError"))
            bridge.allowAdbRoot = false
            val revoked = status()
            assertTrue(revoked.getBoolean("adbChatAllowed"))
            assertFalse(revoked.getBoolean("adbRootChatAllowed"))
        }
    }
    @Test fun mcpRequiresTokenAndRejectsBrowserOrigins() = fixture { bridge ->
        val config = bridge.configuration()
        assertFalse(config.getJSONObject("timeout").has("execution"))
        fun request(auth: Boolean, origin: Boolean = false): Pair<Int, String> {
            val url = URL(config.getString("url"))
            val body = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"fixture","version":"1"}}}"""
            return java.net.Socket(url.host, url.port).use { socket ->
                socket.soTimeout = 3000
                val headers = StringBuilder("POST /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\n")
                if (auth) headers.append("Authorization: ${config.getJSONObject("headers").getString("Authorization")}\r\n")
                if (origin) headers.append("Origin: https://example.invalid\r\n")
                socket.getOutputStream().write((headers.toString() + "\r\n" + body).toByteArray())
                val response = socket.getInputStream().bufferedReader().readText()
                response.substringBefore("\r\n").split(' ')[1].toInt() to response.substringAfter("\r\n\r\n")
            }
        }
        assertEquals(401, request(false).first)
        assertEquals(403, request(true, true).first)
        val (code, body) = request(true)
        assertEquals(200, code)
        assertEquals("OpenCode Android Device", JSONObject(body).getJSONObject("result").getJSONObject("serverInfo").getString("name"))
    }
    @Test fun toolsReportActualDisconnectedStateAndEnforceChatGates() = fixture { bridge ->
        runBlocking {
            suspend fun call(name: String): JSONObject = bridge.dispatch(JSONObject().put("id", 1).put("method", "tools/call").put("params", JSONObject().put("name", name).put("arguments", JSONObject().put("command", "id")))).getJSONObject("result")
            val status = JSONObject(call("adb_status").getJSONArray("content").getJSONObject(0).getString("text"))
            assertFalse(status.getBoolean("connected")); assertFalse(status.getBoolean("rootChatAllowed"))
            assertTrue(call("adb_shell").getBoolean("isError"))
            bridge.allowAdb = false
            assertTrue(call("adb_shell").getJSONArray("content").getJSONObject(0).getString("text").contains("desativado"))
            assertTrue(call("root_shell").getBoolean("isError"))
        }
    }
    @Test fun nativeConfigurationPreservesAdvancedFieldsAndOriginalConfig() {
        val context = RuntimeEnvironment.getApplication()
        val settings = LocalDeviceSettings(context)
        val configPath = "home/.config/opencode/opencode.json"
        settings.files.save(settings.files.read(configPath), "{\"share\":\"disabled\"}")
        val path = "home/.config/opencode/android-settings.json"
        settings.files.save(settings.files.read(path), "{\"compaction\":{\"auto\":true}}")
        settings.saveNativeConfiguration("opencode/deepseek-fixture", "build")
        assertEquals("opencode/deepseek-fixture", settings.nativeConfiguration().getString("model"))
        assertTrue(settings.nativeConfiguration().getJSONObject("compaction").getBoolean("auto"))
        assertEquals("{\"share\":\"disabled\"}", settings.files.read(configPath).text)
        assertThrows(IllegalArgumentException::class.java) { settings.saveNativeConfiguration("invalid", "build") }
    }
}
