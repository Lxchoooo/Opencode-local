package ai.opencode.feature.session

import ai.opencode.server.model.OpenCodeExportFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.junit.Assert.*

class ExportPrivacyTest {
    @Test fun noRawToolStateLeavesTheApp() {
        val payload = """{"debug":"secret-07","data":{"plugin_state":"secret-08","info":{"id":"ses_abc","title":"Demo","access_token":"secret-01"},"messages":[
        {"type":"user","other":"secret-11","text":"example ghp_1234567890123456"},
        {"type":"assistant","content":[{"type":"text","text":"OK","payload":"secret-09"},{"type":"new-plugin","text":"secret-10"},{"type":"tool","name":"github",
        "state":{"input":{"payload":"secret-02"},"content":[{"type":"text","text":"secret-03"}]}}],
        "metadata":{"unknown":"secret-04"}},
        {"type":"shell","command":"secret-05","output":{"output":"secret-06"}}]}}""".encodeToByteArray()
        val original=payload.copyOf()
        val output=OpenCodeExportFormat.entries.map { SessionExport.content(payload,it).decodeToString() } +
            ExportPrivacy.encoded(payload).decodeToString()
        for(text in output) {
            assertTrue(text.contains("OK"))
            assertFalse(text.contains("secret-"))
            assertFalse(text.contains("ghp_"))
        }
        assertTrue(Json.parseToJsonElement(output.last()).jsonObject.containsKey("data"))
        assertArrayEquals(original,payload)
    }
}
