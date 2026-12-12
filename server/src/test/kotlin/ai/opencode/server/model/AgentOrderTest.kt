package ai.opencode.server.model

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentOrderTest {
    @Test fun customAgentsFollowRealDefaultsUnlessManuallyMoved() {
        val agents = listOf("custom","build","plan","added").map { OpenCodeAutocompleteAgent.named(it) }
        assertEquals(listOf("build","plan","custom","added"),LocalAgentOrdering.ordered(agents, listOf("custom","added"), emptyList()).map { it.id })
        assertEquals(listOf("custom","plan","build","added"),LocalAgentOrdering.ordered(agents,listOf("custom","added"), listOf("removed","custom","plan","build")).map { it.id })
    }
}
