package ai.opencode.app.local

import android.app.Application
import org.robolectric.RuntimeEnvironment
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
                "/v1/uploads" -> {
                    val buffer = okio.Buffer(); request.body!!.writeTo(buffer)
                    val options = JSONObject(buffer.readUtf8()).getJSONObject("options")
                    assertEquals("jadx", options.getString("engine")); assertEquals("download", options.getString("output"))
                    "{\"jobId\":\"fixture\",\"uploadUrl\":\"https://uploads.apklint.com/fixture-upload\",\"method\":\"PUT\"}".toByteArray()
                }
                "/fixture-upload" -> { val buffer = okio.Buffer(); request.body!!.writeTo(buffer); assertArrayEquals(apk.readBytes(), buffer.readByteArray()); uploaded = true; "{}".toByteArray() }
                "/v1/jobs/fixture/start" -> { assertTrue(uploaded); "{}".toByteArray() }
                "/v1/jobs/fixture" -> "{\"status\":\"done\",\"progress\":100,\"result\":{\"downloads\":[{\"name\":\"jadx-sources.zip\",\"url\":\"https://uploads.apklint.com/result.zip\"}]}}".toByteArray()
                "/result.zip" -> bytes
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(content.toResponseBody()).build()
        }.build()
        val service = LocalApkLint(context, client)
        try {
            val id = JSONObject(service.request(apk.path, project.path)).getString("id")
            await { service.state.value.first().stage == "awaiting_authorization" }
            assertEquals(0, requests.get()); assertFalse(uploaded)
            service.authorize(id, true)
            await { service.state.value.first().stage in setOf("done", "failed") }
            val result = service.state.value.first()
            assertEquals(result.detail, "done", result.stage)
            assertEquals("class Fixture {}", File(result.result, "sources/Fixture.java").readText())
            assertTrue(File(result.result).canonicalFile.toPath().startsWith(project.canonicalFile.toPath()))
            assertEquals(5, requests.get())
            assertTrue(apk.isFile && apk.length() > 4)
            val denied = JSONObject(service.request(apk.path, project.path)).getString("id")
            await { service.state.value.last().stage == "awaiting_authorization" }
            service.authorize(denied, false)
            assertEquals(5, requests.get()); assertEquals("denied", service.state.value.last().stage)
        } finally { folder.deleteRecursively(); client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }
    private fun await(check: () -> Boolean) {
        val deadline = System.nanoTime() + 15_000_000_000L
        while (!check() && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue("Timed out waiting for real workflow", check())
    }
}
