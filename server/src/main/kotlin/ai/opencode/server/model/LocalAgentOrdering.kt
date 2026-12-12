package ai.opencode.server.model

import ai.opencode.core.sharing.FileDirectory
import ai.opencode.core.sharing.SharedKey

object LocalAgentOrdering {
    val manual = SharedKey.fileStorage<List<String>>(FileDirectory.Documents, "agent-picker-order-v2.json", emptyList())

    fun ordered(agents: List<OpenCodeAutocompleteAgent>, custom: List<String>, preferred: List<String>): List<OpenCodeAutocompleteAgent> {
        val ranks = preferred.withIndex().associate { it.value to it.index }
        val customRanks = custom.withIndex().associate { it.value to it.index }
        return agents.sortedWith(compareBy({ ranks[it.id] ?: Int.MAX_VALUE }, { customRanks[it.name] ?: -1 }))
    }

    val order = SharedKey.fileStorage<List<String>>(FileDirectory.Documents, "standalone-agent-order.json", emptyList())
}
