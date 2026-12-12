package ai.opencode.app.local

import org.junit.Assert.*
import org.junit.Test

class TextReviewTests {
    @Test fun preservesTerminatorsAndUntouchedSections() {
        val diff=TextReview.compare("one\r\nkeep\nend","two\r\nkeep\nend\n")
        assertEquals(2,diff.changes.size)
        assertEquals("two\r\nkeep\nend",diff.apply(setOf(0)))
        assertEquals("one\r\nkeep\nend\n",diff.apply(setOf(1)))
        assertTrue(diff.patch(1).contains("No newline"))
        assertThrows(IllegalArgumentException::class.java){diff.apply(setOf(2))}
    }
    @Test fun roundTripsBothExtremes() {
        val rng=kotlin.random.Random(23)
        fun sample()=(0 until rng.nextInt(30)).joinToString("\n") { listOf("","a","b","c","🌱","\r").random(rng) }
        repeat(500) {
            val a=sample()
            val b=sample()
            val d=TextReview.compare(a,b)
            assertEquals(a,d.apply(emptySet()))
            assertEquals(b,d.apply(d.changes.indices.toSet()))
        }
    }
    @Test fun largeWindowIsOneBoundedChange() {
        val d=TextReview.compare("a\n".repeat(10000),"b\n".repeat(10000))
        assertEquals(1,d.changes.size)
        assertEquals(d.after,d.apply(setOf(0)))
    }
}
