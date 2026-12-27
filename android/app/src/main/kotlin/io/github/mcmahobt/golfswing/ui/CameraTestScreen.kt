package io.github.mcmahobt.golfswing.ui

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import io.github.mcmahobt.golfswing.camera.CameraProbe
import io.github.mcmahobt.golfswing.camera.SpeedOption
import io.github.mcmahobt.golfswing.camera.TestRecorder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import java.io.File

/**
 * Step 2, first task: what frame rate Samsung lets other apps record at.
 * Shows what the camera offers, then records a 5 s test clip and opens it
 * in the scrubber so its real timing shows.
 */
@Composable
fun CameraTestScreen(onBack: () -> Unit, onRecorded: (File) -> Unit) {
    val context = LocalContext.current
    val probe = remember { runCatching { CameraProbe.probe(context) } }
    remember(probe) {
        probe.onSuccess { Log.i(ScrubberViewModel.TAG, "Camera report\n" + it.report) }
        probe.onFailure { Log.e(ScrubberViewModel.TAG, "Camera probe failed", it) }
    }
    val result = probe.getOrNull()
    var chosen by remember { mutableStateOf(result?.best) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val scope = rememberCoroutineScope()
    val recorder = remember { TestRecorder(context) }
    DisposableEffect(Unit) { onDispose { recorder.close() } }
    // The preview surface, ready once it has the chosen size.
    var surface by remember { mutableStateOf(CompletableDeferred<Surface>()) }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Camera speed test", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onBack, enabled = !busy) { Text("Back") }
            }
            Text(
                "What the camera lets this app record:",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                result?.report ?: "Could not read the cameras: ${probe.exceptionOrNull()?.message}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp).verticalScroll(rememberScrollState()),
            )
            val options = result?.options.orEmpty().sortedByDescending { it.fps }
            if (options.isEmpty()) {
                Text("No back-camera mode of 60 fps or more is offered to apps.")
            } else {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEach { o ->
                        FilterChip(
                            selected = chosen == o,
                            onClick = { chosen = o; surface = CompletableDeferred() },
                            enabled = !busy,
                            label = { Text(o.label) },
                        )
                    }
                }
            }
            val o = chosen
            if (!granted) {
                Button(onClick = { askPermission.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            } else if (o != null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    key(o) { Preview(o) { surface.complete(it) } }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            status = "Starting camera..."
                            scope.launch {
                                val dir = File(context.getExternalFilesDir(null), "camera_test").apply { mkdirs() }
                                val out = File(dir, "test_${o.fps}fps_${System.currentTimeMillis()}.mp4")
                                val r = runCatching {
                                    recorder.record(o, surface.await(), out, seconds = 5) { status = "Recording 5 s at ${o.fps} fps..." }
                                }
                                busy = false
                                r.onSuccess {
                                    Log.i(ScrubberViewModel.TAG, "Test recording done: ${o.label} -> ${out.name} ${out.length() / 1024} KB")
                                    status = "Done."
                                    onRecorded(out)
                                }.onFailure { e ->
                                    Log.e(ScrubberViewModel.TAG, "Test recording failed: ${o.label}", e)
                                    status = "Failed: ${e.message}"
                                    out.delete()
                                }
                            }
                        },
                    ) { Text("Record 5 s") }
                    Text(status, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Camera preview with its buffer fixed to the recording size (high-speed mode requires matching sizes). */
@Composable
private fun Preview(o: SpeedOption, onReady: (Surface) -> Unit) {
    // Sensor is landscape; the phone is upright, so the picture is tall.
    AndroidView(
        modifier = Modifier.aspectRatio(o.size.height.toFloat() / o.size.width),
        factory = { ctx ->
            SurfaceView(ctx).apply {
                holder.setFixedSize(o.size.width, o.size.height)
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {}
                    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
                        if (width == o.size.width && height == o.size.height) onReady(h.surface)
                    }
                    override fun surfaceDestroyed(h: SurfaceHolder) {}
                })
            }
        },
    )
}
