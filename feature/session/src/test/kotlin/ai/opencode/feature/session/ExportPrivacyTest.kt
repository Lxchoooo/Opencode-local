package ai.opencode.feature.session

import ai.opencode.server.model.OpenCodeExportFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.junit.Assert.*

class ExportPrivacyTest {
    @Test fun exportsActivityAndOptionalOutput() {
        val body = """{"data":{"info":{"title":"Demo"},"messages":[
          {"info":{"role":"user"},"parts":[{"type":"text","text":"teste"}]},
          {"type":"assistant","content":[{"type":"reasoning","text":"internal-only"},{"type":"tool","name":"github_list_commits","state":{"status":"completed","input":{"x":"private-input"},"content":[{"type":"text","text":"saida ghp_1234567890123456"}]}}]},
          {"role":"assistant","content":"pronto"}]}}""".encodeToByteArray()
        for (detailed in listOf(true)) {
            val bytes = body
            for (format in OpenCodeExportFormat.entries) {
                val text = SessionExport.content(bytes, format).decodeToString()
                assertTrue(text.contains("teste") && text.contains("pronto"))
                assertTrue(text.contains("github_list_commits") && text.contains("concluída"))
                assertTrue(text.contains("saida"))
                assertFalse(text.contains("private-input") || text.contains("internal-only") || text.contains("ghp_"))
            }
        }
    }

    @Test fun longToolAndShell() {
        val tail = "a".repeat(25000) + " final-da-saida"
        val payload = """{"data":{"info":{"id":"ses_abc"},"messages":[{"type":"assistant","content":[{"type":"tool","name":"bash","state":{"status":"error","input":{"command":"git status","headers":{"Authorization":"internal-value"}},"output":"$tail","error":"falhou"}}]},{"type":"shell","command":"echo ok","output":{"output":"ok shell"}}]}}""".encodeToByteArray()
        for (format in OpenCodeExportFormat.entries) {
            val text = SessionExport.content(payload,format).decodeToString()
            assertTrue(text.contains(tail) && text.contains("git status") && text.contains("ok shell"))
            assertFalse(text.contains("internal-value"))
        }
    }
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
            for (i in listOf("01","02","04","07","08","09","10","11")) assertFalse(text.contains("secret-" + i))
            for (i in listOf("03","05","06")) assertTrue(text.contains("secret-" + i))
            assertFalse(text.contains("ghp_"))
        }
        assertTrue(Json.parseToJsonElement(output.last()).jsonObject.containsKey("data"))
        assertArrayEquals(original,payload)
    }
}
