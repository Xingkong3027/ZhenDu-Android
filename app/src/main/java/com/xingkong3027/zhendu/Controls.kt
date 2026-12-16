package com.xingkong3027.zhendu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

enum class Glyph { Settings, Play, Pause, Fullscreen, ExitFullscreen, Add, Tasks, Back, Share, Info,
    Reset, Clear, Remove, Captions, CaptionsOff, Next, SelectAll, InvertSelection, StopAll, Help }

@Composable
fun GlyphButton(glyph: Glyph, label: String, ink: Color = LocalContentColor.current,
                enabled: Boolean = true, action: () -> Unit) {
    IconButton(action, Modifier.semantics { contentDescription = label }, enabled = enabled) {
        ControlIcon(glyph, if (enabled) ink else ink.copy(alpha = 0.38f))
    }
}

@Composable
fun ControlIcon(glyph: Glyph, ink: Color = LocalContentColor.current) {
        Canvas(Modifier.size(24.dp)) {
            val u = size.width / 24f
            fun line(x: Float, y: Float, a: Float, b: Float) =
                drawLine(ink, Offset(x * u, y * u), Offset(a * u, b * u), 2 * u)
            fun polyline(vararg points: Pair<Float, Float>) = drawPath(Path().apply {
                moveTo(points.first().first * u, points.first().second * u)
                points.drop(1).forEach { (x, y) -> lineTo(x * u, y * u) }
            }, ink, style = Stroke(width = 2 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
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
                Glyph.Add -> {
                    line(12f, 5f, 12f, 19f)
                    line(5f, 12f, 19f, 12f)
                }
                Glyph.Tasks -> {
                    for (y in listOf(6f, 12f, 18f)) {
                        drawCircle(ink, 1.1f * u, Offset(5 * u, y * u))
                        line(9f, y, 20f, y)
                    }
                }
                Glyph.Back -> drawPath(Path().apply {
                    moveTo(4 * u, 12 * u)
                    lineTo(11.8f * u, 4.2f * u)
                    lineTo(13.25f * u, 5.65f * u)
                    lineTo(7.9f * u, 11 * u)
                    lineTo(20 * u, 11 * u)
                    lineTo(20 * u, 13 * u)
                    lineTo(7.9f * u, 13 * u)
                    lineTo(13.25f * u, 18.35f * u)
                    lineTo(11.8f * u, 19.8f * u)
                    close()
                }, ink)
                Glyph.Share -> {
                    line(7f, 12f, 17f, 6f)
                    line(7f, 12f, 17f, 18f)
                    for ((x, y) in listOf(5f to 12f, 19f to 5f, 19f to 19f)) {
                        drawCircle(ink, 2.5f * u, Offset(x * u, y * u))
                    }
                }
                Glyph.Info -> {
                    drawCircle(ink, 9 * u, Offset(12 * u, 11 * u), style = Stroke(2 * u))
                    drawCircle(ink, 1.25f * u, Offset(12 * u, 7 * u))
                    polyline(12f to 10.5f, 12f to 15.5f)
                }
                Glyph.Help -> {
                    drawCircle(ink, 9 * u, style = Stroke(1.8f * u))
                    drawPath(Path().apply {
                        moveTo(9 * u, 9 * u)
                        cubicTo(9 * u, 5.6f * u, 15 * u, 5.6f * u, 15 * u, 9 * u)
                        cubicTo(15 * u, 11 * u, 12 * u, 11.3f * u, 12 * u, 13.4f * u)
                    }, ink, style = Stroke(1.8f * u, cap = StrokeCap.Round))
                    drawCircle(ink, 1.1f * u, Offset(12 * u, 17 * u))
                }
                Glyph.Reset -> {
                    drawPath(Path().apply {
                        moveTo(17.65f * u, 6.35f * u)
                        cubicTo(16.2f * u, 4.9f * u, 14.2f * u, 4 * u, 12 * u, 4 * u)
                        cubicTo(7.58f * u, 4 * u, 4 * u, 7.58f * u, 4 * u, 12 * u)
                        cubicTo(4 * u, 16.42f * u, 7.58f * u, 20 * u, 12 * u, 20 * u)
                        cubicTo(15.73f * u, 20 * u, 18.87f * u, 17.45f * u, 19.75f * u, 14 * u)
                        lineTo(17.65f * u, 14 * u)
                        cubicTo(16.83f * u, 16.33f * u, 14.61f * u, 18 * u, 12 * u, 18 * u)
                        cubicTo(8.69f * u, 18 * u, 6 * u, 15.31f * u, 6 * u, 12 * u)
                        cubicTo(6 * u, 8.69f * u, 8.69f * u, 6 * u, 12 * u, 6 * u)
                        cubicTo(13.66f * u, 6 * u, 15.15f * u, 6.69f * u, 16.23f * u, 7.77f * u)
                        lineTo(13 * u, 11 * u)
                        lineTo(20 * u, 11 * u)
                        lineTo(20 * u, 4 * u)
                        close()
                    }, ink)
                }
                Glyph.Clear -> {
                    polyline(4f to 6f, 20f to 6f)
                    polyline(9f to 3f, 15f to 3f)
                    polyline(6f to 9f, 7f to 21f, 17f to 21f, 18f to 9f)
                    polyline(10f to 10.5f, 10f to 17.5f)
                    polyline(14f to 10.5f, 14f to 17.5f)
                }
                Glyph.Remove -> {
                    drawCircle(ink, 8 * u, style = Stroke(2 * u))
                    line(8f, 12f, 16f, 12f)
                }
                Glyph.Captions, Glyph.CaptionsOff -> {
                    drawRect(ink, Offset(2 * u, 5 * u), Size(20 * u, 14 * u), style = Stroke(1.7f * u))
                    for (x in listOf(6f, 14f)) {
                        line(x, 10f, x + 4, 10f)
                        line(x, 10f, x, 14f)
                        line(x, 14f, x + 4, 14f)
                    }
                    if (glyph == Glyph.CaptionsOff) line(3f, 3f, 21f, 21f)
                }
                Glyph.Next -> {
                    polyline(13f to 6f, 19f to 12f, 13f to 18f)
                    polyline(5f to 12f, 19f to 12f)
                }
                Glyph.SelectAll -> {
                    drawRoundRect(ink, Offset(3 * u, 3 * u), Size(18 * u, 18 * u),
                        androidx.compose.ui.geometry.CornerRadius(3 * u), style = Stroke(1.8f * u))
                    polyline(7.5f to 12f, 10.5f to 15f, 16.5f to 9f)
                }
                Glyph.InvertSelection -> {
                    drawRoundRect(ink, Offset(3 * u, 4 * u), Size(18 * u, 16 * u),
                        androidx.compose.ui.geometry.CornerRadius(2.5f * u), style = Stroke(1.8f * u))
                    drawRect(ink, Offset(5 * u, 6 * u), Size(7 * u, 12 * u))
                    polyline(12f to 5f, 12f to 19f)
                }
                Glyph.StopAll -> {
                    polyline(9f to 3f, 20f to 3f, 20f to 14f)
                    drawRoundRect(ink, Offset(4 * u, 8 * u), Size(11 * u, 11 * u),
                        androidx.compose.ui.geometry.CornerRadius(2 * u))
                }
            }
        }
}
