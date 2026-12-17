package ai.opencode.feature.composer.modelpicker

import ai.opencode.core.ui.OpenCodeAppTheme
import ai.opencode.server.model.OpenCodeModel
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OnePickerCatalogLayoutTests {
    @Test fun largeCatalogLimitsCanGrowTheRowOnANarrowViewport() {
        val base = OpenCodeModel(modelID = "fixture", providerID = "opencode", name = "Fixture")
        val catalog = base.copy(contextLimit = 4_194_304, outputLimit = 4_194_304)
        val without = height(base)
        val with = height(catalog)
        assertTrue("Catalog facts require vertical space at 2×: " + with + " vs " + without, with > without + 10f)
    }

    private fun height(model: OpenCodeModel): Float {
        val row = OnePickerRowItem(
            sectionID = "zen", idPrefix = "test", model = model, shortName = model.name,
            providerTitle = "OpenCode Zen", providerSubtitle = "OpenCode Zen",
            isCurrent = false, isFavorite = false, inFavoritesSection = false,
            isAdjustable = false, shownLevel = null, levelLabel = "",
            hasParsedSearchLevel = false, rowHeight = 44.0, levelAlpha = 1.0,
        )
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            val density = activity.resources.displayMetrics.density
            val view = ComposeView(activity)
            activity.setContentView(view)
            view.setContent {
                OpenCodeAppTheme {
                    CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                        OnePickerRowCell(row, OnePickerListActions())
                    }
                }
            }
            shadowOf(Looper.getMainLooper()).idle()
            view.measure(
                View.MeasureSpec.makeMeasureSpec((280 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            return view.measuredHeight / density
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
