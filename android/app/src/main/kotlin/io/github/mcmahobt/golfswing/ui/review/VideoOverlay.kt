package io.github.mcmahobt.golfswing.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.pose.PoseTracker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Hands on the picture (0..1): both wrists and index knuckles. */
internal fun hands2D(p: PoseFrame) = Offset((p.x[15] + p.x[16] + p.x[19] + p.x[20]) / 4, (p.y[15] + p.y[16] + p.y[19] + p.y[20]) / 4)

/**
 * Drawn over the video, in the video's own rectangle: clubhead trace coloured by phase, the
 * plane line at address, the skeleton, and the shaft on this frame.
 */
@Composable
internal fun VideoOverlay(
    d: ReviewData,
    idx: Int,
    showTrace: Boolean,
    live: Boolean,
    showPlane: Boolean,
    showBody: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun at(x: Float, y: Float) = Offset(x * w, y * h)
        val track = d.track

        // Plane line: through the ball and the hands at address, clipped to the picture.
        val ball = (d.iStart downTo 0).firstNotNullOfOrNull { track[it] } ?: track.firstOrNull { it != null }
        val p0 = (d.iStart downTo 0).firstNotNullOfOrNull { d.poses[it] }
        if (showPlane && ball != null && p0 != null) {
            val b = at(ball.x, ball.y)
            val hd = hands2D(p0).let { at(it.x, it.y) }
            val dx = hd.x - b.x; val dy = hd.y - b.y
            val len = hypot(dx, dy)
            if (len > 4f) {
                val ux = dx / len; val uy = dy / len
                // Where the line meets the picture's edges (both ways).
                var tMin = -1e6f; var tMax = 1e6f
                fun clip(p: Float, u: Float, lo: Float, hi: Float) {
                    if (abs(u) < 1e-6f) return
                    val t1 = (lo - p) / u; val t2 = (hi - p) / u
                    tMin = max(tMin, min(t1, t2)); tMax = min(tMax, max(t1, t2))
                }
                clip(b.x, ux, 0f, w); clip(b.y, uy, 0f, h)
                if (tMax > tMin) {
                    drawLine(
                        Pal.plane.copy(alpha = 0.85f), Offset(b.x + ux * tMin, b.y + uy * tMin), Offset(b.x + ux * tMax, b.y + uy * tMax),
                        2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())),
                    )
                }
                d.planeDeg?.let { deg ->
                    val text = String.format(Locale.US, "Plane %.0f°", deg)
                    val paint = android.graphics.Paint().apply {
                        color = Pal.plane.toArgb(); textSize = 11.sp.toPx(); isAntiAlias = true; isFakeBoldText = true
                    }
                    val tw = paint.measureText(text)
                    val ph = 20.dp.toPx(); val pw = tw + 16.dp.toPx()
                    val cx = (b.x - ux * 30.dp.toPx()).coerceIn(pw / 2 + 4f, w - pw / 2 - 4f)
                    val cy = (b.y - uy * 30.dp.toPx() + 10.dp.toPx()).coerceIn(ph / 2 + 4f, h - ph / 2 - 4f)
                    drawRoundRect(Color(0xCC07131A), Offset(cx - pw / 2, cy - ph / 2), Size(pw, ph), CornerRadius(ph / 2))
                    drawRoundRect(Pal.plane.copy(alpha = 0.6f), Offset(cx - pw / 2, cy - ph / 2), Size(pw, ph), CornerRadius(ph / 2), style = Stroke(1.dp.toPx()))
                    drawContext.canvas.nativeCanvas.drawText(text, cx - tw / 2, cy + paint.textSize * 0.36f, paint)
                }
            }
        }

        // Skeleton.
        val pose = d.poses.getOrNull(idx)
        if (showBody && pose != null) {
            PoseTracker.BONES.forEach { (a, c) ->
                if (a < 11 || c < 11) return@forEach
                val v = min(pose.visibility[a], pose.visibility[c]).coerceIn(0f, 1f)
                drawLine(Color.White.copy(alpha = 0.2f + 0.55f * v), at(pose.x[a], pose.y[a]), at(pose.x[c], pose.y[c]), 2.dp.toPx(), cap = StrokeCap.Round)
            }
            for (j in 11 until pose.x.size) {
                drawCircle(Color.White.copy(alpha = 0.25f + 0.6f * pose.visibility[j].coerceIn(0f, 1f)), 2.5.dp.toPx(), at(pose.x[j], pose.y[j]))
            }
            // Head: a ring through the ears.
            val hc = at((pose.x[7] + pose.x[8]) / 2, (pose.y[7] + pose.y[8]) / 2)
            val r = hypot((pose.x[7] - pose.x[8]) * w, (pose.y[7] - pose.y[8]) * h).coerceAtLeast(6.dp.toPx()) * 0.75f
            drawCircle(Color.White.copy(alpha = 0.6f), r, hc, style = Stroke(2.dp.toPx()))
        }

        // Clubhead trace: green back, orange at the top, red through. One unbroken line:
        // where the club was hidden the gap is bridged by a smooth curve, drawn the same.
        // Only a low frame rate clip is drawn dashed and faint (the whole path is an estimate).
        if (showTrace) {
            val last = if (live) min(idx, d.iEnd) else d.iEnd
            val line = d.line
            for (k in (d.iStart + 1)..last) {
                val a = line[k - 1] ?: continue
                val c = line[k] ?: continue
                if (d.slow && (k / 2) % 2 == 1) continue
                val col = d.phaseColor(k)
                val pa = at(a.x, a.y); val pc = at(c.x, c.y)
                if (!d.slow) drawLine(col.copy(alpha = 0.18f), pa, pc, 8.dp.toPx(), cap = StrokeCap.Round)
                drawLine(col.copy(alpha = if (d.slow) 0.5f else 0.95f), pa, pc, (if (d.slow) 2f else 3f).dp.toPx(), cap = StrokeCap.Round)
            }
            val paint = android.graphics.Paint().apply {
                color = android.graphics.Color.WHITE; textSize = 10.sp.toPx(); isAntiAlias = true; isFakeBoldText = true
                setShadowLayer(4f, 0f, 1f, android.graphics.Color.BLACK)
            }
            for ((k, name) in listOf(d.iTop to "Top", d.iImpact to "Impact")) {
                if (k > last) continue
                val c = track[k] ?: continue
                val o = at(c.x, c.y)
                drawCircle(Color.White, 4.dp.toPx(), o)
                drawCircle(Color.Black.copy(alpha = 0.5f), 4.dp.toPx(), o, style = Stroke(1.dp.toPx()))
                drawContext.canvas.nativeCanvas.drawText(name, o.x + 7.dp.toPx(), o.y - 6.dp.toPx(), paint)
            }
        }

        // Shaft on this frame: hands to clubhead.
        val c = track.getOrNull(idx)
        if (pose != null && c != null) {
            val hd = hands2D(pose).let { at(it.x, it.y) }
            val o = at(c.x, c.y)
            val col = d.phaseColor(idx)
            drawLine(col.copy(alpha = 0.85f), hd, o, 2.5.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(col.copy(alpha = if (c.estimated) 0.6f else 1f), 5.dp.toPx(), o)
            drawCircle(Color.White, 5.dp.toPx(), o, style = Stroke(1.5.dp.toPx()))
        }
    }
}
