package io.github.mcmahobt.golfswing.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mcmahobt.golfswing.swing.Finding
import io.github.mcmahobt.golfswing.swing.FindingStatus
import io.github.mcmahobt.golfswing.swing.MeasureMarks
import io.github.mcmahobt.golfswing.swing.P2
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Colour of a finding: amber to work on, green matches, grey no range or low confidence. */
internal fun findingColor(f: Finding): Color = when (f.status) {
    FindingStatus.WORK_ON -> Pal.amber
    FindingStatus.MATCHES -> Pal.green
    else -> Color(0xFF9AA5A0)
}

/**
 * Draws one finding on the film where it was measured (same rectangle as [VideoOverlay]): tempo
 * moments on the clubhead, the clubhead against the plane line, hips against address, the spine
 * and shaft angles. [view] is the part of the picture on screen (when zoomed), so labels stay visible.
 */
@Composable
internal fun FindingOverlay(d: ReviewData, f: Finding, marks: MeasureMarks?, view: Rect?, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun at(p: P2) = Offset(p.x * w, p.y * h)
        val vis = view ?: Rect(0f, 0f, w, h)
        val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))

        fun chip(text: String, x: Float, y: Float, col: Color, align: Int = 0) {
            val paint = android.graphics.Paint().apply {
                textSize = 11.5.sp.toPx(); isAntiAlias = true; isFakeBoldText = true; color = android.graphics.Color.WHITE
            }
            val tw = paint.measureText(text)
            val padX = 8.dp.toPx(); val hh = paint.textSize + 10.dp.toPx()
            val cw = tw + 2 * padX
            var left = when (align) { 1 -> x - cw; 2 -> x - cw / 2; else -> x }
            val inset = 4.dp.toPx()
            left = left.coerceIn(vis.left + inset, (vis.right - cw - inset).coerceAtLeast(vis.left + inset))
            val top = (y - hh / 2).coerceIn(vis.top + inset, (vis.bottom - hh - inset).coerceAtLeast(vis.top + inset))
            val r = androidx.compose.ui.geometry.CornerRadius(hh / 2)
            drawRoundRect(Color(0xBC060908), Offset(left, top), Size(cw, hh), r)
            drawRoundRect(col, Offset(left, top), Size(cw, hh), r, style = Stroke(1.2.dp.toPx()))
            drawContext.canvas.nativeCanvas.drawText(text, left + padX, top + hh / 2 + paint.textSize * 0.36f, paint)
        }
        fun dot(p: Offset, col: Color, r: Float = 6f, hollow: Boolean = false, dashed: Boolean = false) {
            if (hollow || dashed) {
                drawCircle(Color.Black.copy(alpha = 0.4f), r.dp.toPx() + 1.5f, p, style = Stroke(4.dp.toPx()))
                drawCircle(col, r.dp.toPx(), p, style = Stroke(2.4.dp.toPx(), pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null))
            } else {
                drawCircle(Color.Black.copy(alpha = 0.5f), r.dp.toPx() + 1.5.dp.toPx(), p)
                drawCircle(col, r.dp.toPx(), p)
            }
        }
        fun line(a: Offset, b: Offset, col: Color, wDp: Float = 2.4f, dashed: Boolean = false, alpha: Float = 1f) =
            drawLine(col.copy(alpha = alpha), a, b, wDp.dp.toPx(), cap = StrokeCap.Round, pathEffect = if (dashed) dash else null)
        // Arc at [c] from direction [a0] to [a1] (radians, picture y down), radius [r] px.
        fun arc(c: Offset, a0: Double, a1: Double, r: Float, col: Color) {
            var sweep = Math.toDegrees(a1 - a0)
            while (sweep > 180) sweep -= 360
            while (sweep < -180) sweep += 360
            drawArc(col, Math.toDegrees(a0).toFloat(), sweep.toFloat(), false, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r), style = Stroke(2.dp.toPx()))
        }
        // Plane line at address, from the ball through the hands and on past them.
        fun planeLine(): Pair<Offset, Offset>? {
            val b = marks?.ball ?: return null
            val hd = marks.handsAddress ?: return null
            val pb = at(b); val ph = at(hd)
            val end = Offset(pb.x + (ph.x - pb.x) * 2.3f, pb.y + (ph.y - pb.y) * 2.3f)
            line(pb, end, Pal.plane, 2.2f, dashed = true, alpha = 0.95f)
            return pb to end
        }

        when (f.key) {
            "tempoRatio" -> {
                val s = d.track[d.iStart]; val t = d.track[d.iTop]; val i = d.track[d.iImpact]
                val back = d.secs(d.iStart, d.iTop); val down = d.secs(d.iTop, d.iImpact)
                // The trace from the start to impact, so the three moments sit on it.
                var prev: Offset? = null
                for (k in d.iStart..d.iImpact) {
                    val c = d.line[k] ?: continue
                    val o = Offset(c.x * w, c.y * h)
                    prev?.let { line(it, o, d.phaseColor(k), 3f, dashed = d.slow, alpha = 0.9f) }
                    prev = o
                }
                s?.let { val o = Offset(it.x * w, it.y * h); dot(o, Pal.green); chip("Start", o.x - 14.dp.toPx(), o.y - 22.dp.toPx(), Pal.green, 1) }
                t?.let { val o = Offset(it.x * w, it.y * h); dot(o, Pal.orange, 7f); chip(String.format(Locale.US, "Top · %.2f s back", back), o.x + 14.dp.toPx(), o.y, Pal.orange) }
                i?.let { val o = Offset(it.x * w, it.y * h); dot(o, Color.White); chip(String.format(Locale.US, "Impact · %.2f s down", down), o.x - 12.dp.toPx(), o.y - 30.dp.toPx(), Color.White, 1) }
            }
            "clubPlaneBack", "clubPlaneDown" -> {
                val pl = planeLine()
                val b = marks?.ball; val hd = marks?.handsAddress
                fun foot(p: Offset): Offset? {
                    if (b == null || hd == null) return null
                    val pb = at(b); val ph = at(hd)
                    val ux = ph.x - pb.x; val uy = ph.y - pb.y; val len = hypot(ux, uy)
                    if (len < 1f) return null
                    val s = ((p.x - pb.x) * ux + (p.y - pb.y) * uy) / (len * len)
                    return Offset(pb.x + ux * s, pb.y + uy * s)
                }
                val label = "${f.short} · ${f.value} ${f.detail.substringBefore(' ')}"
                if (f.key == "clubPlaneBack") {
                    marks?.clubUp?.let { p -> val o = at(p); foot(o)?.let { line(o, it, Pal.green, 2f, dashed = true) }; dot(o, Pal.green, 7f, hollow = true, dashed = marks.clubUpFilled)
                        chip(label, o.x - 16.dp.toPx(), o.y + 26.dp.toPx(), Pal.green, 1) }
                } else {
                    marks?.clubDn?.let { p -> val o = at(p); foot(o)?.let { line(o, it, Pal.red, 2f, dashed = true) }
                        if (marks.clubDnFilled) dot(o, Pal.red, 7f, dashed = true) else dot(o, Pal.red, 7f)
                        chip(label, o.x - 16.dp.toPx(), o.y - 22.dp.toPx(), Pal.red, 1) }
                }
                pl?.let { (_, end) -> chip("Plane line at address", end.x + 10.dp.toPx(), end.y + 16.dp.toPx(), Pal.plane) }
            }
            "earlyExtension" -> {
                val m = marks ?: return@Canvas
                val a = at(m.hipAddress); val i = at(m.hipImpact)
                val span = 0.075f * h
                line(Offset(a.x, a.y - span), Offset(a.x, a.y + span * 1.1f), Color.White, 1.8f, dashed = true, alpha = 0.85f)
                dot(a, Color.White, 6f, hollow = true)
                dot(i, Pal.amber)
                chip("Hips at address", a.x - 14.dp.toPx(), a.y - span, Color.White, 1)
                val v = f.m.value
                chip(String.format(Locale.US, "Impact · %.1f %s", abs(v), if (v > 0) "toward" else "away"), i.x + 16.dp.toPx(), i.y + 2.dp.toPx(), Pal.amber)
                val y = a.y + span * 1.3f; val x0 = a.x + m.toward * 0.03f * w; val x1 = x0 + m.toward * 0.11f * w
                line(Offset(x0, y), Offset(x1, y), Pal.amber, 2.2f)
                val head = Path().apply {
                    moveTo(x1 + m.toward * 9.dp.toPx(), y); lineTo(x1, y - 6.dp.toPx()); lineTo(x1, y + 6.dp.toPx()); close()
                }
                drawPath(head, Pal.amber)
                chip("toward the ball", if (m.toward > 0) x1 + 14.dp.toPx() else x1 - 14.dp.toPx(), y, Pal.amber, if (m.toward > 0) 0 else 1)
            }
            "spineTiltAddress" -> {
                val m = marks ?: return@Canvas
                val hp = at(m.hipAddress); val sh = at(m.shoulderAddress)
                val len = hypot(sh.x - hp.x, sh.y - hp.y)
                line(hp, Offset(hp.x, hp.y - len * 1.15f), Color.White, 1.6f, dashed = true, alpha = 0.8f)
                line(hp, sh, Pal.orange, 3f)
                dot(hp, Pal.orange, 5f); dot(sh, Pal.orange, 5f)
                arc(hp, -Math.PI / 2, atan2((sh.y - hp.y).toDouble(), (sh.x - hp.x).toDouble()), len * 0.45f, Pal.orange)
                chip("Spine tilt ${f.value}", hp.x + m.toward * 18.dp.toPx(), hp.y - len * 0.75f, Pal.orange, if (m.toward > 0) 0 else 1)
            }
            "clubPlaneAngle" -> {
                val m = marks ?: return@Canvas
                planeLine() ?: return@Canvas
                val b = at(m.ball!!); val hd = at(m.handsAddress!!)
                val gx = if (hd.x < b.x) -1f else 1f
                line(b, Offset(b.x + gx * 0.28f * w, b.y), Color.White, 1.6f, dashed = true, alpha = 0.8f)
                dot(b, Color.White, 5f); dot(hd, Pal.plane, 5f)
                val r = 0.11f * w
                arc(b, if (gx < 0) Math.PI else 0.0, atan2((hd.y - b.y).toDouble(), (hd.x - b.x).toDouble()), r, Pal.plane)
                chip("Shaft angle ${f.value}", b.x + gx * (r + 18.dp.toPx()), b.y - r * 0.8f, Pal.plane, if (gx < 0) 1 else 0)
            }
        }
    }
}

/** The part of the picture the swing uses (clubhead path and body), 0..1, with a margin. */
internal fun ReviewData.swingBox(): Rect {
    var x0 = 1f; var y0 = 1f; var x1 = 0f; var y1 = 0f
    fun add(x: Float, y: Float) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
    for (k in iStart..iEnd.coerceAtMost(n - 1)) line[k]?.let { add(it.x, it.y) }
    for (k in listOf(iStart, iTop, iImpact, iFinish)) poses.getOrNull(k)?.let { p -> intArrayOf(0, 15, 16, 27, 28, 29, 30, 31, 32).forEach { add(p.x[it], p.y[it]) } }
    if (x1 <= x0 || y1 <= y0) return Rect(0f, 0f, 1f, 1f)
    val m = 0.06f * maxOf(x1 - x0, (y1 - y0) / aspect)
    return Rect((x0 - m).coerceAtLeast(0f), (y0 - m * aspect).coerceAtLeast(0f), (x1 + m).coerceAtMost(1f), (y1 + m * aspect).coerceAtMost(1f))
}
