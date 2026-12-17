package ai.opencode.feature.composer.modelpicker

import ai.opencode.core.ui.OpenCodeAppTheme
import ai.opencode.server.model.HarnessEffort
import ai.opencode.server.model.OpenCodeModel
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class OnePickerCatalogLayoutTests {
    @Test fun catalogLimitsAreFullyLaidOutAtMobileWidth() {
        val model = OpenCodeModel(
            modelID = "fixture", providerID = "opencode", name = "Fixture",
            contextLimit = 4_194_304, outputLimit = 4_194_304,
        )
        // SwipeToDismissBox can fill its host height whether the row has facts or not.
        // Inspect the rendered words and digits, not the outer ComposeView's height.
        for (fontScale in listOf(1f, 2f)) {
            val facts = measure(model, fontScale)
            for (label in listOf("Contexto", "Saída")) {
                val metric = checkNotNull(facts.entries.singleOrNull { label in it.key }) {
                    "Missing $label at font scale $fontScale; rendered " + facts.keys
                }
                val layout = metric.value
                assertEquals(fontScale, layout.layoutInput.density.fontScale, 0.001f)
                assertEquals("4194304", metric.key.filter(Char::isDigit))
                assertTrue("Clipped catalog text: " + metric.key, !layout.hasVisualOverflow)
                assertTrue("Catalog text has no visible size: " + metric.key, layout.size.width > 0 && layout.size.height > 0)
                val lastLine = layout.lineCount - 1
                assertTrue("Catalog text has no lines: " + metric.key, lastLine >= 0)
                assertTrue("Catalog text was ellipsized: " + metric.key, !layout.isLineEllipsized(lastLine))
                assertEquals(metric.key.length, layout.getLineEnd(lastLine))
            }
        }
    }

    private fun measure(model: OpenCodeModel, fontScale: Float): Map<String, TextLayoutResult> {
        val facts = mutableMapOf<String, TextLayoutResult>()
        val row = OnePickerRowItem(
            sectionID = "zen", idPrefix = "test", model = model, shortName = model.name,
            providerTitle = "OpenCode Zen", providerSubtitle = "OpenCode Zen",
            isCurrent = false, isFavorite = false, inFavoritesSection = false,
            isAdjustable = true, shownLevel = null, levelLabel = "Local · Padrão",
            hasParsedSearchLevel = false, rowHeight = 44.0, levelAlpha = 1.0,
            operationalEffort = HarnessEffort.Standard,
        )
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            val density = activity.resources.displayMetrics.density
            val view = ComposeView(activity)
            activity.setContentView(view)
            view.setContent {
                OpenCodeAppTheme {
                    CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                        OnePickerRowCell(row, OnePickerListActions(), onCatalogLayout = {
                            facts[it.layoutInput.text.text] = it
                        })
                    }
                }
            }
            shadowOf(Looper.getMainLooper()).idle()
            view.measure(
                View.MeasureSpec.makeMeasureSpec((280 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((480 * density).toInt(), View.MeasureSpec.AT_MOST),
            )
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            shadowOf(Looper.getMainLooper()).idle()
            return facts.toMap()
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
