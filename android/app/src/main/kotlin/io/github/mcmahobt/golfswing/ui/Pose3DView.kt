package io.github.mcmahobt.golfswing.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mcmahobt.golfswing.pose.BodyProfile
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.pose.PoseTracker
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Rough 3D view of MediaPipe's world landmarks (metres, centred on the hips,
 * y down). Raw model output, no cleanup yet (that is step 3). Drag to rotate,
 * pinch to zoom, double-tap to return to the camera's view.
 * [trail] is the poses through the selected swing. [clubTrail] (same frames)
 * and [clubNow] are clubhead offsets from the hands (x, y, z, estimated) in
 * the pose's world units before [clubScale]; see ClubDepth. With them the
 * orange path is the clubhead and the hands path is faint white.
 */
@Composable
fun Pose3DView(
    pose: PoseFrame?,
    trail: List<PoseFrame?>,
    modifier: Modifier = Modifier,
    body: BodyProfile? = null,
    label: String = "Rough 3D",
    clubTrail: List<FloatArray?> = emptyList(),
    clubNow: FloatArray? = null,
    clubScale: Float = 1f,
    /** Colour per trail frame (green back, orange at the top, red through); null = plain orange. */
    trailColors: List<Color>? = null,
    /** Draw the trails only up to this trail index (trace as the swing plays); null = whole swing. */
    traceTo: Int? = null,
    /** Ball on the floor (x, z), from the clubhead at address; null if unknown. */
    ball: FloatArray? = null,
) {
    var yaw by remember { mutableFloatStateOf(0.6f) }
    // Fixed viewing height, slightly above eye level. Only turning around the golfer is allowed.
    val pitch = 0.15f
    var zoom by remember { mutableFloatStateOf(1f) }
    // Written while drawing, read only by DrawTime, so drawing does not trigger a redraw loop.
    val drawUs = remember { mutableLongStateOf(0L) }

    Box(modifier.clipToBounds().background(Color(0xFF14161C))) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, z, _ ->
                        yaw += pan.x * 0.005f
                        zoom = (zoom * z).coerceIn(0.4f, 4f)
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { yaw = 0f; zoom = 1f })
                },
        ) {
            val t0 = System.nanoTime()
            val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
            // Fit the club at the top (about 2.4 m above the floor) below the buttons in the top
            // corner, and leave room under the feet for the ball, which is nearer when seen face-on.
            val floorY = pose?.let { p -> (27..32).maxOf { p.worldY[it] } } ?: 0.9f
            val top = 56.dp.toPx(); val bottom = 22.dp.toPx()
            val avail = size.height - top - bottom
            val scale = min(size.width / 1.8f, avail / 2.7f) * zoom
            val camDist = 4f
            val feetY = top + avail * 0.88f
            val center = Offset(size.width / 2, feetY - floorY * scale)

            // Rotate about the vertical axis (yaw), then tilt (pitch), then perspective.
            fun project(x: Float, y: Float, z: Float): Pair<Offset, Float> {
                val x1 = x * cy + z * sy
                val z1 = -x * sy + z * cy
                val y2 = y * cp - z1 * sp
                val z2 = y * sp + z1 * cp
                val f = camDist / (camDist + z2)
                return Offset(center.x + x1 * scale * f, center.y + y2 * scale * f) to z2
            }

            // Ground grid at foot level (lowest heel or toe this frame).
            val grid = Color(0x33FFFFFF)
            for (k in -4..4) {
                val a = k * 0.25f
                drawLine(grid, project(a, floorY, -1f).first, project(a, floorY, 1f).first, 2f)
                drawLine(grid, project(-1f, floorY, a).first, project(1f, floorY, a).first, 2f)
            }
            // Which way is which: target line through the ball (away from the camera = toward the
            // target, down the line), the ball, and labels at both ends.
            val bx = ball?.get(0) ?: 0f
            val bz = ball?.get(1) ?: 0f
            val lineCol = Color(0xAAFFFFFF)
            drawLine(lineCol, project(bx, floorY, bz - 1.3f).first, project(bx, floorY, bz + 1.6f).first, 3f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
            val tip = project(bx, floorY, bz + 1.6f).first
            drawLine(lineCol, tip, project(bx - 0.1f, floorY, bz + 1.4f).first, 4f, cap = StrokeCap.Round)
            drawLine(lineCol, tip, project(bx + 0.1f, floorY, bz + 1.4f).first, 4f, cap = StrokeCap.Round)
            val paint = android.graphics.Paint().apply {
                color = android.graphics.Color.WHITE; textSize = 12.sp.toPx(); isAntiAlias = true
                textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true
            }
            fun label(text: String, x: Float, z: Float) {
                val o = project(x, floorY, z).first
                drawContext.canvas.nativeCanvas.drawText(text, o.x, o.y - 6f, paint)
            }
            label("TARGET", bx, bz + 1.75f)
            label("CAMERA", bx, bz - 1.45f)
            if (ball != null) drawCircle(Color.White, radius = 0.025f * scale, center = project(bx, floorY, bz).first)

            fun hands(p: PoseFrame) = floatArrayOf(
                (p.worldX[15] + p.worldX[16] + p.worldX[19] + p.worldX[20]) / 4,
                (p.worldY[15] + p.worldY[16] + p.worldY[19] + p.worldY[20]) / 4,
                (p.worldZ[15] + p.worldZ[16] + p.worldZ[19] + p.worldZ[20]) / 4,
            )
            val hasClub = clubTrail.any { it != null }
            // Hands path through the swing (faint when the clubhead path is shown).
            val path = Path()
            var started = false
            val last = traceTo ?: trail.lastIndex
            for ((k, p) in trail.withIndex()) {
                if (p == null || k > last) continue
                val h = hands(p)
                val (o, _) = project(h[0], h[1], h[2])
                if (!started) { path.moveTo(o.x, o.y); started = true } else path.lineTo(o.x, o.y)
            }
            if (started) drawPath(path, if (hasClub) Color(0x44FFFFFF) else Color(0x88FFB74D), style = Stroke(width = if (hasClub) 3f else 4f))
            // Clubhead path: solid where seen, faint where the tracker filled a gap.
            fun head(p: PoseFrame, c: FloatArray): Offset {
                val h = hands(p)
                return project(h[0] + c[0] * clubScale, h[1] + c[1] * clubScale, h[2] + c[2] * clubScale).first
            }
            var prev: Offset? = null
            for ((k, p) in trail.withIndex()) {
                val c = clubTrail.getOrNull(k)
                if (p == null || c == null || k > last) { prev = null; continue }
                val o = head(p, c)
                val col = trailColors?.getOrNull(k) ?: Color(0xFFFFB74D)
                prev?.let { drawLine(col.copy(alpha = if (c[3] > 0f) 0.4f else 0.95f), it, o, 6f, cap = StrokeCap.Round) }
                prev = o
            }

            if (pose != null && body != null) {
                drawMannequin(pose, body, ::project, scale, camDist)
            } else if (pose != null) {
                val pts = Array(pose.worldX.size) { project(pose.worldX[it], pose.worldY[it], pose.worldZ[it]) }
                // Far bones first so near ones draw on top. Nearer is brighter.
                PoseTracker.BONES
                    .sortedByDescending { (a, b) -> pts[a].second + pts[b].second }
                    .forEach { (a, b) ->
                        val v = minOf(pose.visibility[a], pose.visibility[b])
                        val depth = ((pts[a].second + pts[b].second) / 2).coerceIn(-1f, 1f)
                        val shade = 0.75f - depth * 0.25f
                        val left = a % 2 == 1 && b % 2 == 1
                        val base = if (left) Color(0.3f * shade, 1f * shade, 0.5f * shade) else Color(0.4f * shade, 0.7f * shade, 1f * shade)
                        drawLine(
                            base.copy(alpha = v * 0.85f + 0.15f), pts[a].first, pts[b].first,
                            strokeWidth = 10f * camDist / (camDist + pts[a].second), cap = StrokeCap.Round,
                        )
                    }
                // Head: nose.
                drawCircle(Color(0xFFFFE082), radius = 0.08f * scale, center = pts[0].first, style = Stroke(5f))
            }
            // Shaft and clubhead on this frame, drawn over the body.
            if (pose != null && clubNow != null) {
                val h = hands(pose)
                val (ho, _) = project(h[0], h[1], h[2])
                val co = head(pose, clubNow)
                drawLine(Color(0xFFDDDDDD), ho, co, 4f, cap = StrokeCap.Round)
                drawCircle(Color(0xFFFFB74D), radius = 0.035f * scale, center = co)
            }
            drawUs.longValue = (System.nanoTime() - t0) / 1000
        }
        // Below the Video/Numbers buttons, which sit in the top corner.
        DrawTime(drawUs, label, Modifier.align(Alignment.BottomStart).padding(6.dp))
    }
}

