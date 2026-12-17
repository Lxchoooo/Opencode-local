package ai.opencode.app.local

import ai.opencode.app.local.RustCheckpointAdapter.Phase
import ai.opencode.app.local.RustCheckpointAdapter.Scope
import ai.opencode.app.local.RustCheckpointAdapter.Snapshot
import ai.opencode.app.local.RustCheckpointAdapter.Unavailable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RustCheckpointAdapterTests {
    @Test fun parsesOnlyExactConsistentNativeReceipt() {
        assertEquals(Snapshot(Phase.Ready, 0uL), RustCheckpointAdapter.parse("phase=Ready\nlast_operation=0\n"))
        assertEquals(
            Snapshot(Phase.NeedsReview, ULong.MAX_VALUE),
            RustCheckpointAdapter.parse("phase=NeedsReview { id: 18446744073709551615 }\nlast_operation=18446744073709551615\n"),
        )
        for (bad in listOf(
            "phase=NeedsReview { id: 1 }\nlast_operation=2\n",
            "phase=InFlight { id: 18446744073709551616 }\nlast_operation=1\n",
            "phase=Ready\nlast_operation=0\nextra\n",
            "phase=InFlight\nlast_operation=1\n",
        )) assertThrows(Unavailable::class.java) { RustCheckpointAdapter.parse(bad) }
    }

    @Test fun acceptsOpaqueIdsButNotPathSyntax() {
        val id = "1".repeat(32)
        assertEquals(id, Scope(id, id).workspace)
        for (bad in listOf("../x", "0".repeat(31), "A".repeat(32), "1".repeat(33))) {
            assertThrows(IllegalArgumentException::class.java) { Scope(bad, id) }
            assertThrows(IllegalArgumentException::class.java) { Scope(id, bad) }
        }
    }
}
