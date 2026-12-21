package ai.opencode.server.live

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ZenCatalogTest {
    @Test fun pricesMustBeExplicitAndZeroInEveryTier() {
        fun check(raw: String) = Json.parseToJsonElement(raw).isZeroTokenPrice()
        val zero = """{"input":0,"output":0.0,"cache":{"read":0,"write":0}}"""
        assertTrue(check("[$zero]"))
        for (raw in listOf("null","[]","{}","[{}]","[null]","""[{"input":0}]""",
            """[$zero,{"input":0,"output":1}]""","""[{"input":"0","output":0}]""",
            """[{"input":0,"output":0,"cache":{"read":1}}]""")) assertFalse(raw,check(raw))
    }
    @Test fun coldBootOnlyRetriesEmptyManagedLists() = runTest {
        var n=0
        assertEquals(listOf(2),readReadyModels(true) { if (++n==1) emptyList() else listOf(n) })
        assertEquals(2,n)
        n=0
        readReadyModels(false) { n++; emptyList<Int>() }
        assertEquals(1,n)
        n=0
        readReadyModels(true) { n++; emptyList<Int>() }
        assertEquals(4,n)
    }
    @Test fun leavingPickerCancelsBootRetries() = runTest {
        var calls=0
        val task=launch { readReadyModels(true) { calls++; emptyList<Int>() } }
        yield()
        task.cancel()
        task.join()
        assertEquals(1,calls)
    }
}
