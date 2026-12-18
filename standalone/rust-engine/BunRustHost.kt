package ai.opencode.app.local

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject

fun main(args: Array<String>) {
    val base = Files.createTempDirectory("roundtrip").toFile().canonicalFile
    try {
        val native = File(args[0]).canonicalFile
        BunRoundTrip().use { fixture ->
            fixture.configure(base)
            val runtime = File(base, "runtime.json").apply { writeText("{}") }
            val lease = java.util.UUID.randomUUID().toString()
            val bun = ProcessBuilder(File(native, "libopencode.so").path, "serve", "--stdio")
                .directory(File(base, "workspace").apply { mkdir() }).redirectError(ProcessBuilder.Redirect.INHERIT)
                .apply {
                    environment().clear()
                    environment().putAll(mapOf(
                        "PATH" to "/usr/bin:/bin", "HOME" to base.path, "TMPDIR" to base.path, "SHELL" to "/bin/sh",
                        "XDG_CONFIG_HOME" to "$base/.config", "XDG_DATA_HOME" to "$base/data",
                        "XDG_CACHE_HOME" to "$base/cache", "XDG_STATE_HOME" to "$base/state",
                        "OPENCODE_PASSWORD" to lease, "OPENCODE_CONFIG" to runtime.path,
                        "OPENCODE_ANDROID_PTY" to "$native/libocpty.so", "BUN_JSC_useJIT" to "false",
                        "OPENCODE_DISABLE_FFF" to "1", "OPENCODE_DISABLE_FILEWATCHER" to "1",
                        "OPENCODE_DISABLE_MODELS_FETCH" to "1",
                    ))
                }.start()
            try {
                val reader = bun.inputStream.bufferedReader()
                fixture.connect(JSONObject(reader.readLine()).getString("url"), lease)
                val id = fixture.api("session", "{}").getJSONObject("data").getString("id")
                fixture.api("session/$id/agent", """{"agent":"build"}""")
                fixture.api("session/$id/model", """{"model":{"providerID":"fixture","id":"chat"}}""")
                fun send(text: String) { fixture.api("session/$id/prompt", JSONObject().put("text", text).toString()) }
                send("BunBefore")
                fixture.verify(false)
                val rust = checkNotNull(RustMockEngine.select(File(args[1]).canonicalFile, base, RustMockEngine.Selection.Experimental()))
                rust.use {
                    check(it.process.isAlive)
                    val chat = it.createSession()
                    chat.send("draft", "RustOnlyDraft")
                    chat.send("tool", "/counter")
                    chat.reply("ask_tool", true)
                    chat.reply("ask_tool", true)
                    val rows = chat.snapshot().getJSONArray("data")
                    check(rows.length() == 2 && rows.getJSONObject(0).getString("text") == "Echo: RustOnlyDraft")
                    check(rows.getJSONObject(1).getString("text") == "Counter: 1")
                }
                check(rust.process.waitFor(5, TimeUnit.SECONDS) && rust.process.exitValue() == 0)
                check(bun.isAlive)
                fixture.verify(false)
                send("BunAfter")
                fixture.verify(true)
                println("Bun -> Rust -> same Bun session, unchanged IDs, one receipt and clean Rust exit OK")
            } finally {
                bun.outputStream.close()
                if (!bun.waitFor(10, TimeUnit.SECONDS)) bun.destroyForcibly()
            }
        }
    } finally { base.deleteRecursively() }
}
