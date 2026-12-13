package ai.opencode.feature.transcript.rows

import ai.opencode.server.model.OpenCodeJSONValue
import ai.opencode.server.model.OpenCodeToolCall
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ActivityReportTests {
    private fun runCall(result: String) = OpenCodeToolCall(
        "id", name = "github_actions_run_trigger", status = OpenCodeToolCall.Status.Completed,
        input = OpenCodeJSONValue.Object(mapOf("owner" to "alice","repo" to "android","workflow_id" to "app.yml").mapValues { OpenCodeJSONValue.Str(it.value) }),
        output = listOf(result), metadata = emptyMap(), startedAt = Instant.EPOCH, completedAt = Instant.ofEpochMilli(275),
    )
    @Test fun dispatchIsNotSuccess() {
        val report = ActivityReports.report(runCall("Workflow dispatched successfully"))
        assertTrue(report.state.contains("Solicitado"))
        assertNull(report.link)
        assertTrue(report.facts.any { it.contains("275 ms") })
    }
    @Test fun completedWithoutConclusionIsNotSuccess() {
        assertTrue(ActivityReports.report(runCall("""{"run_id":123,"status":"completed"}""")).state.contains("desconhecido"))
    }
    @Test fun failedBuildShowsJobAndStep() {
        val report = ActivityReports.report(runCall("""{"run_id":123,"status":"completed","conclusion":"failure","jobs":[{"name":"arm64","steps":[{"name":"Lint","conclusion":"failure"}]}]}"""))
        assertTrue(report.failed)
        assertEquals("https://github.com/alice/android/actions/runs/123", report.link)
        assertTrue(report.facts.any { "Lint" in it })
    }
    @Test fun unknownHostCannotSupplyButton() {
        assertNull(ActivityReports.report(runCall("""{"html_url":"https://example.com/"}""")).link)
    }
    @Test fun statusMapping() {
        for ((v,w) in mapOf("queued" to "Aguardando", "in_progress" to "Em execução", "cancelled" to "Cancelado","success" to "Concluído"))
            assertEquals(w,ActivityReports.report(runCall("""{"run_id":123,"conclusion":"$v"}""")).state)
    }
    @Test fun genericSuccessIsNotWorkflowOutcome() {
        assertTrue(ActivityReports.report(runCall("""{"status":"success"}""")).state.contains("Solicitado"))
    }
    @Test fun requiresMatchingBlob() {
        val fields = runCall("").input.obj!! + ("path" to OpenCodeJSONValue.Str("x.kt"))
        val read = runCall("hello").copy(name="github_get_file_contents",input=OpenCodeJSONValue.Object(fields))
        val write = runCall("").copy(name="github_create_or_update_file",callID="b",input=OpenCodeJSONValue.Object(fields+mapOf(
            "sha" to OpenCodeJSONValue.Str("b6fc4c620b67d95f953a5c1c1230aaab5db5a1b0"),"content" to OpenCodeJSONValue.Str("world"))))
        assertEquals("-hello\n+world",ActivityReports.comparison(listOf(read,write),write))
        assertNull(ActivityReports.comparison(listOf(read.copy(output=listOf("hell")),write),write))
    }
    @Test fun authenticationErrorWins() {
        assertEquals("Falha de autenticação",ActivityReports.report(runCall("""{"conclusion":"success"}""").copy(status=OpenCodeToolCall.Status.Error,error="HTTP 401")).state)
    }
}
