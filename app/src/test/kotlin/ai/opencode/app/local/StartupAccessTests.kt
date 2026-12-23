package ai.opencode.app.local

import android.app.Application
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class StartupAccessTests {
    @Test fun localRootRequiresFreshProofAndHonorsOptOut() = runBlocking {
        var answer = ManualShell.Result(0,"0\n")
        val probe = RootAccessProbe { answer }
        assertFalse(probe.enabled(null))
        assertTrue(probe.refresh())
        assertTrue(probe.enabled(null))
        assertFalse(probe.enabled(false))
        answer = ManualShell.Result(0,"2000")
        assertFalse(probe.refresh())
        assertFalse(probe.enabled(true))
        answer = ManualShell.Result(1,"0")
        assertFalse(probe.refresh())
        answer = ManualShell.Result(0,"0 extra")
        assertFalse(probe.refresh())
    }

    @Test fun failedOrMissingManagerCannotGrantAccess() = runBlocking {
        assertFalse(RootAccessProbe { error("denied") }.refresh())
        assertFalse(RootAccessProbe(20) { delay(1000); ManualShell.Result(0,"0") }.refresh())
    }

    @Test fun webDefaultsOnAndRespectsDisable() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val search = Research(app)
        assertTrue(search.enabled)
        assertEquals("https://duckduckgo.com/?q=Android%2013%20%26%2014", search.searchUrl("Android 13 & 14"))
        assertThrows(IllegalArgumentException::class.java) { search.searchUrl("token=private_value") }
        search.enabled = false
        assertFalse(Research(app).enabled)
        assertThrows(IllegalStateException::class.java) { search.searchUrl("Kotlin") }
    }
}
