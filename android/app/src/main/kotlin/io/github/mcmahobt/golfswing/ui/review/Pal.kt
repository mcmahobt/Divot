package io.github.mcmahobt.golfswing.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Colours of the swing review design (mockup v2). */
internal object Pal {
    val bg = Color(0xFF07090A)
    val panel = Color(0xFF101416)
    val panel2 = Color(0xFF161B1E)
    val line = Color(0x14FFFFFF)
    val text = Color(0xFFEDF2EF)
    val soft = Color(0xFFB6C0BB)
    val muted = Color(0xFF8D9893)
    val accent = Color(0xFFA6E35F)
    val onAccent = Color(0xFF0C1208)
    val green = Color(0xFF35D07F)
    val orange = Color(0xFFFF9F1C)
    val red = Color(0xFFFF4D4D)
    val amber = Color(0xFFF5B942)
    val plane = Color(0xFF5EC8FF)
    val glass = Color(0xA60E1211)
    val rail = Color(0xFF232A2D)
}

internal enum class GlyphKind { BACK, LEFT, RIGHT, PLAY, PAUSE, MORE, TRACE, LIVE, PLANE, BODY }

/** Small line icons drawn on a 24-unit grid (no icon library needed). */
@Composable
internal fun Glyph(kind: GlyphKind, tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            val st = Stroke(width = 2.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(vararg p: Float) = Path().apply { moveTo(p[0], p[1]); var i = 2; while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 } }
            when (kind) {
                GlyphKind.BACK -> drawPath(line(15f, 5f, 8f, 12f, 15f, 19f), tint, style = st)
                GlyphKind.LEFT -> drawPath(line(14f, 6f, 8f, 12f, 14f, 18f), tint, style = st)
                GlyphKind.RIGHT -> drawPath(line(10f, 6f, 16f, 12f, 10f, 18f), tint, style = st)
                GlyphKind.PLAY -> drawPath(Path().apply { moveTo(8f, 5.5f); lineTo(8f, 18.5f); lineTo(19f, 12f); close() }, tint)
                GlyphKind.PAUSE -> {
                    drawRect(tint, Offset(7f, 5.5f), Size(3.6f, 13f))
                    drawRect(tint, Offset(13.4f, 5.5f), Size(3.6f, 13f))
                }
                GlyphKind.MORE -> listOf(5f, 12f, 19f).forEach { drawCircle(tint, 1.9f, Offset(12f, it)) }
                GlyphKind.TRACE -> {
                    drawPath(Path().apply { moveTo(4f, 18f); cubicTo(7f, 9f, 12f, 5f, 20f, 6f) }, tint, style = st)
                    drawCircle(tint, 1.7f, Offset(20f, 6f))
                }
                GlyphKind.LIVE -> {
                    drawPath(Path().apply { moveTo(4f, 18f); cubicTo(6f, 12f, 9f, 9f, 13f, 8f) }, tint, style = st)
                    drawCircle(tint, 2.3f, Offset(13f, 8f))
                }
                GlyphKind.PLANE -> {
                    drawPath(line(6.5f, 17.5f, 20f, 5f), tint, style = Stroke(2.1f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 2.8f))))
                    drawCircle(tint, 2f, Offset(5f, 19f))
                }
                GlyphKind.BODY -> {
                    drawCircle(tint, 2f, Offset(12f, 4.5f), style = st)
                    drawPath(line(12f, 7f, 12f, 14f), tint, style = st)
                    drawPath(line(7f, 10f, 12f, 8f, 17f, 10f), tint, style = st)
                    drawPath(line(9f, 21f, 12f, 14f, 15f, 21f), tint, style = st)
                }
            }
        }
    }
}
