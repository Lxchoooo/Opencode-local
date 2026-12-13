package ai.opencode.feature.transcript.markdown.ui

import org.junit.Assert.*
import org.junit.Test

class NativeCardTest {
    @Test fun branchingIsBoundedAndAcyclic() {
        val graph = """{"schemaVersion":1,"componentId":"map","type":"diagram","title":"Flow","fallbackText":"A to B and C","fields":[{"id":"a","type":"toggle","next":["b","c"]},{"id":"b","type":"toggle"},{"id":"c","type":"toggle"}]}"""
        assertEquals(listOf("b","c"),CardParser.parse(graph)!!.fields.first().next)
        assertNull(CardParser.parse(graph.replace("[\"b\",\"c\"]","[\"a\"]")))
        assertNull(CardParser.parse(graph.replace("[\"b\",\"c\"]","[\"missing\"]")))
    }
    @Test fun captionsAreInertAndLimited() {
        val preview = source.replace("form","notification").replace("\"title\"", "\"captions\":[\"Open\"],\"title\"")
        assertEquals(listOf("Open"),CardParser.parse(preview)!!.captions)
        assertNull(CardParser.parse(preview.replace("Open","X".repeat(33))))
    }
    @Test fun comparisonRespectsBaseline() {
        assertEquals(-0.368421, relativeChange("380", "240")!!, 0.000001)
        assertNull(relativeChange("0", "42"))
        assertNull(relativeChange("alpha", "beta"))
        assertNull(relativeChange("1", "Infinity"))
    }
    @Test fun sharesHandleEmptyTotals() {
        assertEquals(listOf(0.25, 0.75), distribution(listOf(1,3)))
        assertEquals(listOf(null, null), distribution(listOf(0,0)))
    }
    @Test fun boundedMath() {
        assertEquals(400.0,calculate("transferSeconds",listOf(1000.0,20.0))!!,0.0)
        assertNull(calculate("ratio",listOf(1.0,0.0)))
        assertNull(calculate("run",listOf(1.0)))
    }
    private val source = """{"schemaVersion":1,"componentId":"demo","type":"form","title":"Title","fallbackText":"Plain","fields":[{"id":"workers","type":"slider","min":1,"max":8,"step":1,"default":2}]}"""
    @Test fun formLengths() {
        val form = source.substringBefore("slider") + """text","minLength":2,"maxLength":4}]}"""
        val field = CardParser.parse(form)!!.fields.single()
        assertFalse(field.valid("   "))
        assertFalse(field.valid("12345"))
        assertTrue(field.valid("abcd"))
        assertNull(CardParser.parse(form.replace(":4}", ":1}")))
        assertNull(CardParser.parse(form.replace(":4}", ":161}")))
    }
    @Test fun acceptsValidData() {
        val field = CardParser.parse(source)!!.fields.single()
        assertEquals("2", field.initial)
        assertEquals(8, field.options.size)
    }
    @Test fun rejectsExecutableActions() {
        assertNull(CardParser.parse(source.replace("form","exec")))
        assertNull(CardParser.parse(source.dropLast(1) + ""","actions":[{"type":"run","command":"echo"}]}"""))
    }
    @Test fun rejectsPartialAndUnbounded() {
        assertNull(CardParser.parse(source.dropLast(1)))
        assertNull(CardParser.parse(source.replace("max\":8","max\":90000")))
        assertNull(CardParser.parse("[".repeat(25000)))
        assertNull(CardParser.parse(source + " ".repeat(65536)))
    }
    @Test fun quizRejectsMissingOrOutOfRangeAnswer() {
        val quiz=source.replace("form","quiz")
        assertNull(CardParser.parse(quiz))
        assertNull(CardParser.parse(quiz.replace("\"default\":2","\"default\":2,\"answer\":12")))
        assertEquals("4",CardParser.parse(quiz.replace("\"default\":2","\"default\":2,\"answer\":4"))!!.fields.single().answer)
    }
    @Test fun scopesKeepProjectsAndSessionsSeparate() {
        val a=cardKey("a","project","session","shared","group")
        assertNotEquals(a,cardKey("a","other","session","shared","group"))
        assertNotEquals(a,cardKey("a","project","other","shared","group"))
        assertNotEquals(a,cardKey("b","project","session","shared","group"))
    }
    @Test fun allSupportedTypesParse() {
        for(type in listOf("form","calculator","comparison","suggestions","organizer","chart","diagram","preview","notification"))
            assertEquals(type,CardParser.parse(source.replace("form",type))?.type)
    }

    @Test fun jumpCanOnlyBeClaimedOnce() {
        val queue = ai.opencode.feature.transcript.list.TranscriptJump
        queue.onOpen("server","chat","one")
        val stale=queue.pending.value!!
        queue.onOpen("server","chat","two")
        val latest=queue.pending.value!!
        assertFalse(queue.claim(stale))
        assertTrue(queue.claim(latest))
        assertFalse(queue.claim(latest))
    }

    @Test fun namespacesKeys() {
        assertNotEquals(cardKey("ab","c"),cardKey("a","bc"))
        assertNotEquals(cardKey("project","x"),cardKey("project","y"))
    }
}
