package ai.opencode.app.local

import android.app.Application
import org.robolectric.RuntimeEnvironment
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalApkLintTests {
    @Test fun exactFileRequiresAuthorizationThenStreamsThroughWholeWorkflow() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val folder = File(context.noBackupFilesDir, "standalone").apply { deleteRecursively(); mkdirs() }
        val project = File(folder, "projects/current").apply { mkdirs() }
        val apk = File(project, "owned-fixture.apk").apply { ZipOutputStream(outputStream()).use { zip -> zip.putNextEntry(ZipEntry("AndroidManifest.xml")); zip.write(byteArrayOf(3, 0, 8, 0)); zip.closeEntry() } }
        val bytes = ByteArrayOutputStream().also { output -> ZipOutputStream(output).use { zip -> zip.putNextEntry(ZipEntry("sources/Fixture.java")); zip.write("class Fixture {}".toByteArray()); zip.closeEntry() } }.toByteArray()
        val requests = AtomicInteger()
        var uploaded = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); requests.incrementAndGet()
            val content = when (request.url.encodedPath) {
                "/v1/jobs" -> {
                    val buffer=okio.Buffer()
                    request.body!!.writeTo(buffer)
                    val body=JSONObject(buffer.readUtf8())
                    assertEquals("T3015",body.getString("tool_id"))
                    assertEquals("apk-decompiler",body.getString("mode"))
                    assertEquals("jadx",body.getJSONObject("options").getString("engine"))
                    assertEquals(LocalFiles.digest(apk.readBytes()),body.getJSONArray("files").getJSONObject(0).getString("sha256"))
                    assertNotNull(request.header("Idempotency-Key"))
                    """{"job_id":"fixture","token":"secret-test","uploads":[{"idx":0,"name":"owned-fixture.apk","url":"/v1/upload/signed","method":"PUT"}]}""".toByteArray()
                }
                "/v1/upload/signed" -> {
                    assertNull(request.header("Authorization"))
                    val buffer=okio.Buffer()
                    request.body!!.writeTo(buffer)
                    assertArrayEquals(apk.readBytes(),buffer.readByteArray())
                    uploaded=true
                    "{}".toByteArray()
                }
                "/v1/jobs/fixture/commit" -> {
                    assertEquals("Bearer secret-test",request.header("Authorization"))
                    assertTrue(uploaded)
                    "{}".toByteArray()
                }
                "/v1/jobs/fixture" -> """{"status":"ready","result":{"files":[{"index":0,"name":"jadx-sources.zip","sha256":"${LocalFiles.digest(bytes)}","bytes":${bytes.size}}]}}""".toByteArray()
                "/v1/jobs/fixture/download" -> {
                    assertEquals("0",request.url.queryParameter("file"))
                    assertEquals("Bearer secret-test",request.header("Authorization"))
                    """{"url":"/v1/download/signed"}""".toByteArray()
                }
                "/v1/download/signed" -> { assertNull(request.header("Authorization"));bytes }
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(content.toResponseBody()).build()
        }.build()
        val service = LocalApkLint(context, client)
        try {
            val id = JSONObject(service.request(apk.name, project.path)).getString("id")
            await { service.state.value.first().stage == "awaiting_authorization" }
            assertEquals(0, requests.get()); assertFalse(uploaded)
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { JSONObject(service.awaitResult(id)) }
            assertFalse(waiting.isCompleted)
            service.authorize(id, true)
            assertEquals("done", waiting.await().getString("stage"))
            val result = service.state.value.first()
            assertEquals(result.detail, "done", result.stage)
            assertEquals("class Fixture {}", File(result.result, "sources/Fixture.java").readText())
            assertTrue(File(result.result).canonicalFile.toPath().startsWith(project.canonicalFile.toPath()))
            assertEquals(6, requests.get())
            assertFalse(service.status(id).contains("secret-test"))
            assertTrue(apk.isFile && apk.length() > 4)
            val denied = JSONObject(service.request(apk.path, project.path)).getString("id")
            await { service.state.value.last().stage == "awaiting_authorization" }
            service.authorize(denied, false)
            assertEquals(6, requests.get()); assertEquals("denied", service.state.value.last().stage)
        } finally { folder.deleteRecursively(); client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }
    @Test fun localBridgeValidationAndSizeMatrix() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val folder = File(context.noBackupFilesDir, "standalone").apply { deleteRecursively(); mkdirs() }
        val project = File(folder, "projects/current").apply { mkdirs() }
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { requests.incrementAndGet(); throw java.io.IOException("offline") }.build()
        val service = LocalApkLint(context,client)
        val bridge = LocalDeviceBridge(context,WirelessAdb())
        val apk = File(project,"sample.apk")
        try {
            ai.opencode.core.dependencies.withDependenciesSuspending({ this[LocalApkLint] = service }) {
                suspend fun dispatch(method:String, name:String = "", args:JSONObject = JSONObject()) =
                    bridge.dispatch(JSONObject().put("id",1).put("method",method)
                        .put("params",JSONObject().put("name",name).put("arguments",args))).getJSONObject("result")
                val tools = dispatch("tools/list").getJSONArray("tools")
                val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
                assertTrue(names.containsAll(listOf("apklint_decompile","apklint_status","apklint_cancel","apklint_wait","github_action_wait")))
                val args = JSONObject().put("path",apk.name).put("project_directory",project.path)
                suspend fun request() = dispatch("tools/call","apklint_decompile",args)
                java.io.RandomAccessFile(apk,"rw").use { it.setLength(LocalApkLint.MAX_APK+1) }
                assertTrue(request().getBoolean("isError"))
                apk.writeText("invalid")
                assertFalse(request().getBoolean("isError"))
                await { service.state.value.last().stage=="failed" }
                val generator = System.getenv("OC_SIGNED_FIXTURE")
                for (size in if(generator==null) listOf(0) else listOf(0,16,100,250,400,499)) {
                    if (generator!=null) {
                        val process=ProcessBuilder("bash",generator,apk.absolutePath,size.toString()).redirectErrorStream(true).start()
                        val output=process.inputStream.bufferedReader().readText()
                        assertEquals(output,0,process.waitFor())
                    } else ZipOutputStream(apk.outputStream()).use { zip ->
                        zip.putNextEntry(ZipEntry("AndroidManifest.xml")); zip.write(byteArrayOf(3,0,8,0)); zip.closeEntry()
                    }
                    val result=request()
                    assertFalse(result.toString(),result.getBoolean("isError"))
                    val id = JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text")).getString("id")
                    await { service.state.value.last().stage=="awaiting_authorization" }
                    val status=dispatch("tools/call","apklint_status",JSONObject().put("id",id))
                    assertTrue(status.toString().contains("awaiting_authorization"))
                    assertEquals(apk.length(),service.state.value.last().bytes)
                    println("Prepared locally: ${apk.length()} bytes")
                    assertEquals(0,requests.get())
                    dispatch("tools/call","apklint_cancel",JSONObject().put("id",id))
                    assertEquals("denied",service.state.value.last().stage)
                    val denied=dispatch("tools/call","apklint_status",JSONObject().put("id",id).put("wait_stage","preparing"))
                    assertTrue(denied.getBoolean("isError"))
                    assertTrue(denied.toString().contains("denied"))
                }
                assertFalse(request().getBoolean("isError"))
                await { service.state.value.last().stage=="awaiting_authorization" }
                service.authorize(service.state.value.last().id,true)
                await { service.state.value.last().stage=="failed" }
                assertEquals(1,requests.get())
            }
        } finally { bridge.close(); folder.deleteRecursively(); client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }
    private fun await(check: () -> Boolean) {
        val deadline = System.nanoTime() + 45_000_000_000L
        while (!check() && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue("Timed out waiting for real workflow", check())
    }
}
