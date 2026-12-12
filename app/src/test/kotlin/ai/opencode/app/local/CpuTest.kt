package ai.opencode.app.local

import org.junit.Assert.*
import org.junit.Test

class CpuTest {
    @Test fun checksElapsedAndProcessIdentity() {
        val sample=LocalMemorySnapshot.sample("1 (name with ) spaces) R 1 2 3 4 5 6 7 8 9 10 12 13 14 15 16 17 18 19 200",1000)
        assertEquals(25L,sample.ticks)
        assertEquals(200L,sample.started)
        assertNull(LocalMemorySnapshot.percent(null,sample,100))
        assertNull(LocalMemorySnapshot.percent(sample,sample.copy(started=201,time=2000),100))
        assertEquals(125.0,LocalMemorySnapshot.percent(sample,sample.copy(ticks=150,time=2000),100)!!,0.001)
    }
}
