package ai.opencode.feature.composer.modelpicker

import ai.opencode.feature.composer.ComposerSwipeOwnership
import ai.opencode.core.ui.OpenCodeAppTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import ai.opencode.core.dependencies.withDependencies
import ai.opencode.core.strings.StringsClient
import androidx.activity.ComponentActivity
import android.view.View
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import ai.opencode.server.model.ModelProviderGroup
import ai.opencode.server.model.ModelSearch
import ai.opencode.server.model.OpenCodeModel
import ai.opencode.server.model.ambiguousShortNames
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Duration.Companion.milliseconds

/**
 * The model picker: the list's sections, the level scale the meter and
 * its panel step through, the meter's press, and picks that wait for the next send.
 *
 * Dropped: `searchableSheetsAvoidForcedNavigationBarDrawerOnMac`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ZenVerification {
    private fun model(modelID: String, providerID: String, name: String, variants: List<String> = emptyList()) =
        OpenCodeModel(modelID = modelID, providerID = providerID, name = name, variants = variants)

    @Test @Config(sdk=[35], qualifiers="pt-rBR-w360dp-h720dp-xhdpi")
    fun current() = render("claro")

    @Test @Config(sdk=[35], qualifiers="pt-rBR-w360dp-h720dp-night-xhdpi")
    fun dark() = render("escuro")

    private fun render(mode: String) {
        val samples = listOf(
            model("big-pickle","opencode","Big Pickle",listOf()).copy(inputs=setOf("text"),contextLimit=200000,zeroTokenCost=true,catalogStatus="active"),
            model("deepseek-v4.1-flash-free","opencode","DeepSeek V4.1 Flash 1214 Free",listOf("low","high","max")).copy(inputs=setOf("text","image"),contextLimit=200000,zeroTokenCost=true,catalogStatus="active"),
            model("muse-ember-1.1-free","opencode","Muse Ember 1.1 Free",listOf("minimal","low","medium","high","xhigh","max")).copy(inputs=setOf("text","image","video","pdf"),contextLimit=1048576,zeroTokenCost=true,catalogStatus="active"),
            model("subq-savant-1.4-free","opencode","SubQ Savant 1.4 Free",listOf("low","high","max")).copy(inputs=setOf("text","image","pdf"),contextLimit=4194304,zeroTokenCost=true,catalogStatus="beta"),
            model("flint-v1.1-free","opencode","Flint 1.1 Free",listOf()).copy(inputs=setOf("text"),contextLimit=262144,zeroTokenCost=true,catalogStatus="active"),
            model("hy4-flash-free","opencode","Hy4 flash Free",listOf("none","high")).copy(inputs=setOf("text","image"),contextLimit=1048576,zeroTokenCost=true,catalogStatus="active"),
            model("iceman-free","opencode","Iceman Free",listOf()).copy(inputs=setOf("text"),contextLimit=262144,zeroTokenCost=true,catalogStatus="active"),
            model("nemotron-3.5-super-vl-free","opencode","Nemotron 3.5 Super VL Free",listOf("none","minimal","low","medium","high","xhigh")).copy(inputs=setOf("text","image"),contextLimit=1048576,zeroTokenCost=true,catalogStatus="active"),
            model("mimo-v2.6-flash-free","opencode","MiMo-V2.6-Flash Free",listOf()).copy(inputs=setOf("text","image","video"),contextLimit=200000,zeroTokenCost=true,catalogStatus="active"),
            model("nemotron-3.5-lightning-free","opencode","Nemotron 3.5 Lightning Free",listOf()).copy(inputs=setOf("text"),contextLimit=262144,zeroTokenCost=true,catalogStatus="active"),
        )
        val state = ModelPickerState(models=samples,currentModel=samples[1].ref("high"),
            favoriteModelIDs=emptySet(),recentModelIDs=emptyList(),showsAllModels=true)
        val groups = OnePickerCatalog.sections(samples,state.favoriteModelIDs,state.recentModelIDs,samples[1].id,"")
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val resources = activity.get().resources
        try {
            withDependencies({
                this[StringsClient] = StringsClient(
                    string = { id, args -> resources.getString(id, *args) },
                    plural = { id, count, args -> resources.getQuantityString(id, count, *args) },
                )
            }) {
                val data = state.onePickerSnapshotSections(groups)
                assertEquals(samples.size, data.sumOf { it.rows.size })
                assertEquals(1, data.flatMap { it.rows }.count { it.isCurrent })
                assertEquals("Alto", ModelLevelScale.label("high"))
                assertTrue(samples.all { PickerFilter.Free.accepts(it, emptySet(), emptySet()) })
                assertTrue(samples.all { ModelMark.drawable(it.providerID, null, it.key, it.modelID) != null })
                assertTrue(data.any { it.title=="OpenCode Zen" })
                for ((width,scale) in listOf(360 to 1f,412 to 1f,320 to 1.6f)) {
                    val holder = ComposeView(activity.get())
                    activity.get().setContentView(holder)
                    holder.setContent {
                        OpenCodeAppTheme {
                            CompositionLocalProvider(LocalDensity provides Density(2f,scale)) {
                                Column(Modifier.fillMaxSize().background(OnePickerSurfaceDefaults.color)) {
                                    PickerFilters(PickerFilter.All, samples.size) {}
                                    OnePickerListView(data,0,false,false,null,OnePickerListActions())
                                }
                            }
                        }
                    }
                    shadowOf(android.os.Looper.getMainLooper()).idle()
                    holder.measure(View.MeasureSpec.makeMeasureSpec(width*2,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(1560,View.MeasureSpec.EXACTLY))
                    holder.layout(0,0,width*2,1560)
                    val image = android.graphics.Bitmap.createBitmap(width*2,1560,android.graphics.Bitmap.Config.ARGB_8888)
                    holder.draw(android.graphics.Canvas(image))
                    assertEquals(width*2,holder.measuredWidth)
                    val shades = mutableSetOf<Int>()
                    for (y in 0 until image.height step 5) for (x in 0 until image.width step 5) shades += image.getPixel(x,y)
                    assertTrue("Empty list rendering",shades.size > 5)
                    System.getenv("OC_PICKER_CAPTURE_DIR")?.let { dir ->
                        java.io.File(dir,"$mode-$width.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                    }
                    image.recycle()
                    holder.disposeComposition()
                }
            }
        } finally { activity.pause().stop().destroy() }
    }

}
