package ai.opencode.feature.transcript.markdown.ui

import org.junit.Assert.*
import org.junit.Test

class TextFadeBudgetTest {
    @Test fun shortTextKeepsFadeButLargeLayersAndMathUseNormalDraw() {
        assertTrue(TextFadeBudget.eligible(2048, false))
        assertFalse(TextFadeBudget.eligible(2049, false))
        assertFalse(TextFadeBudget.eligible(5, true))
        assertTrue(TextFadeBudget.fits(1024f, 1024f))
        assertFalse(TextFadeBudget.fits(720f, 1600f))
        assertFalse(TextFadeBudget.fits(0f, 500f))
    }
}
