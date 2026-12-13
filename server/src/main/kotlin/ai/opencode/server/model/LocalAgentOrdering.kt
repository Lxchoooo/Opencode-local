package ai.opencode.server.model

import ai.opencode.core.sharing.FileDirectory
import ai.opencode.core.sharing.SharedKey

object LocalAgentOrdering {
    val order = SharedKey.fileStorage<List<String>>(FileDirectory.Documents, "standalone-agent-order.json", emptyList())
}
