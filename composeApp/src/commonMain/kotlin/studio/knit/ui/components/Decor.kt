package studio.knit.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import studio.knit.ui.theme.Knit

/**
 * Rows of knit stitches ("V"s), the way stockinette looks, as a soft background texture. The
 * stitches fade out towards [fadeTo] so text on top stays readable.
 */
@Composable
fun KnitTexture(modifier: Modifier = Modifier, color: Color = Knit.colors.accent, stitch: Dp = 22.dp, fadeFrom: Float = 0.35f) {
    Canvas(modifier) {
        val w = stitch.toPx()
        val h = w * 0.9f
        val stroke = Stroke(width = w * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        var y = -h * 0.3f
        var row = 0
        while (y < size.height + h) {
            var x = -w / 2f + (if (row % 2 == 0) 0f else 0f)
            while (x < size.width + w) {
                // Stitches fade in from the left so the greeting has a calm background.
                val t = ((x / size.width) - fadeFrom).coerceIn(0f, 1f) / (1f - fadeFrom)
                if (t > 0f) {
                    val c = color.copy(alpha = 0.22f * t)
                    val path = Path().apply {
                        moveTo(x + w * 0.12f, y)
                        lineTo(x + w * 0.5f, y + h * 0.78f)
                        lineTo(x + w * 0.88f, y)
                    }
                    drawPath(path, c, style = stroke)
                }
                x += w
            }
            y += h * 0.62f
            row++
        }
    }
}

