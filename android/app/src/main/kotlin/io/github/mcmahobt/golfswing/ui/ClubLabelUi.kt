package io.github.mcmahobt.golfswing.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * Press on the clubhead, slide to fine-tune while the magnifier shows the spot,
 * and lift to save. The app then moves on by the chosen step.
 */
@Composable
fun ClubLabelOverlay(vm: ScrubberViewModel, image: ImageBitmap, modifier: Modifier) {
    var touch by remember { mutableStateOf<Offset?>(null) }
    val caughtUp = vm.shownIndex == vm.frameIndex
    Canvas(
        modifier.pointerInput(image) {
            awaitEachGesture {
                val down = awaitFirstDown()
                touch = down.position
                var last = down.position
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull() ?: break
                    if (!c.pressed) break
                    last = c.position
                    touch = last
                    c.consume()
                }
                // Map from the screen to 0..1 of the picture (image is drawn with ContentScale.Fit).
                val s = minOf(size.width.toFloat() / image.width, size.height.toFloat() / image.height)
                val left = (size.width - image.width * s) / 2
                val top = (size.height - image.height * s) / 2
                val x = (last.x - left) / (image.width * s)
                val y = (last.y - top) / (image.height * s)
                touch = null
                if (x in 0f..1f && y in 0f..1f) vm.label(x, y)
            }
        },
    ) {
        val s = minOf(size.width / image.width, size.height / image.height)
        val left = (size.width - image.width * s) / 2
        val top = (size.height - image.height * s) / 2
        fun toScreen(x: Float, y: Float) = Offset(left + x * image.width * s, top + y * image.height * s)

        // This frame's label (yellow), and the previous labelled frame's (faint) to show the path.
        vm.labels.keys.filter { it < vm.frameIndex }.maxOrNull()?.let { vm.labels[it] }?.let { p ->
            if (p.x != null && p.y != null) drawCircle(Color(0x66FFFFFF), 10.dp.toPx(), toScreen(p.x, p.y), style = Stroke(2.dp.toPx()))
        }
        vm.labels[vm.frameIndex]?.let { l ->
            if (l.x != null && l.y != null) {
                val c = toScreen(l.x, l.y)
                drawCircle(Color(0xFFFFEB3B), 12.dp.toPx(), c, style = Stroke(3.dp.toPx()))
            }
        }
        if (!caughtUp) drawRect(Color(0x55000000))

        // Magnifier: 4x around the finger, in the corner away from the finger.
        val t = touch ?: return@Canvas
        val zoom = 4f
        val box = 130.dp.toPx()
        val srcHalf = box / zoom / s / 2
        val cx = (t.x - left) / s
        val cy = (t.y - top) / s
        val sx = (cx - srcHalf).toInt().coerceIn(0, (image.width - 2 * srcHalf).toInt().coerceAtLeast(0))
        val sy = (cy - srcHalf).toInt().coerceIn(0, (image.height - 2 * srcHalf).toInt().coerceAtLeast(0))
        val dst = if (t.x < size.width / 2) Offset(size.width - box - 8f, 8f) else Offset(8f, 8f)
        drawImage(
            image,
            srcOffset = IntOffset(sx, sy),
            srcSize = IntSize((2 * srcHalf).toInt(), (2 * srcHalf).toInt()),
            dstOffset = IntOffset(dst.x.toInt(), dst.y.toInt()),
            dstSize = IntSize(box.toInt(), box.toInt()),
        )
        drawRect(Color.White, dst, Size(box, box), style = Stroke(2.dp.toPx()))
        // Crosshair where the finger is, inside the magnifier.
        val mx = dst.x + (cx - sx) * zoom * s
        val my = dst.y + (cy - sy) * zoom * s
        drawLine(Color.Red, Offset(mx - 12f, my), Offset(mx + 12f, my), 2f)
        drawLine(Color.Red, Offset(mx, my - 12f), Offset(mx, my + 12f), 2f)
        drawCircle(Color(0xAAFFEB3B), 6.dp.toPx(), t, style = Stroke(2.dp.toPx()))
    }
}

@Composable
fun ClubLabelControls(vm: ScrubberViewModel) {
    if (!vm.labelling) {
        OutlinedButton(onClick = { vm.startLabelling(true) }) { Text("Mark clubhead (for training)") }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Press on the clubhead, slide to adjust, lift to save. This clip: ${vm.labels.size}. " +
                "All clips: ${vm.labelTotal} of about 700 needed.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(onClick = { vm.label(null, null) }) { Text("Not visible") }
            OutlinedButton(onClick = { vm.undoLabel() }) { Text("Undo") }
            Text("Step")
            listOf(1, 2, 4, 8).forEach { n ->
                FilterChip(selected = vm.labelStep == n, onClick = { vm.labelStep = n }, label = { Text("$n") })
            }
            OutlinedButton(onClick = { vm.startLabelling(false) }) { Text("Done") }
        }
    }
}
