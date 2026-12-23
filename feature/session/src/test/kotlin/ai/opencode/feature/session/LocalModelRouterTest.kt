package ai.opencode.feature.session

import ai.opencode.server.model.OpenCodeModel
import org.junit.Assert.*
import org.junit.Test

class LocalModelRouterTest {
    @Test fun freeCatalogOnlyWithinProvider() {
        val selected = OpenCodeModel("main","local","Main")
        val coder = OpenCodeModel("coder","local","Coder",zeroTokenCost=true)
        val visual = OpenCodeModel("vision","local","Vision",inputs=setOf("image"),zeroTokenCost=true)
        val models = listOf(selected, coder.copy(providerID="other"), coder, visual)
        val originalProvider = LocalModelRouter.fallbackProvider
        val before = LocalModelRouter.enabled
        try {
            LocalModelRouter.enabled = false
            assertNull(LocalModelRouter.choose(models,selected.ref,"code",emptySet(),false))
            LocalModelRouter.enabled = true
            assertEquals(coder.ref,LocalModelRouter.choose(models,selected.ref,"code",emptySet(),false))
            assertEquals(visual.ref,LocalModelRouter.choose(models,selected.ref,"code",setOf("image"),false))
            assertNull(LocalModelRouter.choose(models,selected.ref,"code",setOf("video"),false))
            LocalModelRouter.fallbackProvider = "other"
            val key = java.util.UUID.randomUUID().toString()
            assertEquals("other",LocalModelRouter.fallback(key,models,selected.ref,"code",emptySet())?.providerID)
            assertNull(LocalModelRouter.fallback(key,models,selected.ref,"code",emptySet()))
        } finally {
            LocalModelRouter.enabled = before
            LocalModelRouter.fallbackProvider = originalProvider
        }
    }
}
