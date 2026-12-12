package ai.opencode.feature.transcript.markdown.ui

import org.junit.Assert.*
import org.junit.Test

class NativeCardTest {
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
    @Test fun namespacesKeys() {
        assertNotEquals(cardKey("ab","c"),cardKey("a","bc"))
        assertNotEquals(cardKey("project","x"),cardKey("project","y"))
    }
}