/**
 * Body drawn as rounded limbs, widths scaled from height, weight and sex.
 * Widths are rough guesses for an average adult, not measured. Faded where the app is guessing.
 */
private fun DrawScope.drawMannequin(
    p: PoseFrame,
    b: BodyProfile,
    project: (Float, Float, Float) -> Pair<Offset, Float>,
    scale: Float,
    camDist: Float,
) {
    val pts = Array(p.worldX.size) { project(p.worldX[it], p.worldY[it], p.worldZ[it]) }
    val build = sqrt((b.bmi / 22f).coerceIn(0.7f, 1.8f)) * (b.heightM / 1.75f)
    val hipW = if (b.female) 1.1f else 1f
    val armW = if (b.female) 0.88f else 1f
    // (from, to, width in metres)
    val parts = listOf(
        Triple(11, 13, 0.095f * armW), Triple(13, 15, 0.075f * armW),
        Triple(12, 14, 0.095f * armW), Triple(14, 16, 0.075f * armW),
        Triple(23, 25, 0.155f * hipW), Triple(25, 27, 0.105f),
        Triple(24, 26, 0.155f * hipW), Triple(26, 28, 0.105f),
        // Shoes: heel to toe, plus ankle to heel.
        Triple(29, 31, 0.09f), Triple(30, 32, 0.09f), Triple(27, 29, 0.075f), Triple(28, 30, 0.075f),
        Triple(15, 19, 0.06f), Triple(16, 20, 0.06f),
    )
    class Piece(val depth: Float, val draw: () -> Unit)
    val pieces = ArrayList<Piece>()
    fun shade(depth: Float, left: Boolean, alpha: Float): Color {
        val s = 0.8f - depth.coerceIn(-1f, 1f) * 0.25f
        val c = if (left) Color(0.55f * s, 0.85f * s, 0.6f * s) else Color(0.6f * s, 0.75f * s, 0.95f * s)
        return c.copy(alpha = alpha)
    }
    for ((a, c, w) in parts) {
        val d = (pts[a].second + pts[c].second) / 2
        val alpha = (minOf(p.visibility[a], p.visibility[c]) * 0.75f + 0.25f).coerceIn(0.25f, 1f)
        pieces += Piece(d) {
            drawLine(
                shade(d, a % 2 == 1, alpha), pts[a].first, pts[c].first,
                strokeWidth = w * build * scale * camDist / (camDist + d), cap = StrokeCap.Round,
            )
        }
    }
    // Torso: shoulders and hips joined, plus a rounded outline for thickness.
    val torsoD = (pts[11].second + pts[12].second + pts[23].second + pts[24].second) / 4
    pieces += Piece(torsoD) {
        val path = Path().apply {
            moveTo(pts[11].first.x, pts[11].first.y); lineTo(pts[12].first.x, pts[12].first.y)
            lineTo(pts[24].first.x, pts[24].first.y); lineTo(pts[23].first.x, pts[23].first.y); close()
        }
        val col = shade(torsoD, false, 0.95f)
        drawPath(path, col)
        drawPath(path, col, style = Stroke(width = 0.12f * build * scale, join = StrokeJoin.Round))
    }
    // Head: a ball above the shoulders, through the nose and ears.
    val headD = pts[0].second
    pieces += Piece(headD) {
        val c = Offset((pts[7].first.x + pts[8].first.x) / 2, (pts[7].first.y + pts[8].first.y) / 2)
        drawCircle(shade(headD, false, 0.95f), radius = 0.085f * (b.heightM / 1.75f) * scale * camDist / (camDist + headD), center = c)
    }
    pieces.sortedByDescending { it.depth }.forEach { it.draw() }
}

@Composable
private fun DrawTime(drawUs: MutableLongState, label: String, modifier: Modifier) {
    Text(
        String.format(
            java.util.Locale.US,
            "%s. Drag to turn, pinch to zoom. Club trace: green back, orange top, red through (depth estimated). %.1f ms",
            label,
            drawUs.longValue / 1000.0,
        ),
        color = Color(0x99FFFFFF),
        fontSize = 10.sp,
        lineHeight = 12.sp,
        modifier = modifier,
    )
}
