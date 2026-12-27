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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.pose.PoseTracker
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Rough 3D view of MediaPipe's world landmarks (metres, centred on the hips,
 * y down). Raw model output, no cleanup yet (that is step 3). Drag to rotate,
 * pinch to zoom, double-tap to return to the camera's view.
 * [trail] is the hands' path through the selected swing, drawn faintly.
 */
@Composable
fun Pose3DView(pose: PoseFrame?, trail: List<PoseFrame?>, modifier: Modifier = Modifier) {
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
            val scale = min(size.width, size.height) * 0.52f * zoom
            val camDist = 4f
            val center = Offset(size.width / 2, size.height * 0.48f)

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
            val floorY = pose?.let { p -> (27..32).maxOf { p.worldY[it] } } ?: 0.9f
            val grid = Color(0x33FFFFFF)
            for (k in -4..4) {
                val a = k * 0.25f
                drawLine(grid, project(a, floorY, -1f).first, project(a, floorY, 1f).first, 2f)
                drawLine(grid, project(-1f, floorY, a).first, project(1f, floorY, a).first, 2f)
            }
            // Arrow toward the camera (down-the-line view direction).
            drawLine(Color(0x8890CAF9), project(0f, floorY, -1.1f).first, project(0f, floorY, -0.7f).first, 5f)

            // Hands path through the swing.
            val path = Path()
            var started = false
            for (p in trail) {
                if (p == null) continue
                val (o, _) = project(
                    (p.worldX[15] + p.worldX[16]) / 2, (p.worldY[15] + p.worldY[16]) / 2, (p.worldZ[15] + p.worldZ[16]) / 2,
                )
                if (!started) { path.moveTo(o.x, o.y); started = true } else path.lineTo(o.x, o.y)
            }
            if (started) drawPath(path, Color(0x88FFB74D), style = Stroke(width = 4f))

            if (pose != null) {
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
            drawUs.longValue = (System.nanoTime() - t0) / 1000
        }
        DrawTime(drawUs, Modifier.align(Alignment.TopStart).padding(8.dp))
    }
}

@Composable
private fun DrawTime(drawUs: MutableLongState, modifier: Modifier) {
    Text(
        String.format(
            java.util.Locale.US,
            "Rough 3D. Drag sideways to turn, pinch to zoom,\ndouble-tap for camera view. Green = left side,\norange = hands path. Drawn in %.1f ms",
            drawUs.longValue / 1000.0,
        ),
        color = Color(0x99FFFFFF),
        fontSize = 10.sp,
        lineHeight = 12.sp,
        modifier = modifier,
    )
}
