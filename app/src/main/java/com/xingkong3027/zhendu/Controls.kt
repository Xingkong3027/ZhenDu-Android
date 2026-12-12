package com.xingkong3027.zhendu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

enum class Glyph { Settings, Play, Pause, Fullscreen, ExitFullscreen }

@Composable
fun GlyphButton(glyph: Glyph, label: String, ink: Color = LocalContentColor.current, action: () -> Unit) {
    IconButton(action, Modifier.semantics { contentDescription = label }) {
        Canvas(Modifier.size(24.dp)) {
            val u = size.width / 24f
            fun line(x: Float, y: Float, a: Float, b: Float) =
                drawLine(ink, Offset(x * u, y * u), Offset(a * u, b * u), 2 * u)
            when (glyph) {
                Glyph.Play -> drawPath(Path().apply {
                    moveTo(8 * u, 4 * u); lineTo(21 * u, 12 * u); lineTo(8 * u, 20 * u); close()
                }, ink)
                Glyph.Pause -> for (x in listOf(8f, 16f)) {
                    drawLine(ink, Offset(x * u, 5 * u), Offset(x * u, 19 * u), 4 * u)
                }
                Glyph.Fullscreen, Glyph.ExitFullscreen -> {
                    val exit = glyph == Glyph.ExitFullscreen
                    for (x in listOf(1f, -1f)) for (y in listOf(1f, -1f)) {
                        val cornerX = 12 + x * if (exit) 3 else 8
                        val cornerY = 12 + y * if (exit) 3 else 8
                        val sign = if (exit) 1 else -1
                        line(cornerX, cornerY, cornerX + sign * x * 5, cornerY)
                        line(cornerX, cornerY, cornerX, cornerY + sign * y * 5)
                    }
                }
                Glyph.Settings -> {
                    drawCircle(ink, 7 * u, style = Stroke(2 * u))
                    drawCircle(ink, 2.6f * u, style = Stroke(1.6f * u))
                    repeat(8) {
                        val a = it * kotlin.math.PI / 4
                        val x = cos(a).toFloat()
                        val y = sin(a).toFloat()
                        line(12 + x * 7, 12 + y * 7, 12 + x * 10, 12 + y * 10)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoundSlider(value: Float, change: (Float) -> Unit, range: ClosedFloatingPointRange<Float>,
                enabled: Boolean, steps: Int = 0) {
    Slider(value = value, onValueChange = change, valueRange = range, steps = steps, enabled = enabled,
        interactionSource = remember { MutableInteractionSource() }, thumb = { RoundThumb(enabled) })
}

@Composable
fun RoundThumb(enabled: Boolean) {
    val color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
    Box(Modifier.size(23.dp).background(color, CircleShape))
}
