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
    @Test fun largeCatalogLimitsCanGrowTheRowOnANarrowViewport() {
        val base = OpenCodeModel(modelID = "fixture", providerID = "opencode", name = "Fixture")
        val catalog = base.copy(contextLimit = 4_194_304, outputLimit = 4_194_304)
        val without = measure(base, 2f).height
        val with = measure(catalog, 2f).height
        assertTrue("Catalog facts require vertical space at 2×: $with vs $without", with > without + 10f)
        for (fontScale in listOf(1f, 2f)) {
            val facts = measure(catalog, fontScale).facts
            for (label in listOf("Contexto", "Saída")) {
                val metric = checkNotNull(facts.entries.singleOrNull { label in it.key }) {
                    "Missing $label at font scale $fontScale; rendered " + facts.keys
                }
                assertTrue("Clipped catalog text: " + metric.key, !metric.value.hasVisualOverflow)
                assertTrue("Catalog text has no visible width: " + metric.key, metric.value.size.width > 0)
            }
        }
    }

    private data class Measurement(val height: Float, val facts: Map<String, TextLayoutResult>)

    private fun measure(model: OpenCodeModel, fontScale: Float): Measurement {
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
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            shadowOf(Looper.getMainLooper()).idle()
            return Measurement(view.measuredHeight / density, facts.toMap())
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
