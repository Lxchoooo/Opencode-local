package ai.opencode.app.local

import android.graphics.Rect
import android.graphics.Bitmap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenVisionTests {
    private fun element(text: String) = ScreenVision.Element("0", text, Rect(0,0,100,50), null, "TextView")
    @Test fun actionRequiresFreshSessionAndConsumesRevision() = runBlocking {
        val v = ScreenVision()
        var count = 0
        v.actionHandler = { _,_,_,_ -> count++; true }
        v.enable("one", ScreenVision.Mode.Auto)
        val list = listOf(element("Hello").copy(tappable = true))
        v.hierarchy("fixture.app",list,false,800,1200,16)
        suspend fun permits(rev: Long, id: String = "one", action: String = "tap") =
            runCatching { v.act(id, "0", rev, action) }.isSuccess
        assertFalse(permits(v.state.value.revision))
        v.allowActions("one",true)
        val rev = v.state.value.revision
        assertFalse(permits(rev,"other"))
        assertFalse(permits(rev,"one","scroll_forward"))
        assertFalse(permits(rev,"one","type"))
        assertEquals(0,count)
        assertTrue(permits(rev))
        assertFalse(permits(rev))
        assertEquals(1,count)
        v.hierarchy("fixture.app",list,true,800,1200,16)
        assertFalse(permits(v.state.value.revision))
        v.enable("two", ScreenVision.Mode.Auto)
        assertFalse(v.state.value.actions)
        assertFalse(permits(rev))
        assertEquals(1,count)
        v.stop()
    }

    @Test fun sameElementsInDifferentWindowInvalidateApproval() {
        val v = ScreenVision()
        v.actionHandler = { _,_,_,_ -> false }
        v.enable("one",ScreenVision.Mode.Auto)
        v.allowActions("one",true)
        val rows = listOf(element("Button").copy(tappable = true))
        v.hierarchy("demo",rows,false,800,1200,11)
        val approved = v.state.value
        v.hierarchy("demo",rows,false,800,1200,12)
        assertFalse(v.valid("one",approved))
        val other = v.state.value
        v.allowActions("one",false)
        assertFalse(v.valid("one",other))
        v.stop()
    }

    @Test fun selectedRegionExcludesOutsideHierarchyText() {
        val vision = ScreenVision()
        vision.enable("ses_region", ScreenVision.Mode.Region)
        vision.region = Rect(0,0,5000,5000)
        vision.hierarchy("fixture.app", listOf(
            element("inside").copy(bounds=Rect(0,0,20,20)),
            element("outside").copy(id="1",bounds=Rect(80,80,100,100)),
        ),false,100,100)
        val elements = vision.read("ses_region").getJSONArray("elements")
        assertEquals(1,elements.length())
        assertEquals("inside",elements.getJSONObject(0).getString("text"))
        vision.stop()
    }
    @Test fun readingsRequireExplicitSessionAndStopRevokesIt() {
        val vision = ScreenVision()
        assertThrows(IllegalStateException::class.java) { vision.read("ses_test") }
        vision.enable("ses_test", ScreenVision.Mode.Text)
        vision.hierarchy("fixture.app", listOf(element("Build failed")), false, 1080, 2400)
        val reading = vision.read("ses_test")
        assertFalse(reading.getBoolean("complete"))
        assertEquals("Build failed",reading.getJSONArray("elements").getJSONObject(0).getString("text"))
        assertThrows(IllegalStateException::class.java) { vision.read("ses_other") }
        vision.stop()
        assertFalse(vision.state.value.active)
        assertThrows(IllegalStateException::class.java) { vision.read("ses_test") }
    }
    @Test fun hierarchyChangesReportActualDeltasAndSwitchingSessionsDropsImagesPermission() {
        val vision = ScreenVision()
        vision.enable("ses_test", ScreenVision.Mode.Auto)
        vision.hierarchy("fixture.app", listOf(element("before")), false, 1080,2400)
        val revision = vision.state.value.revision
        vision.hierarchy("fixture.app", listOf(element("before")), false, 1080,2400)
        assertEquals(revision, vision.state.value.revision)
        assertTrue(vision.state.value.changed.isEmpty())
        vision.hierarchy("fixture.app", listOf(element("after")), false, 1080,2400)
        assertEquals(listOf("0"), vision.state.value.changed)
        vision.hierarchy("fixture.app", emptyList(), false,1080,2400)
        assertEquals(listOf("0"),vision.state.value.removed)
        vision.externalImages = true
        vision.enable("ses_other",ScreenVision.Mode.Text)
        assertFalse(vision.externalImages)
        assertTrue(vision.state.value.elements.isEmpty())
    }
    @Test fun identicalFramesKeepTheRevisionAndChangedPixelsInvalidateIt() = runBlocking {
        val vision = ScreenVision()
        vision.enable("ses_test", ScreenVision.Mode.Auto)
        vision.hierarchy("fixture.app", (0..3).map { element("text$it").copy(id = "$it") },false,100,100)
        fun frame(color: Int) = Bitmap.createBitmap(20,20,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        vision.frame(frame(android.graphics.Color.BLACK))
        val first = vision.state.value.revision
        vision.frame(frame(android.graphics.Color.BLACK))
        assertEquals(first,vision.state.value.revision)
        vision.frame(frame(android.graphics.Color.WHITE))
        assertTrue(vision.state.value.revision > first)
        vision.stop()
    }
    @Test fun imageRequiresIndependentConsentAndHighlightRejectsWrongRevision() {
        val vision = ScreenVision()
        vision.enable("ses_test", ScreenVision.Mode.Text)
        vision.hierarchy("fixture.app",listOf(element("element")),false,1080,2400)
        assertThrows(IllegalStateException::class.java) { vision.image("ses_test") }
        assertThrows(IllegalStateException::class.java) { vision.highlight("ses_test","0",vision.state.value.revision-1) }
        var rect: Rect? = null
        vision.highlight = { rect = it }
        vision.highlight("ses_test","0",vision.state.value.revision)
        assertEquals(Rect(0,0,100,50),rect)
    }
}
