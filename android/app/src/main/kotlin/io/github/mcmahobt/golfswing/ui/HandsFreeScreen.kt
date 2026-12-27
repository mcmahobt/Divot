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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import io.github.mcmahobt.golfswing.camera.HandsFreeSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** Hands-free recording: prop the phone down the line and just hit balls. */
@Composable
fun HandsFreeScreen(onBack: () -> Unit, onSpeedTest: () -> Unit, onOpen: (File) -> Unit) {
    val context = LocalContext.current
    val option = remember { runCatching { CameraProbe.probe(context).best }.getOrNull() }
    val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    fun allGranted() = needed.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    var granted by remember { mutableStateOf(allGranted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = allGranted() }
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<HandsFreeSession?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val surface = remember { CompletableDeferred<Pair<Surface, SurfaceView>>() }

    DisposableEffect(Unit) { onDispose { session?.stop() } }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Hands-free", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { session?.stop(); session = null; onSpeedTest() }) { Text("Speed test") }
                OutlinedButton(onClick = { session?.stop(); session = null; onBack() }) { Text("Back") }
            }
            when {
                option == null -> Text("This phone does not offer a fast enough camera mode.")
                !granted -> {
                    Text("Hands-free needs the camera, and the microphone to hear the club hit the ball. Sound is only used for that and is not saved.")
                    Button(onClick = { ask.launch(needed) }) { Text("Allow camera and microphone") }
                }
                else -> {
                    val s = session
                    Text(
                        s?.status ?: error ?: "Prop the phone behind you, down the line, then tap Start. Recording at ${option.label}.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        AndroidView(
                            modifier = Modifier.aspectRatio(option.size.height.toFloat() / option.size.width),
                            factory = { ctx ->
                                SurfaceView(ctx).apply {
                                    keepScreenOn = true
                                    holder.setFixedSize(option.size.width, option.size.height)
                                    holder.addCallback(object : SurfaceHolder.Callback {
                                        override fun surfaceCreated(h: SurfaceHolder) {}
                                        override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {
                                            if (w == option.size.width && hh == option.size.height) surface.complete(h.surface to this@apply)
                                        }
                                        override fun surfaceDestroyed(h: SurfaceHolder) {}
                                    })
                                }
                            },
                        )
                    }
                    if (s != null) Meters(s)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (s == null) {
                            Button(onClick = {
                                error = null
                                val newSession = HandsFreeSession(context, scope, option)
                                session = newSession
                                scope.launch {
                                    val (surf, view) = surface.await()
                                    runCatching { newSession.start(surf, view) }.onFailure { e ->
                                        Log.e(ScrubberViewModel.TAG, "Hands-free start failed", e)
                                        newSession.stop()
                                        session = null
                                        error = "Could not start: ${e.message}"
                                    }
                                }
                            }) { Text("Start") }
                        } else {
                            OutlinedButton(onClick = { s.stop(); session = null }) { Text("Stop") }
                            Switch(checked = s.keepUnconfirmed, onCheckedChange = { s.keepUnconfirmed = it })
                            Text("Keep sounds without a swing (testing)", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (s != null && s.captures.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            s.captures.forEachIndexed { i, c ->
                                OutlinedButton(onClick = { s.stop(); session = null; onOpen(c.file) }) {
                                    Text("Open ${i + 1}: ${c.label}")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Meters(s: HandsFreeSession) {
    var level by remember { mutableFloatStateOf(0f) }
    var hands by remember { mutableFloatStateOf(Float.NaN) }
    var frames by remember { mutableLongStateOf(0L) }
    LaunchedEffect(s) {
        while (true) {
            level = s.level; hands = s.handHeight; frames = s.framesEncoded
            delay(150)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Sound", style = MaterialTheme.typography.bodySmall)
        LinearProgressIndicator(progress = { level.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        Text(
            (if (hands.isNaN()) "Body: not found" else String.format(Locale.US, "Hands: %.1f torso lengths above hips", hands)) +
                "   Frames filmed: $frames",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
