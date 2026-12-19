package ai.opencode.feature.media

import org.junit.Assert.*
import org.junit.Test

class DiffPageTest {
    @Test fun pageBreakIsNotALineBreak() {
        for (tail in listOf("+++visible", "---visible", "Index:visible", "===visible", "\\visible", "@@visible", "😃fim")) {
            for (boundary in listOf(4094, 4095, 4096, 8190)) {
                val patch = "+" + "a".repeat(boundary - 1) + tail
                val lines = (0..(patch.length - 1) / DiffPreviewLines.STRIDE).flatMap { DiffPreviewLines.page(patch, it) }
                assertEquals(patch, lines.joinToString("") { it.text })
                assertEquals(patch.drop(1), lines.joinToString("") { it.spokenBody })
                assertTrue(lines.all { it.kind == DiffPreviewLines.Kind.Added && it.text.length <= 4096 &&
                    !it.text.first().isLowSurrogate() && !it.text.last().isHighSurrogate() })
            }
        }
    }

    @Test fun realHeaderSpanningPagesIsStillHidden() {
        val patch = "+++ " + "a".repeat(4100) + "\n@@ hunk\n-velho\n+novo"
        assertTrue(DiffPreviewLines.page(patch, 0).isEmpty())
        assertEquals(DiffPreviewLines.lines(patch), DiffPreviewLines.page(patch, 1))
        assertEquals(1, DiffPreviewLines.lines(patch, 1).size)
    }
}
