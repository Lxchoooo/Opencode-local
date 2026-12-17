package ai.opencode.app

import ai.opencode.core.ui.AppTheme
import ai.opencode.core.ui.AppearanceColorScheme
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.feature.composer.modelpicker.ModelListDetent
import ai.opencode.feature.composer.modelpicker.ModelPickerState
import ai.opencode.feature.composer.modelpicker.OnePickerController
import ai.opencode.feature.composer.modelpicker.OnePickerSurface
import ai.opencode.server.model.HarnessEffort
import ai.opencode.server.model.OpenCodeModel
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect

/** Fixed, local model catalog for the profileable benchmark build only. */
class PickerBenchmarkActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val trial = intent.getStringExtra("trial")?.takeIf { it.matches(Regex("[a-f0-9]{32}")) }
        enableEdgeToEdge()
        setContent {
            OpenCodeTheme(theme = AppTheme.OpenCode, appearance = AppearanceColorScheme.Dark) {
                val controller = remember { OnePickerController() }
                val catalog = remember {
                    listOf("opencode", "openrouter", "anthropic", "openai").flatMapIndexed { group, provider ->
                        (1..80).map { number ->
                            OpenCodeModel(
                                modelID = "fixture-$number",
                                providerID = provider,
                                name = "Benchmark model ${(80 * group + number).toString().padStart(3, '0')}",
                                contextLimit = 4_194_304,
                                outputLimit = 65_536,
                                inputs = if (number % 2 == 0) setOf("image") else emptySet(),
                                supportsTools = number % 3 != 0,
                                variants = listOf("low", "high"),
                            )
                        }
                    }
                }
                val state = remember(catalog) {
                    ModelPickerState(
                        models = catalog,
                        currentModel = catalog.first().ref,
                        recentModelIDs = catalog.take(6).map { it.id },
                        favoriteModelIDs = catalog.subList(6, 8).map { it.id }.toSet(),
                        showsAllModels = true,
                        harnessEffort = HarnessEffort.Standard,
                    )
                }
                BoxWithConstraints(Modifier.fillMaxSize().background(OpenCodeTheme.colors.canvas)) {
                    val y = maxHeight.value * 0.88f
                    val source = Rect(20f, y - 28f, maxWidth.value - 20f, y + 28f)
                    val close: () -> Unit = { controller.close(source, freezeSections = { emptyList() }) }
                    BackHandler(enabled = controller.isOpen, onBack = close)
                    Button(
                        onClick = {
                            val viewport = controller.latestViewportInSpace
                            if (viewport.width <= 0f || controller.isOpen) return@Button
                            controller.open(
                                sourceRect = source,
                                viewport = viewport,
                                ceiling = 80.0,
                                recentModelIDs = state.recentModelIDs,
                                hadKeyboard = false,
                                initialDetent = ModelListDetent.Large,
                                reduceMotion = false,
                                onLaunch = {},
                                onOpened = { if (trial != null) Log.i(LOG_TAG, "opened:$trial") },
                            )
                        },
                        modifier = Modifier.align(Alignment.Center).offset(y = maxHeight * 0.38f),
                    ) { Text("Open sample catalog") }

                    OnePickerSurface(
                        state = state,
                        controller = controller,
                        ceiling = 80.0,
                        liveComposer = source,
                        onEvent = {},
                        onHideKeyboard = {},
                        onDismiss = close,
                        onPickModelAndClose = { _, _ -> },
                    )
                }
            }
        }
    }

    private companion object {
        const val LOG_TAG = "OpenCodePickerBench"
    }
}
