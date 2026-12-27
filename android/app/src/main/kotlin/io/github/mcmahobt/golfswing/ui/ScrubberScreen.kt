package io.github.mcmahobt.golfswing.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.mcmahobt.golfswing.video.VideoInfo
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ScrubberScreen(vm: ScrubberViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.open(uri)
    }
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Golf Swing Analyzer",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }) { Text("Import video") }
            }
            when (val s = vm.state) {
                ScreenState.Empty -> Text("Pick a swing video to start.")
                ScreenState.Loading -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text("Reading frame timestamps...")
                }
                is ScreenState.Error -> Text(
                    "Couldn't open that video: ${s.message}",
                    color = MaterialTheme.colorScheme.error,
                )
                is ScreenState.Loaded -> LoadedContent(vm, s.info)
            }
        }
    }
}

@Composable
private fun ColumnScope.LoadedContent(vm: ScrubberViewModel, info: VideoInfo) {
    TimingCard(info)

    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val f = vm.frame
        if (f != null) {
            Image(
                bitmap = f,
                contentDescription = "Video frame ${vm.frameIndex + 1}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        } else {
            CircularProgressIndicator()
        }
    }

    val i = vm.frameIndex
    val t = info.frameTimesUs[i]
    val gap = info.gapBeforeUs(i)
    Text(
        buildString {
            append("Frame ${i + 1} of ${info.frameCount}   ")
            append(String.format(Locale.US, "%.3f s", t / 1e6))
            if (gap != null) append(String.format(Locale.US, "   +%.1f ms", gap / 1000.0))
        },
        style = MaterialTheme.typography.titleMedium,
    )
    Text(
        "Frame drawn in ${vm.frameDecodeMs} ms",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (info.frameCount > 1) {
        Slider(
            value = i.toFloat(),
            onValueChange = { vm.seekTo(it.roundToInt()) },
            valueRange = 0f..(info.frameCount - 1).toFloat(),
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        OutlinedButton(onClick = { vm.step(-10) }) { Text("-10") }
        OutlinedButton(onClick = { vm.step(-1) }) { Text("-1") }
        OutlinedButton(onClick = { vm.step(1) }) { Text("+1") }
        OutlinedButton(onClick = { vm.step(10) }) { Text("+10") }
    }
}

@Composable
private fun TimingCard(info: VideoInfo) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(info.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(
                String.format(
                    Locale.US, "%d x %d, %s, %.2f s, %d frames",
                    info.width, info.height, info.codecLabel, info.durationUs / 1e6, info.frameCount,
                ),
            )
            Text(
                String.format(
                    Locale.US, "Frame rate from timestamps: %.1f fps (gaps %.1f to %.1f ms)",
                    info.timestampFps, info.minGapUs / 1000.0, info.maxGapUs / 1000.0,
                ),
            )
            Text(
                "Container says: " + (info.containerFps?.let { String.format(Locale.US, "%.1f fps", it) } ?: "nothing") +
                    "   Capture rate tag: " + (info.captureFps?.let { String.format(Locale.US, "%.0f fps", it) } ?: "none"),
            )
            if (info.rotationDegrees != 0) Text("Rotation: ${info.rotationDegrees} degrees")
            Text(
                "Timestamps read in ${info.probeMillis} ms",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
