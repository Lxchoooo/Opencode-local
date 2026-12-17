package ai.opencode.feature.transcript.rows

import ai.opencode.server.model.OpenCodeJSONValue
import ai.opencode.server.model.OpenCodeToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class VerificationHistoryTests {
    private val firstPlan = "188c8ac5-2be7-4ec2-8326-832cc946779f"
    private val secondPlan = "a1aef5ce-4d81-4191-aff7-25b4ab9e55a3"
    private val time = 1_820_000_000_000L

    private fun call(
        result: String,
        name: String = "task_checks",
        status: OpenCodeToolCall.Status = OpenCodeToolCall.Status.Completed,
        legacyOutputOnly: Boolean = false,
    ): OpenCodeToolCall {
        val parsed = Json.parseToJsonElement(result).jsonObject
        val history = parsed["history"]
        val metadata = if (history != null && !legacyOutputOnly) {
            mapOf("verificationHistory" to OpenCodeJSONValue.of(history))
        } else emptyMap()
        val output = if (legacyOutputOnly) result else JsonObject(parsed - "history").toString()
        return OpenCodeToolCall(
            "verification", name = name, status = status, input = OpenCodeJSONValue.Object(emptyMap()),
            output = listOf(output), metadata = metadata,
            startedAt = Instant.EPOCH, completedAt = Instant.ofEpochMilli(128),
        )
    }

    private fun created(sequence: Long = 1) =
        """{"sequence":$sequence,"at":$time,"plan":"$firstPlan","kind":"plan-created"}"""

    private fun running(sequence: Long = 2) =
        """{"sequence":$sequence,"at":${time + 1},"plan":"$firstPlan","kind":"step-state","step":"unit","from":"pending","to":"running","reason":"shell-started","attempt":$sequence}"""

    private fun passed(sequence: Long = 3, attempt: Long = 2) =
        """{"sequence":$sequence,"at":${time + 2},"plan":"$firstPlan","kind":"step-state","step":"unit","from":"running","to":"passed","reason":"shell-exited","attempt":$attempt}"""

    private fun replaced(sequence: Long = 4) =
        """{"sequence":$sequence,"at":${time + 3},"plan":"$secondPlan","kind":"plan-replaced","previousPlan":"$firstPlan"}"""

    private fun report(latest: Long, omitted: Long, vararg events: String, version: String = "1"): String =
        """{"history":{"version":$version,"latestSequence":$latest,"omitted":$omitted,"events":[${events.joinToString(",")}]}}"""

    @Test fun rendersRealCreatedStartedExitedAndReplacedEventsInWireOrder() {
        val history = requireNotNull(
            ActivityReports.report(call(report(4, 0, created(), running(), passed(), replaced()))).verificationHistory,
        )
        assertEquals(4L, history.latestSequence)
        assertEquals(0L, history.omitted)
        assertEquals(listOf(1L, 2L, 3L, 4L), history.events.map { it.sequence })
        assertEquals(listOf("plan-created", "step-state", "step-state", "plan-replaced"), history.events.map { it.kind })
        val finished = history.events[2]
        assertEquals(time + 2, finished.atMillis)
        assertEquals(firstPlan, finished.plan)
        assertEquals("unit", finished.step)
        assertEquals("running", finished.from)
        assertEquals("passed", finished.to)
        assertEquals("shell-exited", finished.reason)
        assertEquals(2L, finished.attempt)
        assertEquals(secondPlan, history.events[3].plan)
        assertEquals(firstPlan, history.events[3].previousPlan)
    }

    @Test fun acceptsEmptyAndRollingHistoryWithoutTheOmittedAttemptStart() {
        val empty = requireNotNull(ActivityReports.report(call(report(0, 0))).verificationHistory)
        assertTrue(empty.events.isEmpty())
        val rolling = requireNotNull(
            ActivityReports.report(call(report(5, 4, passed(5, 4)))).verificationHistory,
        )
        assertEquals(4L, rolling.omitted)
        assertEquals(5L, rolling.latestSequence)
        assertEquals(4L, rolling.events.single().attempt)
    }

    @Test fun anInProgressAttemptCanFinishAfterACompatiblePlanReplacement() {
        val completion = passed(4).replace(firstPlan, secondPlan).replace((time + 2).toString(), (time + 4).toString())
        val result = report(4, 0, created(), running(), replaced(3), completion)
        val history = requireNotNull(ActivityReports.report(call(result)).verificationHistory)
        assertEquals(firstPlan, history.events[1].plan)
        assertEquals(secondPlan, history.events[3].plan)
        assertEquals(history.events[1].sequence, history.events[3].attempt)
    }

    @Test fun rejectsMalformedHistoryRatherThanRenderingPartOfIt() {
        val invalid = listOf(
            report(1, 0, created(), version = "2"),
            report(1, 0, created(), version = "\"1\""),
            report(2, 0, running(), created()),
            report(2, 0, created(), created()),
            report(4, 0, created(), running(), passed(), replaced(5)),
            report(2, 1, running(3)),
            report(2, 0, created(), running().replace("\"running\"", "\"made-up\"")),
            report(2, 0, created(), running().replace("shell-started", "unknown-reason")),
            report(2, 0, created(), running().replace("shell-started", "shell-exited")),
            report(2, 0, created(), running().replace("\"attempt\":2", "\"attempt\":1")),
            report(3, 0, created(), running(), passed(attempt = 3)),
            report(2, 0, created(), running().replace("step-state", "unknown-event")),
            report(2, 0, created(), running().replace("\"step\":\"unit\"", "\"step\":4")),
            report(2, 0, created(), running().replace("\"attempt\":2", "\"attempt\":\"2\"")),
            report(1, 0, created().replace("\"at\":$time", "\"at\":-1")),
            report(2, 0, created(), "null"),
            """{"history":{"version":1,"latestSequence":1,"omitted":0,"events":"not an array"}}""",
            """{"history":true}""",
        )
        for (result in invalid) assertNull(result, ActivityReports.report(call(result)).verificationHistory)
    }

    @Test fun acceptsTheRetentionLimitButRejectsOverlongHistoryAndPayloads() {
        val transitions = (2L..25L).map { sequence ->
            val event = if (sequence % 2 == 0L) running(sequence) else passed(sequence, sequence - 1)
            event.replace("\"unit\"", "\"unit-${sequence / 2}\"")
                .replace("\"at\":${time + if (sequence % 2 == 0L) 1 else 2}", "\"at\":${time + sequence}")
        }
        val events = listOf(created()) + transitions
        val atLimit = report(24, 0, *events.take(24).toTypedArray())
        assertEquals(24, ActivityReports.report(call(atLimit)).verificationHistory?.events?.size)
        val overLimit = report(25, 0, *events.toTypedArray())
        assertNull(ActivityReports.report(call(overLimit)).verificationHistory)
        val overlongPlanId = report(1, 0, created().replace(firstPlan, "A".repeat(49)))
        assertNull(ActivityReports.report(call(overlongPlanId)).verificationHistory)
    }

    @Test fun collapsedRenderingSkipsHistoryWithoutChangingTheSummary() {
        val sample = call(report(1, 0, created()))
        val expanded = ActivityReports.report(sample)
        val collapsed = ActivityReports.report(sample, includeVerificationHistory = false)
        requireNotNull(expanded.verificationHistory)
        assertNull(collapsed.verificationHistory)
        assertEquals(expanded.state, collapsed.state)
        assertEquals(expanded.facts, collapsed.facts)
    }

    @Test fun olderFailedAndUnrelatedOutputsNeverInventHistory() {
        val oldOutput =
            """{"plan":"$firstPlan","steps":[{"id":"unit","state":"pending","ready":false}],"checksPassed":false}"""
        val old = ActivityReports.report(call(oldOutput))
        assertNull(old.verificationHistory)
        assertTrue(old.facts.contains("unit · aguarda dependências"))

        val valid = report(1, 0, created())
        assertNull(ActivityReports.report(call(valid, legacyOutputOnly = true)).verificationHistory)
        assertNull(ActivityReports.report(call(valid, name = "code_intel")).verificationHistory)
        assertNull(ActivityReports.report(call(valid, status = OpenCodeToolCall.Status.Error)).verificationHistory)
        val errorPayload = valid.replaceFirst("{", """{"isError":true,""")
        assertNull(ActivityReports.report(call(errorPayload)).verificationHistory)
    }

    @Test fun aPassedCommandAndDeclaredCoverageAreNotProofOfTheObjective() {
        val status =
            """{"plan":"$firstPlan","steps":[{"id":"unit","state":"passed"}],"checksPassed":true,"requirementsCovered":true,"verificationStatus":"commands-passed","goalVerified":false,"""
        val result = status + report(3, 0, created(), running(), passed()).removePrefix("{")
        val report = ActivityReports.report(call(result))
        assertEquals("Verificações passaram", report.state)
        assertFalse(report.failed)
        assertEquals("passed", report.verificationHistory?.events?.last()?.to)

        val stale = ActivityReports.report(call(result.replace(
            """"steps":[{"id":"unit","state":"passed"}]""",
            """"steps":[{"id":"unit","state":"stale"}]""",
        )))
        assertEquals("Verificações desatualizadas", stale.state)
        assertEquals("passed", stale.verificationHistory?.events?.last()?.to)
    }
}
