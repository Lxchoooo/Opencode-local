package ai.opencode.feature.transcript.list

import org.junit.Assert.*
import org.junit.Test

class TranscriptArrivalsTest {
    @Test fun sameSnapshotIsNotTraversedDuringScrollAndNewRowsArriveOnce() {
        val tracker = TranscriptArrivals()
        var reads = 0
        val history = object : AbstractList<TranscriptItemID>() {
            override val size = 4000
            override fun get(index: Int): TranscriptItemID {
                reads++
                return TranscriptItemID.Message("$index")
            }
        }
        assertTrue(tracker.isEmpty)
        assertEquals(4000, tracker.update(history).size)
        repeat(200) { assertTrue(tracker.update(history).isEmpty()) }
        assertEquals(4000, reads)
        val end = TranscriptItemID.Message("end")
        val streaming = listOf(TranscriptItemID.Working, end, TranscriptItemID.NewDivider) + history
        assertEquals(listOf(TranscriptItemID.Working, end), tracker.update(streaming))
        assertTrue(tracker.showsWorking)
        assertTrue(tracker.update(streaming.drop(1)).isEmpty())
        assertFalse(tracker.showsWorking)
        assertTrue(tracker.update(history).isEmpty())
        assertEquals(listOf(end), TranscriptArrivals().update(listOf(end)))
    }
}
