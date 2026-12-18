package ai.opencode.feature.session

import java.util.UUID
import java.util.concurrent.TimeUnit

/** One-shot, process-local handoff. Intent extras never contain the draft or any attachment. */
object RustComposerDraft {
    const val Extra = "ai.opencode.preview.DRAFT_TICKET"
    private data class Pending(val ticket: String, val text: String, val created: Long)
    private var pending: Pending? = null

    @Synchronized
    fun offer(text: String, plainTextOnly: Boolean): String? {
        if (!plainTextOnly || text.isBlank() || text.length > 4096 || text.toByteArray().size > 4096) return null
        val ticket = UUID.randomUUID().toString()
        pending = Pending(ticket, text, System.nanoTime())
        return ticket
    }

    @Synchronized
    fun take(ticket: String): String? {
        val draft = pending ?: return null
        if (draft.ticket != ticket) return null
        pending = null
        return draft.text.takeIf { System.nanoTime() - draft.created in 0..TimeUnit.SECONDS.toNanos(30) }
    }

    @Synchronized
    fun discard(ticket: String) {
        if (pending?.ticket == ticket) pending = null
    }
}
