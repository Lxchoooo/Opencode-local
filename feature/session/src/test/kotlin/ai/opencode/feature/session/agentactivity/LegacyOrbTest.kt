package ai.opencode.feature.session.agentactivity

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 30, 31, 32], manifest = Config.NONE)
class LegacyOrbTest {
    @Test fun workingIndicatorDrawsWithoutRuntimeShader() {
        val field = GyroField.empty()
        repeat(GyroCell.seven.size) { field.dots.add(GyroField.Dot(1.0, 0.0, 0.0, 1.0)) }
        val canvas = Canvas(ImageBitmap(54, 54))
        CanvasDrawScope().draw(Density(3f), LayoutDirection.Ltr, canvas, Size(54f, 54f)) {
            drawAgentActivityOrb(field, dark = true)
            drawAgentActivityOrb(field, dark = false)
        }
    }
}
