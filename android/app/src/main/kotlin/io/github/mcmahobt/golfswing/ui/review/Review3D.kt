package io.github.mcmahobt.golfswing.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mcmahobt.golfswing.pose.BodyProfile
import io.github.mcmahobt.golfswing.pose.PoseFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The 3D camera: turn around the golfer (no overhead tilt, as asked) and zoom. */
internal class View3D(yaw: Float) {
    var yaw by mutableFloatStateOf(yaw)
    var zoom by mutableFloatStateOf(1f)
}

private val SHIRT = Color(0xFFE3EAEE)
private val SKIN = Color(0xFFC8D2D8)
private val PANTS = Color(0xFF7C909E)
private val SHOE = Color(0xFF2A3237)
private val SHAFT = Color(0xFFD5DBE0)
private val FAR = Color(0xFF0E1316)

/**
 * 3D view of the cleaned swing: floor, target line, ball, swing plane, clubhead trace and a
 * shaded body. Drag sideways turns, pinch zooms, double-tap goes back to [onReset]'s view.
 */
@Composable
internal fun Review3D(
    d: ReviewData,
    idx: Int,
    cam: View3D,
    showTrace: Boolean,
    live: Boolean,
    showPlane: Boolean,
    onTurn: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, z, _ ->
                    cam.yaw += pan.x / size.width * PI.toFloat()
                    cam.zoom = (cam.zoom * z).coerceIn(0.5f, 3f)
                    onTurn()
                }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onReset() }) },
    ) {
        val w = size.width
        val h = size.height
        val cy = cos(cam.yaw); val sy = sin(cam.yaw)
        val pitch = 0.17f
        val cp = cos(pitch); val sp = sin(pitch)
        val camD = 4.2f
        val sc = min(w / 2f, h / 2.75f) * cam.zoom
        val feetY = h * 0.84f
        val ox = w / 2f
        // Screen x, y, depth (+ = away), perspective factor.
        fun pr(x: Float, y: Float, z: Float): FloatArray {
            val xx = x - d.centerX; val yy = y - d.floorY; val zz = z - d.centerZ
            val x1 = xx * cy + zz * sy
            val z1 = -xx * sy + zz * cy
            val y2 = yy * cp - z1 * sp
            val z2 = yy * sp + z1 * cp
            val f = camD / (camD + z2)
            return floatArrayOf(ox + x1 * sc * f, feetY + y2 * sc * f, z2, f)
        }
        fun at(p: FloatArray) = Offset(p[0], p[1])
        val fy = d.floorY

        // Floor grid and a soft shadow under the feet.
        val grid = Color(0x17FFFFFF)
        for (k in -4..4) {
            val a = k * 0.3f
            drawLine(grid, at(pr(d.centerX + a, fy, d.centerZ - 1.2f)), at(pr(d.centerX + a, fy, d.centerZ + 1.2f)), 1.dp.toPx())
            drawLine(grid, at(pr(d.centerX - 1.2f, fy, d.centerZ + a)), at(pr(d.centerX + 1.2f, fy, d.centerZ + a)), 1.dp.toPx())
        }
        val pose = d.body?.let { b -> b.getOrNull(idx) ?: (0 until b.size).sortedBy { abs(it - idx) }.firstNotNullOfOrNull { b[it] } }
        if (pose != null) {
            val mx = (pose.worldX[27] + pose.worldX[28]) / 2; val mz = (pose.worldZ[27] + pose.worldZ[28]) / 2
            val ring = Path()
            for (k in 0..24) {
                val t = k / 24f * 2 * PI.toFloat()
                val q = pr(mx + 0.55f * cos(t), fy, mz + 0.4f * sin(t))
                if (k == 0) ring.moveTo(q[0], q[1]) else ring.lineTo(q[0], q[1])
            }
            ring.close()
            val c = pr(mx, fy, mz)
            val rr = (pr(mx + 0.55f, fy, mz)[0] - c[0]).let { abs(it) }.coerceAtLeast(abs(pr(mx, fy, mz + 0.4f)[0] - c[0])).coerceAtLeast(8f)
            drawPath(ring, Brush.radialGradient(listOf(Color(0x8C000000), Color.Transparent), at(c), rr))
        }

        // Target line through the ball, with which end is which.
        val ball = d.ball
        val bx = ball?.get(0) ?: d.centerX
        val bz = ball?.get(2) ?: d.centerZ
        val lineCol = Color(0x8CFFFFFF)
        drawLine(lineCol, at(pr(bx, fy, bz - 1.3f)), at(pr(bx, fy, bz + 1.6f)), 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
        val tip = at(pr(bx, fy, bz + 1.6f))
        drawLine(lineCol, tip, at(pr(bx - 0.08f, fy, bz + 1.45f)), 1.5.dp.toPx(), cap = StrokeCap.Round)
        drawLine(lineCol, tip, at(pr(bx + 0.08f, fy, bz + 1.45f)), 1.5.dp.toPx(), cap = StrokeCap.Round)
        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.argb(170, 255, 255, 255); textSize = 10.sp.toPx(); isAntiAlias = true
            textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true; letterSpacing = 0.12f
        }
        fun label(text: String, z: Float) {
            val o = pr(bx, fy, z)
            val x = o[0].coerceIn(28.dp.toPx(), w - 28.dp.toPx())
            val y = (o[1] - 6.dp.toPx()).coerceIn(14.dp.toPx(), h - 6.dp.toPx())
            drawContext.canvas.nativeCanvas.drawText(text, x, y, paint)
        }
        label("TARGET", bz + 1.78f)
        label("CAMERA", bz - 1.45f)

        // Swing plane at address: through the target line and along the shaft.
        val dir = d.planeDir
        if (showPlane && dir != null && ball != null) {
            val l = hypot(dir[0], dir[1]).coerceAtLeast(1e-4f)
            val ux = dir[0] / l; val uy = dir[1] / l
            val len = 2.1f
            val c1 = pr(bx, ball[1], bz - 1.0f); val c2 = pr(bx, ball[1], bz + 1.3f)
            val c3 = pr(bx + ux * len, ball[1] + uy * len, bz + 1.3f); val c4 = pr(bx + ux * len, ball[1] + uy * len, bz - 1.0f)
            val quad = Path().apply { moveTo(c1[0], c1[1]); lineTo(c2[0], c2[1]); lineTo(c3[0], c3[1]); lineTo(c4[0], c4[1]); close() }
            drawPath(quad, Pal.plane.copy(alpha = 0.11f))
            drawLine(Pal.plane.copy(alpha = 0.55f), at(c3), at(c4), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
            drawLine(Pal.plane.copy(alpha = 0.35f), at(c1), at(c4), 1.dp.toPx())
            drawLine(Pal.plane.copy(alpha = 0.35f), at(c2), at(c3), 1.dp.toPx())
        }
        if (ball != null) {
            val b = pr(ball[0], fy, ball[2])
            drawCircle(Color.White, 0.022f * sc * b[3], at(b))
        }

        // Clubhead trace: green back, orange at the top, red through. Faint where depth is weakest.
        val off = d.clubOff
        val body = d.body
        fun hands(p: PoseFrame) = floatArrayOf(
            (p.worldX[15] + p.worldX[16] + p.worldX[19] + p.worldX[20]) / 4,
            (p.worldY[15] + p.worldY[16] + p.worldY[19] + p.worldY[20]) / 4,
            (p.worldZ[15] + p.worldZ[16] + p.worldZ[19] + p.worldZ[20]) / 4,
        )
        fun head(k: Int): FloatArray? {
            val p = body?.getOrNull(k) ?: return null
            val c = off?.getOrNull(k) ?: return null
            val hd = hands(p)
            return pr(hd[0] + c[0], hd[1] + c[1], hd[2] + c[2])
        }
        if (showTrace && off != null && body != null) {
            val fade = 1f - 0.6f * abs(sin(cam.yaw))
            val last = if (live) min(idx, d.iEnd) else d.iEnd
            var prev: FloatArray? = null
            for (k in d.iStart..last) {
                val q = head(k)
                if (q == null) { prev = null; continue }
                val pv = prev
                if (pv != null) {
                    val est = (off[k]?.get(3) ?: 0f) > 0f
                    val col = d.phaseColor(k)
                    drawLine(col.copy(alpha = 0.16f * fade), at(pv), at(q), 7.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(col.copy(alpha = (if (est) 0.4f else 0.95f) * fade), at(pv), at(q), 2.6.dp.toPx(), cap = StrokeCap.Round)
                }
                prev = q
            }
            for (k in listOf(d.iTop, d.iImpact)) if (k <= last) head(k)?.let { drawCircle(Color.White.copy(alpha = fade), 3.dp.toPx(), at(it)) }
        }

        if (pose != null) drawBody(pose, d.profile, ::pr, sc)

        // Shaft and clubhead on this frame, over the body.
        val now = head(idx)
        val p = body?.getOrNull(idx)
        if (now != null && p != null) {
            val hd = hands(p)
            drawLine(SHAFT, at(pr(hd[0], hd[1], hd[2])), at(now), 2.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(d.phaseColor(idx), 4.5.dp.toPx(), at(now))
            drawCircle(Color.Black.copy(alpha = 0.5f), 4.5.dp.toPx(), at(now), style = Stroke(1.dp.toPx()))
        }
    }
}

/** Body drawn as shaded rounded limbs, far parts first. Widths in metres are rough guesses. */
private fun DrawScope.drawBody(p: PoseFrame, b: BodyProfile?, pr: (Float, Float, Float) -> FloatArray, sc: Float) {
    val build = if (b == null) 1f else sqrt((b.bmi / 22f).coerceIn(0.7f, 1.8f)) * (b.heightM / 1.75f).coerceIn(0.85f, 1.15f)
    val hip = if (b?.female == true) 1.08f else 1f
    fun j(i: Int) = floatArrayOf(p.worldX[i], p.worldY[i], p.worldZ[i])
    fun mix(a: FloatArray, c: FloatArray, t: Float) = floatArrayOf(a[0] + (c[0] - a[0]) * t, a[1] + (c[1] - a[1]) * t, a[2] + (c[2] - a[2]) * t)
    val pts = Array(p.worldX.size) { pr(p.worldX[it], p.worldY[it], p.worldZ[it]) }
    fun alpha(vararg i: Int) = (i.minOf { p.visibility[it] } * 0.75f + 0.25f).coerceIn(0.3f, 1f)
    fun tint(c: Color, depth: Float) = lerp(c, FAR, ((depth.coerceIn(-0.6f, 0.6f) + 0.6f) / 1.2f) * 0.45f)
    class Piece(val depth: Float, val draw: () -> Unit)
    val pieces = ArrayList<Piece>()

    fun capsule(a: FloatArray, c: FloatArray, r1m: Float, r2m: Float, base: Color, al: Float) {
        val r1 = r1m * build * sc * a[3]
        val r2 = r2m * build * sc * c[3]
        val depth = (a[2] + c[2]) / 2
        pieces += Piece(depth) {
            val col = tint(base, depth)
            val lit = lerp(col, Color.White, 0.2f)
            val dark = lerp(col, Color.Black, 0.4f)
            val dx = c[0] - a[0]; val dy = c[1] - a[1]
            val len = hypot(dx, dy)
            val rm = max(r1, r2)
            if (len < 0.5f) {
                drawCircle(Brush.radialGradient(listOf(lit, dark), Offset(a[0] - rm * 0.4f, a[1] - rm * 0.4f), rm * 1.6f), rm, Offset(a[0], a[1]), alpha = al)
                return@Piece
            }
            val nx = -dy / len; val ny = dx / len
            val s = if (nx + ny < 0) 1f else -1f // light from the upper left
            val mx = (a[0] + c[0]) / 2; val my = (a[1] + c[1]) / 2
            val brush = Brush.linearGradient(
                listOf(lit, col, dark),
                start = Offset(mx + nx * s * rm, my + ny * s * rm), end = Offset(mx - nx * s * rm, my - ny * s * rm),
            )
            val trap = Path().apply {
                moveTo(a[0] + nx * r1, a[1] + ny * r1); lineTo(c[0] + nx * r2, c[1] + ny * r2)
                lineTo(c[0] - nx * r2, c[1] - ny * r2); lineTo(a[0] - nx * r1, a[1] - ny * r1); close()
            }
            val e1 = Path().apply { addOval(Rect(Offset(a[0], a[1]), r1)) }
            val e2 = Path().apply { addOval(Rect(Offset(c[0], c[1]), r2)) }
            val u = Path().apply { op(trap, e1, PathOperation.Union) }
            val all = Path().apply { op(u, e2, PathOperation.Union) }
            drawPath(all, brush, alpha = al)
        }
    }
    fun ball(q: FloatArray, rm: Float, base: Color, al: Float) {
        val r = rm * build * sc * q[3]
        pieces += Piece(q[2]) {
            val col = tint(base, q[2])
            drawCircle(
                Brush.radialGradient(listOf(lerp(col, Color.White, 0.25f), col, lerp(col, Color.Black, 0.45f)), Offset(q[0] - r * 0.35f, q[1] - r * 0.4f), r * 1.5f),
                r, Offset(q[0], q[1]), alpha = al,
            )
        }
    }

    // Legs and feet.
    capsule(pts[23], pts[25], 0.08f * hip, 0.06f, PANTS, alpha(23, 25))
    capsule(pts[24], pts[26], 0.08f * hip, 0.06f, PANTS, alpha(24, 26))
    capsule(pts[25], pts[27], 0.0575f, 0.0425f, PANTS, alpha(25, 27))
    capsule(pts[26], pts[28], 0.0575f, 0.0425f, PANTS, alpha(26, 28))
    capsule(pts[29], pts[31], 0.045f, 0.04f, SHOE, alpha(29, 31))
    capsule(pts[30], pts[32], 0.045f, 0.04f, SHOE, alpha(30, 32))
    capsule(pts[27], pts[29], 0.04f, 0.04f, SHOE, alpha(27, 29))
    capsule(pts[28], pts[30], 0.04f, 0.04f, SHOE, alpha(28, 30))
    // Pelvis and trunk (the trunk capsule gives depth when seen from the side).
    capsule(pts[23], pts[24], 0.08f * hip, 0.08f * hip, PANTS, alpha(23, 24))
    val sMid = mix(j(11), j(12), 0.5f); val hMid = mix(j(23), j(24), 0.5f)
    capsule(pr(sMid[0], sMid[1], sMid[2]), pr(hMid[0], hMid[1], hMid[2]), 0.12f, 0.1f, SHIRT, alpha(11, 12, 23, 24))
    // Chest outline: shoulders padded, waist narrower.
    run {
        fun out(a: FloatArray, c: FloatArray, by: Float) = floatArrayOf(a[0] + (a[0] - c[0]) * by, a[1] + (a[1] - c[1]) * by, a[2] + (a[2] - c[2]) * by)
        val sl = out(j(11), j(12), 0.12f); val sr = out(j(12), j(11), 0.12f)
        val hl = out(j(23), j(24), 0.05f); val hr = out(j(24), j(23), 0.05f)
        val wl = mix(mix(j(11), j(23), 0.62f), mix(sMid, hMid, 0.62f), 0.18f)
        val wr = mix(mix(j(12), j(24), 0.62f), mix(sMid, hMid, 0.62f), 0.18f)
        val q = listOf(sl, sr, wr, hr, hl, wl).map { pr(it[0], it[1], it[2]) }
        val depth = q.map { it[2] }.average().toFloat()
        val al = alpha(11, 12, 23, 24)
        pieces += Piece(depth - 0.01f) {
            val col = tint(SHIRT, depth)
            val path = Path().apply {
                moveTo(q[0][0], q[0][1]); lineTo(q[1][0], q[1][1])
                quadraticTo(q[2][0], q[2][1], q[3][0], q[3][1])
                lineTo(q[4][0], q[4][1])
                quadraticTo(q[5][0], q[5][1], q[0][0], q[0][1]); close()
            }
            val minX = q.minOf { it[0] }; val minY = q.minOf { it[1] }; val maxX = q.maxOf { it[0] }; val maxY = q.maxOf { it[1] }
            drawPath(path, Brush.linearGradient(listOf(lerp(col, Color.White, 0.18f), col, lerp(col, Color.Black, 0.35f)), Offset(minX, minY), Offset(maxX, maxY)), alpha = al)
        }
    }
    // Arms and hands.
    capsule(pts[11], pts[13], 0.05f, 0.0425f, SHIRT, alpha(11, 13))
    capsule(pts[12], pts[14], 0.05f, 0.0425f, SHIRT, alpha(12, 14))
    capsule(pts[13], pts[15], 0.04f, 0.03f, SKIN, alpha(13, 15))
    capsule(pts[14], pts[16], 0.04f, 0.03f, SKIN, alpha(14, 16))
    val handL = mix(j(15), j(19), 0.5f); val handR = mix(j(16), j(20), 0.5f)
    ball(pr(handL[0], handL[1], handL[2]), 0.045f, SKIN, alpha(15))
    ball(pr(handR[0], handR[1], handR[2]), 0.045f, SKIN, alpha(16))
    // Neck and head: head centre between the ears, a little toward the nose.
    val ears = mix(j(7), j(8), 0.5f)
    val hc = mix(ears, j(0), 0.3f)
    val neckTop = mix(sMid, hc, 0.55f)
    capsule(pr(sMid[0], sMid[1] - 0.02f, sMid[2]), pr(neckTop[0], neckTop[1], neckTop[2]), 0.05f, 0.045f, SKIN, alpha(11, 12))
    ball(pr(hc[0], hc[1], hc[2]), 0.1f, SKIN, alpha(0, 7, 8))

    pieces.sortedByDescending { it.depth }.forEach { it.draw() }
}
