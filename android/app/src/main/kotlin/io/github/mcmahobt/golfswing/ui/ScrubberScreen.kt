package io.github.mcmahobt.golfswing.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import io.github.mcmahobt.golfswing.ui.review.ReviewScreen
import io.github.mcmahobt.golfswing.ui.review.Pal
import io.github.mcmahobt.golfswing.ui.home.ClipScreen
import io.github.mcmahobt.golfswing.ui.home.FoundScreen
import io.github.mcmahobt.golfswing.ui.home.HomeScreen
import androidx.activity.compose.BackHandler
import io.github.mcmahobt.golfswing.storage.Club
import io.github.mcmahobt.golfswing.storage.GolferLevel
import io.github.mcmahobt.golfswing.storage.ReferenceInfo
import io.github.mcmahobt.golfswing.swing.ReferenceRanges
import io.github.mcmahobt.golfswing.swing.ReferenceSet
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import io.github.mcmahobt.golfswing.swing.Swing
import io.github.mcmahobt.golfswing.swing.Measurement
import io.github.mcmahobt.golfswing.swing.ProRanges
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import io.github.mcmahobt.golfswing.club.ClubTrack
import io.github.mcmahobt.golfswing.pose.PoseFrame
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import io.github.mcmahobt.golfswing.pose.PoseModel
import io.github.mcmahobt.golfswing.pose.PoseTracker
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
fun ScrubberScreen(vm: ScrubberViewModel, onCamera: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.open(uri)
    }
    val pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
    val loaded = vm.state as? ScreenState.Loaded
    val done = vm.tracking as? TrackingState.Done
    val canReview = loaded != null && done != null && vm.swings.getOrNull(vm.selectedSwing)?.events != null
    // Where Back goes from the tools: the screen they were opened from.
    var toolsFrom by remember { mutableStateOf(Page.FOUND) }
    val openTools = { toolsFrom = if (vm.page == Page.TOOLS) toolsFrom else vm.page; vm.page = Page.TOOLS }
    val backFromTools = {
        vm.page = when {
            toolsFrom == Page.REVIEW && canReview -> Page.REVIEW
            toolsFrom == Page.HOME -> Page.HOME
            done != null -> Page.FOUND
            else -> Page.CLIP
        }
    }
    BackHandler(enabled = vm.page != Page.HOME) {
        when (vm.page) {
            Page.REVIEW -> vm.page = Page.FOUND
            Page.TOOLS -> backFromTools()
            else -> vm.page = Page.HOME
        }
    }
    Scaffold(containerColor = Pal.bg) { padding ->
        val m = Modifier.padding(padding)
        when (vm.page) {
            Page.HOME -> { HomeScreen(vm, onImport = pick, onRecord = onCamera, onTools = openTools, modifier = m); return@Scaffold }
            Page.CLIP -> { ClipScreen(vm, onImport = pick, modifier = m); return@Scaffold }
            Page.FOUND -> {
                FoundScreen(vm, onReview = { i -> vm.selectSwing(i); vm.page = Page.REVIEW }, onTools = openTools, modifier = m)
                return@Scaffold
            }
            Page.REVIEW -> {
                if (canReview) ReviewScreen(
                    vm, loaded!!.info, done!!, onImport = pick, onCamera = onCamera, onTools = openTools,
                    onBack = { vm.page = Page.FOUND }, modifier = m,
                ) else LaunchedEffect(Unit) { vm.page = if (done != null) Page.FOUND else Page.HOME }
                return@Scaffold
            }
            Page.TOOLS -> if (loaded == null) { LaunchedEffect(Unit) { vm.page = Page.HOME }; return@Scaffold }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { backFromTools() }) { Text("Back") }
                Text(
                    "Frame-by-frame tools",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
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
    // Once swings are found, the timing details give their room to the frame.
    if (vm.tracking !is TrackingState.Done) TimingCard(info)
    TrackingControls(vm)
    if (vm.tracking is TrackingState.Done) SwingBar(vm, info)

    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val f = vm.frame
        val done = vm.tracking as? TrackingState.Done
        if (done != null && vm.view == FrameView.NUMBERS) {
            val s = vm.swings.getOrNull(vm.selectedSwing)
            MeasurementsPanel(
                s, s?.let { vm.measurements[it] }, (s?.let { vm.decisions[it] } as? Decision.Saved)?.club ?: vm.club,
                vm.referenceSet, Modifier.fillMaxSize(),
            )
        } else if (done != null && vm.view == FrameView.THREE_D) {
            Swing3D(vm, done, info)
        } else if (f != null) {
            Image(
                bitmap = f,
                contentDescription = "Video frame ${vm.frameIndex + 1}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            val pose = vm.currentPose
            if (pose != null && vm.showSkeleton && !vm.labelling) {
                SkeletonOverlay(pose, f.width, f.height, Modifier.fillMaxSize())
                if (done != null) ClubOverlay(vm, done, f.width, f.height, Modifier.fillMaxSize())
            }
            if (vm.labelling) ClubLabelOverlay(vm, f, Modifier.fillMaxSize())
        } else {
            CircularProgressIndicator()
        }
        if (done != null) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FrameView.entries.filter { it != vm.view }.forEach { v ->
                    FilledTonalButton(onClick = { vm.view = v }) { Text(v.label) }
                }
            }
        }
    }

    val i = vm.frameIndex
    val t = info.realTimesUs[i]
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
    if (vm.view == FrameView.VIDEO || vm.tracking !is TrackingState.Done) ClubLabelControls(vm)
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
private fun TrackingControls(vm: ScrubberViewModel) {
    val t = vm.tracking
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PoseModel.entries.forEach { m ->
            FilterChip(
                selected = vm.poseModel == m,
                onClick = { vm.poseModel = m },
                label = { Text(m.label) },
                enabled = t !is TrackingState.Running,
            )
        }
        Button(onClick = { vm.trackBody() }, enabled = t !is TrackingState.Running) {
            Text("Track body")
        }
        if (t is TrackingState.Done) {
            FilterChip(
                selected = vm.showSkeleton,
                onClick = { vm.showSkeleton = !vm.showSkeleton },
                label = { Text("Skeleton") },
            )
        }
    }
    when (t) {
        TrackingState.Idle -> {}
        is TrackingState.Running -> {
            LinearProgressIndicator(
                progress = { if (t.total > 0) t.done.toFloat() / t.total else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Tracking with ${t.model.label}: ${t.done} of ${t.total} frames")
        }
        is TrackingState.Done -> {
            val r = t.result
            Text(
                String.format(
                    Locale.US,
                    "%s: body found in %d of %d frames. %.1f s total (pose %.0f ms per frame, decode %.1f s)",
                    r.model.label, r.framesWithBody, r.poses.size, r.totalMs / 1000.0,
                    r.poseMsPerFrame, r.decodeMs / 1000.0,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        is TrackingState.Failed -> Text(
            "Tracking failed: ${t.message}",
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun SwingBar(vm: ScrubberViewModel, info: VideoInfo) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (vm.swings.isEmpty()) Text("No swings found.", style = MaterialTheme.typography.bodySmall)
        vm.swings.forEachIndexed { i, s ->
            FilterChip(
                selected = vm.selectedSwing == i,
                onClick = { vm.selectSwing(i) },
                label = {
                    Text(
                        String.format(
                            Locale.US, "Swing %d%s %.1f-%.1f s%s", i + 1, if (s.manual) " (marked)" else "",
                            info.realTimesUs[s.start] / 1e6, info.realTimesUs[s.end] / 1e6,
                            when (vm.decisions[s]) {
                                is Decision.Saved -> " - saved"
                                Decision.Discarded -> " - discarded"
                                else -> ""
                            },
                        ),
                    )
                },
            )
        }
        OutlinedButton(onClick = { vm.markSwingHere() }) { Text("Mark swing here") }
    }
    val e = vm.swings.getOrNull(vm.selectedSwing)?.events
    if (e != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Address" to e.address, "Top" to e.top, "Impact" to e.impact, "Finish" to e.finish)
                .forEach { (label, idx) ->
                    FilterChip(
                        selected = vm.frameIndex == idx,
                        onClick = { vm.seekTo(idx) },
                        label = { Text(label) },
                    )
                }
        }
    }
    val selected = vm.swings.getOrNull(vm.selectedSwing)
    if (selected != null) KeepPrompt(vm, selected)
}

/** The swing's recorded numbers, with a pro range only where one is sourced ([ProRanges]). */
@Composable
internal fun MeasurementsPanel(swing: Swing?, list: List<Measurement>?, club: Club, refs: ReferenceSet?, modifier: Modifier, topPad: Int = 56) {
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .verticalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = topPad.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            swing == null -> Text("Pick a swing first.")
            swing.events == null -> Text("Marked by hand: no Address, Top and Impact found, so nothing to measure yet.")
            list == null -> Text("Measuring...")
            list.isEmpty() -> Text("Could not measure this swing (body not clear enough).")
            else -> {
                Text(
                    "Pro ranges are shown only where published pro data measures the same thing the same way, " +
                        "or from strong players you filmed as reference swings. The rest are your numbers alone.",
                    style = MaterialTheme.typography.bodySmall,
                )
                val g = refs?.golfers?.get(club) ?: 0
                Text(
                    "Reference swings (${club.label}): $g golfers, ${refs?.swings?.get(club) ?: 0} swings." +
                        if (g < ReferenceRanges.MIN_GOLFERS) " Their ranges appear from ${ReferenceRanges.MIN_GOLFERS} golfers." else "",
                    style = MaterialTheme.typography.bodySmall,
                )
                list.forEach { m ->
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(m.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(
                                String.format(Locale.US, if (m.unit == "s") "%.2f %s" else "%.1f %s", m.value, m.unit),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        listOfNotNull(ProRanges.forKey(m.key, club), refs?.range(club, m.key)).forEach { r ->
                            fun show(v: Double) = when (m.unit) {
                                ": 1" -> String.format(Locale.US, "%.1f:1", v)
                                "s" -> String.format(Locale.US, "%.2f s", v)
                                else -> String.format(Locale.US, "%.1f %s", v, m.unit)
                            }
                            // Compare the number as shown, so 0.698 s shown as 0.70 is not "below 0.70".
                            val dp = if (m.unit == "s") 100.0 else 10.0
                            val shown = Math.round(m.value * dp) / dp
                            val where = when {
                                shown < r.low -> "below"
                                shown > r.high -> "above"
                                else -> "inside"
                            }
                            Text(
                                "Pro range ${show(r.low)} to ${show(r.high)} (${r.who}): you are $where it.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (r.note.isNotEmpty()) Text(r.note, style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Source: ${r.source}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "Confidence: ${m.confidence.name.lowercase()}. ${m.note}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Marks a swing as a reference swing: a strong player the user filmed, used to build pro
 * ranges. Saving needs the golfer and the user's confirmation of written permission.
 */
@Composable
internal fun ReferenceDialog(club: Club, last: ReferenceInfo?, onDismiss: () -> Unit, onSave: (ReferenceInfo) -> Unit) {
    var golfer by remember { mutableStateOf(last?.golfer ?: "") }
    var level by remember { mutableStateOf(last?.level ?: GolferLevel.CLUB_PRO) }
    var handicap by remember { mutableStateOf(last?.handicap ?: "") }
    var consent by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reference swing (${club.label})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "For building pro ranges from strong players you filmed. Kept on this phone only; " +
                        "ranges never show names.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = golfer, onValueChange = { golfer = it }, singleLine = true,
                    label = { Text("Golfer (name or initials)") },
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GolferLevel.entries.forEach { l ->
                        FilterChip(selected = level == l, onClick = { level = l }, label = { Text(l.label) })
                    }
                }
                OutlinedTextField(
                    value = handicap, onValueChange = { handicap = it.take(6) }, singleLine = true,
                    label = { Text("Handicap (optional, e.g. 2 or +1)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consent, onCheckedChange = { consent = it })
                    Text(
                        "They gave written permission to use measurements from their swings in this app.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = consent && golfer.isNotBlank(),
                onClick = { onSave(ReferenceInfo(golfer.trim(), level, handicap.trim(), consent)) },
            ) { Text("Save as reference") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Brief item 6: after a swing is rendered, ask to keep it. Declined swings are deleted. */
@Composable
private fun KeepPrompt(vm: ScrubberViewModel, swing: Swing) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (val d = vm.decisions[swing]) {
                Decision.Preparing, null -> Text("Preparing this swing...", style = MaterialTheme.typography.bodySmall)
                is Decision.Saved -> Text(
                    "Saved as ${d.club.label}" + (if (d.reference != null) ", reference swing" else "") + ". Saved swings: ${vm.savedCount}",
                )
                Decision.Discarded -> Text("Discarded. Its files are deleted.")
                is Decision.Failed -> Text("Problem: ${d.message}", color = MaterialTheme.colorScheme.error)
                Decision.Undecided -> {
                    Text("Keep this swing?", style = MaterialTheme.typography.titleSmall)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Club.entries.forEach { c ->
                            FilterChip(selected = vm.club == c, onClick = { vm.club = c }, label = { Text(c.label) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.saveSelected() }) { Text("Save") }
                        OutlinedButton(onClick = { vm.discardSelected() }) { Text("Discard") }
                        val others = vm.swings.count { vm.decisions[it] == Decision.Undecided }
                        if (others > 1) {
                            TextButton(onClick = { vm.discardAllRest() }) { Text("Discard all the rest") }
                        }
                    }
                    var askRef by remember { mutableStateOf(false) }
                    TextButton(onClick = { askRef = true }) { Text("Save as reference (a strong player I filmed)...") }
                    if (askRef) ReferenceDialog(vm.club, vm.lastReference, onDismiss = { askRef = false }) { ref ->
                        askRef = false
                        vm.saveSelected(ref)
                    }
                }
            }
        }
    }
}

/** Draws the pose over an image shown with ContentScale.Fit. Unsure joints fade out. */
@Composable
private fun SkeletonOverlay(pose: PoseFrame, imageW: Int, imageH: Int, modifier: Modifier) {
    Canvas(modifier) {
        val scale = minOf(size.width / imageW, size.height / imageH)
        val w = imageW * scale
        val h = imageH * scale
        val left = (size.width - w) / 2
        val top = (size.height - h) / 2
        fun pt(i: Int) = Offset(left + pose.x[i] * w, top + pose.y[i] * h)
        fun alpha(v: Float) = (v.coerceIn(0f, 1f) * 0.85f + 0.15f)
        PoseTracker.BONES.forEach { (a, b) ->
            if (a < pose.x.size && b < pose.x.size) {
                val v = minOf(pose.visibility[a], pose.visibility[b])
                drawLine(
                    color = Color(0xFF39FF88).copy(alpha = alpha(v)),
                    start = pt(a),
                    end = pt(b),
                    strokeWidth = 4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        for (i in 11 until pose.x.size) {
            drawCircle(
                color = Color(0xFFFFD84D).copy(alpha = alpha(pose.visibility[i])),
                radius = 3.5.dp.toPx(),
                center = pt(i),
            )
        }
    }
}

/**
 * Clubhead path through the selected swing up to the frame on screen, smoothed
 * by ClubTrack. Solid where the model saw the clubhead, dashed and faint where
 * the gap was filled. Outside a swing: the raw detection only.
 */
@Composable
private fun ClubOverlay(vm: ScrubberViewModel, done: TrackingState.Done, imageW: Int, imageH: Int, modifier: Modifier) {
    val poses = done.result.poses
    val info = (vm.state as? ScreenState.Loaded)?.info
    val i = vm.frameIndex
    val s = vm.swings.getOrNull(vm.selectedSwing)?.takeIf { i in it.start..it.end }
    val track = remember(done, s, info) {
        if (s == null || info == null) null
        else ClubTrack.track(
            (s.start..s.end).map { poses.getOrNull(it)?.club },
            LongArray(s.end - s.start + 1) { info.realTimesUs[s.start + it] },
            imageW.toFloat() / imageH, s.events?.let { info.realTimesUs[it.impact] },
        )
    }
    val pink = Color(0xFFFF3B6B)
    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
    val fps = remember(s, info) { if (s == null || info == null) 0.0 else ClubTrack.fps(info.realTimesUs, s.start, s.end) }
    val slow = s != null && fps < ClubTrack.MIN_FULL_FPS
    if (slow) {
        Box(modifier) {
            Text(
                String.format(Locale.US, "Low frame rate (%.0f fps): club path is an estimate", fps),
                color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomCenter).background(Color(0x99000000)).padding(4.dp),
            )
        }
    }
    Canvas(modifier) {
        val scale = minOf(size.width / imageW, size.height / imageH)
        val w = imageW * scale
        val h = imageH * scale
        val left = (size.width - w) / 2
        val top = (size.height - h) / 2
        fun at(x: Float, y: Float) = Offset(left + x * w, top + y * h)
        if (s == null || track == null) {
            val c = poses.getOrNull(i)?.club
            if (c != null && c.visible >= 0.5f) drawCircle(pink, 9.dp.toPx(), at(c.x, c.y), style = Stroke(3.dp.toPx()))
            return@Canvas
        }
        for (k in 1..(i - s.start)) {
            val a = track[k - 1] ?: continue
            val b = track[k] ?: continue
            val est = a.estimated || b.estimated || slow
            drawLine(
                pink.copy(alpha = if (est) 0.5f else 0.9f), at(a.x, a.y), at(b.x, b.y), 3.dp.toPx(),
                cap = StrokeCap.Round, pathEffect = if (est) dash else null,
            )
        }
        val c = track.getOrNull(i - s.start)
        if (c != null) {
            drawCircle(pink.copy(alpha = if (c.estimated || slow) 0.5f else 1f), 9.dp.toPx(), at(c.x, c.y), style = Stroke(3.dp.toPx()))
        }
    }
}

@Composable
private fun TimingCard(info: VideoInfo) {
    Card(Modifier.fillMaxWidth()) {
        ProvideTextStyle(MaterialTheme.typography.bodySmall) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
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
}
