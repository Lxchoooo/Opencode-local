package ai.opencode.feature.composer.modelpicker

import ai.opencode.server.model.OpenCodeModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnePickerSearchInputTests {
    private val first = OpenCodeModel("first", "zen", "First")
    private val intended = OpenCodeModel("gemini-2-5", "zen", "Gemini 2.5", variants = listOf("low", "high"))

    @Test fun whitespaceAndPunctuationNeverSelectAnUnrelatedModel() {
        for (query in listOf("", " \n\t", " · / — !!! ", "\u00a0")) {
            assertEquals("", query.onePickerSearchKey())
            assertNull(resolveOnePickerSearchPick(listOf(first, intended), query, setOf(first.id), listOf(intended.id)))
        }
    }

    @Test fun rankingIdentityIgnoresFormattingButTracksChangedTerms() {
        assertEquals("gemini 2.5", " Gémini/2-5 ".onePickerSearchKey())
        assertEquals("gemini 2.5", "GEMINI 2.5!!".onePickerSearchKey())
        assertEquals("gemini 2.6", "Gemini 2.6".onePickerSearchKey())
    }

    @Test fun submitPicksTheRankedMatchAndKeepsItsExplicitVariant() {
        val models = listOf(first, intended)
        val pick = checkNotNull(resolveOnePickerSearchPick(models, "Gémini 2-5 high!", setOf(first.id), emptyList()))
        assertEquals(intended, pick.model)
        assertEquals("high", pick.variant)
        assertTrue(pick.hasExplicitLevel)
        assertNull(resolveOnePickerSearchPick(models, "missing", emptySet(), emptyList()))
    }
}
