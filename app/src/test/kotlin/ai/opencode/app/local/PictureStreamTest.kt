package ai.opencode.app.local

import java.io.ByteArrayOutputStream
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class PictureStreamTest {
    @Test fun streamsAcrossBoundaries() {
        val image = ByteArray(65542) { it.toByte() }
        val b64 = Base64.getEncoder().encodeToString(image)
        val json = """{"data":[{"b64_json":"$b64"}]}"""
        val out = ByteArrayOutputStream()
        PictureStream.decode(json.byteInputStream(),out)
        assertArrayEquals(image,out.toByteArray())
    }
    @Test fun rejectsTruncatedOrMissingContent() {
        for (json in listOf("{}", """{"b64_json":"AA==""", """{"b64_json":"*"}""")) {
            assertTrue(runCatching { PictureStream.decode(json.byteInputStream(),ByteArrayOutputStream()) }.isFailure)
        }
    }
}
