package ai.opencode.app.local
import ai.opencode.feature.transcript.*
import ai.opencode.feature.transcript.user.TranscriptUserMessage
import ai.opencode.feature.transcript.user.TranscriptUserMessageView
import ai.opencode.feature.transcript.markdown.InlineText
import ai.opencode.core.dependencies.withDependencies
import ai.opencode.core.strings.StringsClient
import ai.opencode.core.ui.OpenCodeAppTheme
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.server.model.*
import ai.opencode.feature.transcript.TranscriptEntry
import ai.opencode.feature.transcript.RowProps
import ai.opencode.feature.transcript.rows.TranscriptEntryView
import ai.opencode.feature.transcript.markdown.OpenCodeMarkdownBlock
import ai.opencode.feature.transcript.markdown.ui.MarkdownBlockView
import ai.opencode.feature.media.AgentFileCards
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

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
    @Test fun previewServesOnlyReferencedAssets() {
        val base = java.nio.file.Files.createTempDirectory("preview").toFile()
        try {
            val folder = base.resolve("folder").apply { mkdir() }
            folder.resolve("calc.js").writeText("console.log(12*8)")
            folder.resolve("main.css").writeText("body{color:green}")
            folder.resolve("notes.txt").writeText("private")
            base.resolve("secret.js").writeText("private")
            val page = PreviewPage.build("html", """<link href="main.css" rel="stylesheet"><script src="./calc.js?v=2"></script><script src="../secret.js"></script>""", folder)
            assertEquals(setOf("index.html", "calc.js", "main.css"), page.assets.keys)
            PreviewServer(page).use { server ->
                val root = URL(server.url)
                assertEquals("127.0.0.1", root.host)
                assertEquals(page.assets.getValue("index.html"), root.readText())
                assertEquals("console.log(12*8)", URL(root, "calc.js?v=2").readText())
                for (path in listOf("/index.html","notes.txt","../secret.js","fake.js")) {
                    val request = URL(root,path).openConnection() as java.net.HttpURLConnection
                    assertEquals(404,request.responseCode)
                    request.disconnect()
                }
            }
            val js = PreviewPage.build("js", "console.log(42)", null)
            assertEquals("console.log(42)", js.assets["main.js"])
            assertTrue(js.assets.getValue("index.html").contains("type=\"module\""))
            val css = PreviewPage.build("css", "main {margin:0}", null)
            assertTrue(css.assets.getValue("index.html").contains("style.css"))
        } finally { base.deleteRecursively() }
    }

    @Test fun browserStaysAliveAndConsoleIsOptIn() {
        val activity = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).setup()
        val host = activity.get()
        host.getSharedPreferences("agent-browser-v1", 0).edit().clear().commit()
        val runtime = LocalBrowserRuntime(host.applicationContext)
        try {
            val owner = "/tmp/opencode-browser-test"
            runtime.visibility(true)
            runtime.attach(host)
            val url = "https://example.test/app"
            runBlocking { runtime.execute("browser_open", JSONObject().put("project_directory", owner).put("url", url)) }
            val web = runtime.attach(host)
            web.webViewClient.onPageStarted(web,url,null)
            web.webViewClient.onPageFinished(web,url)
            web.webChromeClient!!.onConsoleMessage(android.webkit.ConsoleMessage("error-demo",url,9,android.webkit.ConsoleMessage.MessageLevel.ERROR))
            val args = JSONObject().put("panel", "console").put("project_directory", owner)
            assertThrows(IllegalStateException::class.java) { runBlocking { runtime.execute("browser_devtools", args) } }
            runtime.allowScripts(true)
            runtime.visibility(false)
            runtime.detach(host)
            var released = false
            runtime.onRelease = { released = true }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(125,java.util.concurrent.TimeUnit.SECONDS)
            assertFalse(released)
            assertSame(web,runtime.attach(host))
            val before = runtime.state.value.active
            val other = runtime.newTab("https://example.test/other")
            assertNotEquals(before,other)
            runtime.select(before)
            assertSame(web,runtime.attach(host))
            runtime.select(before)
            val result = runBlocking { runtime.execute("browser_devtools",args) }
            assertTrue(result.toString().contains("error-demo"))
            runtime.manual(true)
            assertThrows(IllegalStateException::class.java) { runBlocking { runtime.execute("browser_devtools", args) } }
            runtime.manual(false)
            runtime.allowScripts(false)
            assertThrows(IllegalStateException::class.java) { runBlocking { runtime.execute("browser_devtools", args) } }
        } finally { runtime.destroy(); activity.pause().stop().destroy() }
    }

    @Test fun browserToolsPublishedToAgent() = fixture { bridge ->
        val tools = runBlocking {
            bridge.dispatch(JSONObject().put("id", 7).put("method", "tools/list"))
                .getJSONObject("result").getJSONArray("tools")
        }
        val byName = (0 until tools.length()).map { tools.getJSONObject(it) }.associateBy { it.getString("name") }
        assertTrue(byName.containsKey("browser_javascript"))
        assertFalse(byName.containsKey("local_preview"))
        assertTrue(byName.getValue("browser_devtools").toString().contains("console"))
        assertEquals("panel", byName.getValue("browser_devtools").getJSONObject("inputSchema").getJSONArray("required").getString(0))
        assertTrue(byName.getValue("browser_extension").getJSONObject("inputSchema").getJSONObject("properties").has("id"))
    }

    @Test fun browserOriginScope() {
        val site = BrowserWorkbench.site("https://EXAMPLE.test:443/list?q=lost")
        assertEquals("https://example.test", site)
        assertEquals("http://127.0.0.1:8080", BrowserWorkbench.site("http://127.0.0.1:8080/home"))
        for (url in listOf("about:blank","file:///a","content://abc","https://a@b.test","http://example.test/"))
            assertEquals("", BrowserWorkbench.site(url))
        val bench = BrowserWorkbench(RuntimeEnvironment.getApplication())
        val archive = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(archive).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
            zip.write("""{"name":"Docs","manifest_version":3,"content_scripts":[{"matches":["https://example.test/*"],"js":["main.js"]}]}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("main.js"))
            zip.write("document.title".toByteArray())
            zip.closeEntry()
        }
        assertEquals("Docs" to "document.title", bench.unpack(archive.toByteArray(), site))
        assertThrows(IllegalArgumentException::class.java) { bench.unpack(archive.toByteArray(), "https://other.test") }
        bench.save(site,"Sample", "document.title")
        val id = bench.scripts(site).single().id
        assertFalse(bench.allowed(id))
        assertTrue(bench.scripts("https://example.test:444").isEmpty())
        bench.share(id,true)
        assertTrue(bench.allowed(id))
        bench.resetAccess()
        assertFalse(bench.allowed(id))
        bench.remove(site,id)
        assertTrue(bench.scripts(site).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { bench.save(site, "too large", "a".repeat(24001)) }
        assertThrows(IllegalStateException::class.java) { BrowserWorkbench.expression("unknown", "") }
        System.getenv("OC_LAB_CHECKS")?.let { dir ->
            for ((mode,arg) in mapOf("page" to "", "js" to "document.title + ' ' + (21 * 2)", "dom" to "#demo", "network" to "")) {
                java.io.File(dir,"$mode.js").writeText(BrowserWorkbench.guarded(site,mode,arg))
            }
        }
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(sdk=[35], qualifiers="pt-rBR-w360dp-h720dp-night-xhdpi", application = Application::class)
    fun allBlackConversation() {
        val activity = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).setup()
        val host = activity.get()
        val runtime = LocalBrowserRuntime(host.applicationContext)
        val block = OpenCodeMarkdownBlock(1, OpenCodeMarkdownBlock.Kind.Code(
            OpenCodeMarkdownBlock.HighlightedCode("function total(itens) {\n  const soma = (s, i) => s + i.preco\n  return itens.reduce(soma, 0)\n}", "javascript carrinho.js")))
        fun tool(name: String, key: String, value: String, output: String) =
            OpenCodeTranscriptItem.Tool(name, OpenCodeToolCall(name, name=name, status=OpenCodeToolCall.Status.Completed,
                input=OpenCodeJSONValue.Object(mapOf(key to OpenCodeJSONValue.Str(value))), output=listOf(output), metadata=if(name == "edit") mapOf("diff" to OpenCodeJSONValue.Str("@@ -1 +1,3 @@\n-old\n+one\n+two\n+three")) else emptyMap(),
                startedAt=java.time.Instant.ofEpochMilli(1000), completedAt=java.time.Instant.ofEpochMilli(3400)))
        val tools = listOf(
            tool("read","filePath","src/carrinho.js","function total(itens) { ... }"),
            tool("edit","filePath","src/carrinho.js","OK"),
            tool("bash","command","npm test","3 testes passaram · 0 falhas"))
        val user = TranscriptUserMessage("demo","Corrige o carrinho e roda os testes.",emptyList(),emptyList(),null)
        val summary = OpenCodeMarkdownBlock(2, OpenCodeMarkdownBlock.Kind.Paragraph(
            InlineText.plain("Corrigido. O carrinho vazio agora retorna zero.")))
        try {
            withDependencies({
                this[StringsClient] = StringsClient(
                    string = { id, args -> host.resources.getString(id, *args) },
                    plural = { id, count, args -> host.resources.getQuantityString(id, count, *args) },
                )
            }) {
                for (screen in listOf("chat","compacto","resumo","shell","menor","grande","tablet")) {
                    val view = androidx.compose.ui.platform.ComposeView(host)
                    val disclosure = TranscriptDisclosureState(ai.opencode.core.sharing.TranscriptVerbosity.Medium)
                    disclosure.setOpen(TranscriptDisclosureState.Kind.ToolGroups,"group",screen != "resumo")

                    var executed = ""
                    var copied = ""
                    val ctx = TranscriptRowContext(null,null,null,disclosure,{ if (it is TranscriptAction.CopyTextTapped) copied = it.text })
                    host.setContentView(view)
                    view.setContent {
                        OpenCodeAppTheme {
                            CompositionLocalProvider(
                                ai.opencode.feature.transcript.markdown.ui.LocalWebPreview provides { type, source, _ -> executed = type + source },
                                LocalDensity provides Density(2.5f,if(screen=="grande")1.4f else 1f), LocalTranscriptRowContext provides ctx) {
                                androidx.compose.material3.Surface(color = OpenCodeTheme.colors.canvas) {
                                    Column(Modifier.fillMaxWidth().padding(horizontal=15.dp,vertical=18.dp),
                                             verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                        TranscriptUserMessageView(message=user)
                                        MarkdownBlockView(OpenCodeMarkdownBlock(3,OpenCodeMarkdownBlock.Kind.Paragraph(InlineText.plain("Vou revisar o cálculo do total."))))
                                        TranscriptEntryView(TranscriptEntry.ToolGroup("group",tools),"group",RowProps())
                                        MarkdownBlockView(summary)
                                        MarkdownBlockView(block)
                                        AgentFileCards(listOf(AgentFileReference("minha-loja.zip",media=ai.opencode.server.model.MediaFileOriginal("demo","minha-loja.zip","application/zip",248000L))), {})
                                        TranscriptEntryView(TranscriptEntry.ReplyEnd("end",listOf("Corrigido.")),"end",RowProps())
                                    }
                                }
                            }
                        }
                    }
                    val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                    looper.idle()
                    val widthPx = when(screen) { "menor","grande" -> 800; "tablet" -> 3200; else -> 1030 }
                    val heightPx = 3900
                    fun measure() {
                        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(widthPx,android.view.View.MeasureSpec.EXACTLY),
                            android.view.View.MeasureSpec.makeMeasureSpec(heightPx,android.view.View.MeasureSpec.AT_MOST))
                        view.layout(0,0,widthPx,view.measuredHeight)
                    }
                    measure()
                    fun tap(x: Float, y: Float) {
                        val t=android.os.SystemClock.uptimeMillis()
                        for (action in listOf(0,1)) {
                            val e=android.view.MotionEvent.obtain(t,t+action*20,action,x*2.5f,y*2.5f,0)
                            view.dispatchTouchEvent(e)
                            e.recycle()
                        }
                        looper.idleFor(500,java.util.concurrent.TimeUnit.MILLISECONDS)
                        measure()
                    }
                    val initial = view.measuredHeight
                    when (screen) {
                        "compacto" -> {
                            tap(82f, 390f)
                            assertTrue(view.measuredHeight < initial)
                        }
                        "shell" -> {
                            tap(90f, 294f)
                            assertTrue(view.measuredHeight > initial)
                        }
                    }
                    val image = android.graphics.Bitmap.createBitmap(widthPx,view.measuredHeight,android.graphics.Bitmap.Config.ARGB_8888)
                    view.draw(android.graphics.Canvas(image))
                    System.getenv("OC_LAB_CHECKS")?.let { dir ->
                        java.io.File(dir,"$screen.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                    }
                    image.recycle()
                    if (screen == "chat") {
                        tap(372f, 286f)
                        assertEquals("npm test", copied)
                        tap(324f, 398f)
                        assertEquals("js" + (block.kind as OpenCodeMarkdownBlock.Kind.Code).code.source, executed)
                        tap(372f, 398f)
                        assertEquals((block.kind as OpenCodeMarkdownBlock.Kind.Code).code.source, copied)
                    }
                    view.disposeComposition()
                }
            }
        } finally { runtime.destroy(); activity.pause().stop().destroy() }
    }
    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(sdk=[35], qualifiers="pt-rBR-w360dp-h720dp-night-xhdpi", application = Application::class)
    fun browserAndTranscriptRender() {
        val activity = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).setup()
        val host = activity.get()
        val runtime = LocalBrowserRuntime(host.applicationContext)
        val block = OpenCodeMarkdownBlock(1, OpenCodeMarkdownBlock.Kind.Code(
            OpenCodeMarkdownBlock.HighlightedCode("const total = itens.length;\nconsole.log(total);\n", "javascript")))
        val tools = listOf("bash", "read", "browser_devtools").map { name ->
            OpenCodeTranscriptItem.Tool(name, OpenCodeToolCall(name, name=name, status=OpenCodeToolCall.Status.Completed,
                input=OpenCodeJSONValue.Object(emptyMap()), output=emptyList(), metadata=emptyMap()))
        }
        try {
            withDependencies({
                this[StringsClient] = StringsClient(
                    string = { id, args -> host.resources.getString(id, *args) },
                    plural = { id, count, args -> host.resources.getQuantityString(id, count, *args) },
                )
            }) {
                for (width in listOf(320, 360, 1280)) for (browser in listOf(false,true)) {
                    val view = androidx.compose.ui.platform.ComposeView(host)
                    host.setContentView(view)
                    view.setContent {
                        OpenCodeAppTheme {
                            CompositionLocalProvider(LocalDensity provides Density(2f, if (width==320) 1.4f else 1f)) {
                                androidx.compose.material3.Surface(color = OpenCodeTheme.colors.canvas) {
                                    if (browser) BrowserInspector(runtime, LocalBrowserRuntime.State(url="https://example.test/home"), false, {}, {})
                                    else Column(Modifier.fillMaxSize(), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                                        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                            TranscriptEntryView(TranscriptEntry.ToolGroup("group",tools),"group",RowProps())
                                            MarkdownBlockView(block)
                                            AgentFileCards(listOf(AgentFileReference("relatorio-de-vendas.pdf")), {})
                                        }
                                    }
                                }
                            }
                        }
                    }
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    val height = 1600
                    view.measure(android.view.View.MeasureSpec.makeMeasureSpec(width*2,android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(height,android.view.View.MeasureSpec.EXACTLY))
                    view.layout(0,0,width*2,height)
                    val image = android.graphics.Bitmap.createBitmap(width*2,height,android.graphics.Bitmap.Config.ARGB_8888)
                    view.draw(android.graphics.Canvas(image))
                    assertEquals(android.graphics.Color.BLACK, image.getPixel(2,height-3))
                    System.getenv("OC_LAB_CHECKS")?.let { dir ->
                        java.io.File(dir,"$browser-$width.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                    }
                    image.recycle()
                    view.disposeComposition()
                }
            }
        } finally { runtime.destroy(); activity.pause().stop().destroy() }
    }
    @Test fun rootStatusNeverEscalatesOrEchoesOutput() = runBlocking {
        var hits = 0
        val status = RootStatus()
        suspend fun query(route: String = "root", allowed: Boolean = true, connected: Boolean = true,
                          uid: Int = 0, output: String = "0", exit: Int = 0): JSONObject =
            status.check(route,{ allowed },{ connected }) { command ->
                hits++
                assertEquals(route,command.route)
                assertTrue(command.script.contains("/system/bin/id -u"))
                JSONObject().put("route",route).put("ok",true).put("status","completed")
                    .put("uid",uid).put("exit",exit).put("output",output)
            }
        assertEquals("disabled",query(allowed=false).getString("status"))
        assertEquals("disconnected",query("adb_root",connected=false).getString("status"))
        assertEquals(0,hits)
        assertFalse(query(uid=2000).getBoolean("rootVerified"))
        assertFalse(query(exit=1).getBoolean("rootVerified"))
        assertFalse(query(output="secret").toString().contains("secret"))
        assertEquals("verified",query(output="0\n").getString("status"))
        val adbRoot = query("adb_root")
        assertFalse(adbRoot.has("diagnosticsOnly"))
        assertFalse(adbRoot.has("shellAvailable"))
        assertEquals(5,hits)
        val overdue = RootStatus(10).check("root",{true},{true}) { kotlinx.coroutines.delay(2000); JSONObject() }
        assertEquals("timeout",overdue.getString("status"))
    }

    @Test fun rootChecksRequireTheCorrectGrantAndRejectCommandInput() = fixture { bridge ->
        runBlocking {
            for (name in listOf("root_status","adb_root_status")) {
                suspend fun send(args:JSONObject) = bridge.dispatch(JSONObject().put("id",1).put("method","tools/call")
                    .put("params",JSONObject().put("name",name).put("arguments",args))).getJSONObject("result")
                val result = send(JSONObject())
                assertFalse(result.getBoolean("isError"))
                assertEquals("disabled",JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text")).getString("status"))
                assertTrue(send(JSONObject().put("command","id")).getBoolean("isError"))
            }
        }
    }

    @Test fun artifactIdentityAndAttempts() = runBlocking {
        val link = "https://github.com/org/app/actions/runs/22"
        val sha = "a".repeat(40)
        suspend fun entries(attempt: Int, artifactRun: Int, size: Long = 8, expired: Boolean = false) = GithubArtifact.list(link) {
            if (it.contains("/artifacts?")) {
                """{"total_count":1,"artifacts":[{"id":7,"name":"debug","size_in_bytes":$size,"expired":$expired,"digest":"sha256:${"b".repeat(64)}","workflow_run":{"id":$artifactRun,"head_sha":"$sha","repository_id":42}}]}"""
            } else {
                """{"id":22,"repository":{"id":42,"full_name":"org/app"},"run_attempt":$attempt,"status":"completed","conclusion":"success","head_sha":"$sha"}"""
            }
        }
        assertEquals("7",entries(1,22).single().id)
        assertTrue(entries(2,22).isEmpty())
        assertTrue(entries(1,33).isEmpty())
        assertTrue(entries(1,22,expired=true).isEmpty())
        assertTrue(entries(1,22,size=0).isEmpty())
        assertTrue(entries(1,22,size=500L*1024*1024+1).isEmpty())
        assertTrue(runCatching { GithubArtifact.signedTarget("https://x.blob.core.windows.net.fake.net/x") }.isFailure)
        assertTrue(runCatching { GithubArtifact.signedTarget("https://token@x.blob.core.windows.net/x") }.isFailure)
        assertEquals("x.blob.core.windows.net",GithubArtifact.signedTarget("https://x.blob.core.windows.net/x").host)
    }

    @Test fun checkedZipRejectsTamperingAndTraversal() {
        fun archive(path: String):ByteArray {
            val buffer = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(buffer).use {
                it.putNextEntry(java.util.zip.ZipEntry(path))
                it.write("payload".toByteArray())
                it.closeEntry()
            }
            return buffer.toByteArray()
        }
        val file = java.io.File.createTempFile("archive-test",".zip")
        try {
            fun verify(data: ByteArray, badHash: Boolean = false) {
                val hash = java.security.MessageDigest.getInstance("SHA-256").digest(data)
                    .joinToString("") { "%02x".format(it) }
                val a = GithubArtifact("org/app","22","a".repeat(40),1,"7","archive",data.size.toLong(),if (badHash) "0".repeat(64) else hash)
                a.copyChecked(data.inputStream(),file) {}
            }
            verify(archive("app.apk"))
            assertTrue(runCatching { verify(archive("app.apk"),true) }.isFailure)
            assertTrue(runCatching { verify(archive("../app.apk")) }.isFailure)
            assertTrue(runCatching { verify(archive("/absolute/app.apk")) }.isFailure)
            assertTrue(runCatching { verify(archive("sub\\app.apk")) }.isFailure)
            val data=archive("app.apk")
            val item=GithubArtifact("org/app","22","a".repeat(40),1,"7","archive",data.size.toLong(),"0".repeat(64))
            val stopped=runCatching {
                item.copyChecked(data.inputStream(),file) { throw kotlinx.coroutines.CancellationException("stopped") }
            }.exceptionOrNull()
            assertTrue(stopped is kotlinx.coroutines.CancellationException)
            assertEquals(0L,file.length())
        } finally { file.delete() }
    }

    @Test fun transportProofRequiresTheSpecificRequestAndUid() {
        val request = DeviceCommand("adb", "id -u")
        val marker = Regex("OC_[0-9a-f]{32}").find(request.script)!!.value
        fun parse(end: String) = request.receipt("text\r\n$marker:$end\r\n")
        assertTrue(parse("2000:0").getBoolean("ok"))
        assertEquals("text", parse("2000:0").getString("output"))
        assertEquals("uid_refused", parse("0:0").getString("status"))
        assertEquals("unknown", parse("2000:999").getString("status"))
        assertEquals("command_failed", parse("2000:9").getString("status"))
        assertFalse(request.receipt("claimed success").getBoolean("ok"))
        assertFalse(request.receipt("text\n$marker:2000:0\nbad").getBoolean("ok"))
        assertFalse(request.receipt("text\n$marker:2000:0\n", 1).getBoolean("ok"))
        assertFalse(DeviceCommand("adb","id").receipt("text\n$marker:2000:0\n").getBoolean("ok"))
        assertTrue(request.receipt("part\n$marker:2000:0\n\n[Prévia · 34000 bytes · log temporário completo em /tmp/sample]").getBoolean("ok"))
    }

    @Test fun checkedShellQuotingExitAndUidGuard() {
        fun run(route:String, uid:Int, cmd:String): org.json.JSONObject {
            val request = DeviceCommand(route, cmd)
            val script = request.script.replace("/system/bin/id -u", "echo $uid").replace("/system/bin/sh", "/bin/sh")
            val process = ProcessBuilder("/bin/sh", "-c", script).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            return request.receipt(output, process.waitFor())
        }
        val failed = run("root",0,"printf '%s' 'two words'; exit 23")
        assertEquals("two words", failed.getString("output"))
        assertEquals(23, failed.getInt("exit"))
        assertFalse(failed.getBoolean("ok"))
        for (route in listOf("root","adb_root")) {
            assertEquals("", run(route,2000,"echo UNEXPECTED").getString("output"))
            assertTrue(run(route,0,"true").getBoolean("ok"))
        }
        assertEquals("", run("adb",0,"echo UNEXPECTED").getString("output"))
        assertEquals("ok", run("adb",2000,"printf ok").getString("output"))
    }

    @Test fun noExtraDiagnosticArgumentsOrFallback() {
        assertThrows(IllegalStateException::class.java) { DeviceCommand.diagnostic("identity; echo bad") }
        assertThrows(IllegalStateException::class.java) { DeviceCommand("auto", "id") }
        assertThrows(IllegalArgumentException::class.java) { DeviceCommand("adb"," ") }
        assertThrows(IllegalArgumentException::class.java) { DeviceCommand("root","x".repeat(4096)) }
        assertEquals("/system/bin/id", DeviceCommand.diagnostic("identity"))
    }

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
            assertFalse(bridge.allowAdb)
            assertTrue(call("adb_shell").getBoolean("isError"))
            bridge.allowRoot = false
            bridge.allowAdb = true
            bridge.allowAdbRoot = true
            val enabled = status()
            assertTrue(enabled.getBoolean("adbRootChatAllowed"))
            assertFalse(enabled.getBoolean("rootChatAllowed"))
            assertFalse(enabled.getBoolean("connected"))
            assertTrue(call("adb_root_shell").getBoolean("isError"))
            assertTrue(call("root_shell").getBoolean("isError"))
            val linux = bridge.dispatch(JSONObject().put("id", 7).put("method", "tools/call")
                .put("params", JSONObject().put("name","root_shell")
                    .put("arguments",JSONObject().put("command", "linux-root id"))))
            assertTrue(linux.getJSONObject("result").getBoolean("isError"))
            assertTrue(linux.toString().contains("Root no chat"))
            bridge.allowAdbRoot = false
            val revoked = status()
            assertTrue(revoked.getBoolean("adbChatAllowed"))
            assertFalse(revoked.getBoolean("adbRootChatAllowed"))
            bridge.allowAdbRoot = true
            bridge.allowAdb = false
            assertFalse(bridge.allowAdbRoot)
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
