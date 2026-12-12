package ai.opencode.feature.transcript.markdown.ui

import org.junit.Assert.*
import org.junit.Test

class NativeCardTest {
    @Test fun boundedMath() {
        assertEquals(400.0,calculate("transferSeconds",listOf(1000.0,20.0))!!,0.0)
        assertNull(calculate("ratio",listOf(1.0,0.0)))
        assertNull(calculate("run",listOf(1.0)))
    }
    private val source = """{"schemaVersion":1,"componentId":"demo","type":"form","title":"Title","fallbackText":"Plain","fields":[{"id":"workers","type":"slider","min":1,"max":8,"step":1,"default":2}]}"""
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
