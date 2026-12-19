package ai.opencode.feature.transcript.list

/** Only identities are cached. The current snapshot still owns all row content and errors. */
internal class TranscriptArrivals {
    private val seen = HashSet<String>()
    private var previous: List<TranscriptItemID>? = null
    val isEmpty get() = seen.isEmpty()
    var showsWorking = false
        private set

    /** Snapshot lists are immutable. Scroll-only recompositions reuse the same list. */
    fun update(items: List<TranscriptItemID>): List<TranscriptItemID> {
        if (previous === items) return emptyList()
        previous = items
        showsWorking = false
        val added = ArrayList<TranscriptItemID>()
        for (item in items) {
            if (item == TranscriptItemID.Working) showsWorking = true
            if (item != TranscriptItemID.NewDivider && seen.add(item.key)) added.add(item)
        }
        return added
    }
}
