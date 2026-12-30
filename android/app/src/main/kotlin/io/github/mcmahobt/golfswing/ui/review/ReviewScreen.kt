package io.github.mcmahobt.golfswing.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.mcmahobt.golfswing.club.ClubTrack
import io.github.mcmahobt.golfswing.pose.BodyProfileStore
import io.github.mcmahobt.golfswing.storage.Club
import io.github.mcmahobt.golfswing.swing.Confidence
import io.github.mcmahobt.golfswing.swing.Measurement
import io.github.mcmahobt.golfswing.swing.ProRange
import io.github.mcmahobt.golfswing.swing.ProRanges
import io.github.mcmahobt.golfswing.ui.BodyDialog
import io.github.mcmahobt.golfswing.ui.Decision
import io.github.mcmahobt.golfswing.ui.MeasurementsPanel
import io.github.mcmahobt.golfswing.ui.ReferenceDialog
import io.github.mcmahobt.golfswing.ui.ScrubberViewModel
import io.github.mcmahobt.golfswing.ui.TrackingState
import io.github.mcmahobt.golfswing.video.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private enum class Stage(val label: String) { VIDEO("Video"), SPLIT("Split"), THREE_D("3D") }

private val SPEEDS = listOf(0.125f to "⅛×", 0.25f to "¼×", 0.5f to "½×", 1f to "1×")

/**
 * Swing review (design v2): the film, the 3D body and the clubhead trace up front, with a
 * timeline, playback and the key numbers below. Everything else sits behind the menu.
 */
@Composable
fun ReviewScreen(
    vm: ScrubberViewModel,
    info: VideoInfo,
    done: TrackingState.Done,
    onImport: () -> Unit,
    onCamera: () -> Unit,
    onTools: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val swing = vm.swings.getOrNull(vm.selectedSwing)
    val list = swing?.let { vm.measurements[it] }
    var profile by remember { mutableStateOf(BodyProfileStore.load(context)) }
    val data by produceState<ReviewData?>(null, done, swing, list, profile) {
        value = null
        value = if (swing == null) null else withContext(Dispatchers.Default) {
            runCatching { ReviewData.build(info, done.result.poses, swing, list, profile) }
                .onFailure { android.util.Log.e("SwingTiming", "Review data failed", it) }.getOrNull()
        }
    }
    val player = remember(info.uri) { SwingPlayer(context, info.uri) }
    DisposableEffect(player) { onDispose { player.release() } }

    var stage by remember { mutableStateOf(Stage.SPLIT) }
    var idx by remember(swing) { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(0.25f) }
    var showTrace by remember { mutableStateOf(true) }
    var live by remember { mutableStateOf(false) }
    var showPlane by remember { mutableStateOf(true) }
    var showBody by remember { mutableStateOf(true) }
    var turned by remember { mutableStateOf(false) }
    val cam = remember(swing) { View3D(0f) }
    var menu by remember { mutableStateOf(false) }
    var keep by remember { mutableStateOf(false) }
    var numbers by remember { mutableStateOf(false) }
    var askBody by remember { mutableStateOf(false) }

    val d = data
    // New swing: start paused at address, in the angled 3D view.
    LaunchedEffect(d?.from, d?.iStart) {
        if (d != null) {
            playing = false
            idx = d.iStart
            cam.yaw = 0.6f * kotlin.math.sign(d.faceOnYaw); cam.zoom = 1f
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playing = false }
    // Paused: show exactly this frame.
    LaunchedEffect(d, idx, playing) {
        if (d != null && !playing) player.seekMs((d.fileUs[idx.coerceIn(0, d.n - 1)] + 500) / 1000)
    }
    // Playing: the video's clock moves the frame; in 3D only, a clock at the chosen speed does.
    LaunchedEffect(d, playing, stage, speed) {
        if (d == null || !playing) { player.pause(); return@LaunchedEffect }
        if (idx >= d.n - 1) idx = 0
        if (stage != Stage.THREE_D && player.ready) {
            player.seekMs((d.fileUs[idx] + 500) / 1000)
            player.play((speed / info.timeScale).toFloat())
            while (isActive) {
                withFrameNanos { }
                val us = player.positionMs * 1000
                val k = d.indexAtFile(us)
                if (k >= d.n - 1 || us > d.fileUs[d.n - 1]) { idx = d.n - 1; playing = false; break }
                if (k >= idx || idx - k > 30) idx = k
            }
        } else {
            player.pause()
            var tReal = d.realUs[idx].toDouble()
            var last = withFrameNanos { it }
            while (isActive) {
                val now = withFrameNanos { it }
                tReal += (now - last) / 1000.0 * speed
                last = now
                if (tReal >= d.realUs[d.n - 1]) { idx = d.n - 1; playing = false; break }
                idx = d.indexAtReal(tReal.toLong())
            }
        }
    }
    fun jump(k: Int) { playing = false; if (d != null) idx = k.coerceIn(0, d.n - 1) }

    val decision = swing?.let { vm.decisions[it] }
    val club = (decision as? Decision.Saved)?.club ?: vm.club

    Column(modifier.fillMaxSize().background(Pal.bg)) {
        // Header.
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${club.label} · Swing ${vm.selectedSwing + 1} of ${vm.swings.size}",
                    color = Pal.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val fps = swing?.let { ClubTrack.fps(info.realTimesUs, it.start, it.end) } ?: 0.0
                val status = when (decision) {
                    is Decision.Saved -> if (decision.reference != null) "Saved, reference swing" else "Saved"
                    Decision.Discarded -> "Discarded"
                    Decision.Undecided -> "Not saved yet"
                    is Decision.Failed -> "Problem saving"
                    else -> "Preparing..."
                }
                Text(String.format(Locale.US, "%.0f fps · %s", fps, status), color = Pal.muted, fontSize = 12.sp, maxLines = 1)
            }
            RoundIcon(GlyphKind.LEFT, "Previous swing", enabled = vm.selectedSwing > 0) { vm.selectSwing(vm.selectedSwing - 1) }
            RoundIcon(GlyphKind.RIGHT, "Next swing", enabled = vm.selectedSwing < vm.swings.size - 1) { vm.selectSwing(vm.selectedSwing + 1) }
            Spacer(Modifier.width(4.dp))
            SavePill(decision) { keep = true }
            Box {
                RoundIcon(GlyphKind.MORE, "More") { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("All numbers") }, onClick = { menu = false; numbers = true })
                    DropdownMenuItem(text = { Text("Your body (height, weight)") }, onClick = { menu = false; askBody = true })
                    DropdownMenuItem(text = { Text("Whole clip and tools") }, onClick = {
                        menu = false; playing = false
                        if (d != null) vm.seekTo(d.from + idx)
                        onTools()
                    })
                    DropdownMenuItem(text = { Text("Import video") }, onClick = { menu = false; playing = false; onImport() })
                    DropdownMenuItem(text = { Text("Record") }, onClick = { menu = false; playing = false; onCamera() })
                }
            }
        }

        // Stage: film, 3D, or both.
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(18.dp)).background(Color.Black)) {
            if (d == null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Pal.accent)
                    Text("Preparing the swing...", color = Pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                }
            } else {
                val video: @Composable (Boolean, Modifier) -> Unit = { cover, m ->
                    VideoPane(player, d, idx, cover, showTrace, live, showPlane, showBody, onTap = { playing = !playing }, modifier = m)
                }
                val threeD: @Composable (Modifier) -> Unit = { m ->
                    Box(m) {
                        Review3D(
                            d, idx, cam, showTrace, live, showPlane, onTurn = { turned = true },
                            onReset = { cam.yaw = 0.6f * kotlin.math.sign(d.faceOnYaw); cam.zoom = 1f },
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (!turned) Glass(Modifier.align(Alignment.TopCenter).padding(top = 52.dp)) {
                            Text("Drag to turn", color = Pal.soft, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                        }
                        Column(Modifier.align(Alignment.BottomEnd).padding(8.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (abs(sin(cam.yaw)) > 0.8f && d.clubOff != null) Glass {
                                Text("Club depth estimated", color = Pal.amber, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                            }
                            ViewChips(cam, d)
                        }
                        if (d.body == null) Text("3D not available for this swing", color = Pal.muted, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center))
                    }
                }
                when (stage) {
                    Stage.VIDEO -> video(false, Modifier.fillMaxSize())
                    Stage.SPLIT -> Row(Modifier.fillMaxSize()) {
                        video(true, Modifier.weight(1f).fillMaxHeight())
                        Box(Modifier.width(1.dp).fillMaxHeight().background(Color(0x22FFFFFF)))
                        threeD(Modifier.weight(1f).fillMaxHeight())
                    }
                    Stage.THREE_D -> threeD(Modifier.fillMaxSize())
                }
                // Mode switch, top left.
                Segmented(Stage.entries.map { it.label }, stage.ordinal, Modifier.align(Alignment.TopStart).padding(8.dp)) { stage = Stage.entries[it] }
                // Tools, top right.
                Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToolButton(GlyphKind.TRACE, showTrace, "Club trace") { showTrace = !showTrace }
                    ToolButton(GlyphKind.LIVE, live, "Trace as it plays") { live = !live }
                    ToolButton(GlyphKind.PLANE, showPlane, "Swing plane") { showPlane = !showPlane }
                    ToolButton(GlyphKind.BODY, showBody, "Body lines") { showBody = !showBody }
                }
                // Phase, bottom left.
                PhasePill(d, idx, Modifier.align(Alignment.BottomStart).padding(8.dp))
                if (d.slow) Glass(Modifier.align(Alignment.TopCenter).padding(top = 52.dp)) {
                    Text("Low frame rate: club path is an estimate", color = Pal.amber, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                }
            }
        }

        if (d != null) {
            // Key moments.
            Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Address" to d.iStart, "Top" to d.iTop, "Impact" to d.iImpact, "Finish" to d.iFinish).forEach { (name, k) ->
                    val on = idx == k
                    Row(
                        Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) Pal.panel2 else Pal.panel)
                            .border(1.dp, if (on) Pal.accent.copy(alpha = 0.7f) else Pal.line, RoundedCornerShape(12.dp))
                            .clickable { jump(k) },
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (name == "Impact") Color.White else d.phaseColor(k)))
                        Text(name, color = if (on) Pal.text else Pal.soft, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
            Timeline(d, idx, list, Modifier.padding(horizontal = 10.dp)) { k -> playing = false; idx = k }
            // Transport.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Pal.panel)) {
                    SPEEDS.forEach { (v, label) ->
                        val on = speed == v
                        Text(
                            label, color = if (on) Pal.onAccent else Pal.soft, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Pal.accent else Color.Transparent)
                                .clickable { speed = v }.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                RoundIcon(GlyphKind.LEFT, "Back one frame", size = 42) { jump(idx - 1) }
                Box(
                    Modifier.padding(horizontal = 6.dp).size(54.dp).clip(CircleShape).background(Color.White).clickable { playing = !playing }
                        .semantics { contentDescription = if (playing) "Pause" else "Play" },
                    contentAlignment = Alignment.Center,
                ) { Glyph(if (playing) GlyphKind.PAUSE else GlyphKind.PLAY, Color(0xFF0B0F0D), 26.dp) }
                RoundIcon(GlyphKind.RIGHT, "Forward one frame", size = 42) { jump(idx + 1) }
            }
            MetricCards(d, list, club, vm, Modifier.padding(top = 10.dp, bottom = 10.dp)) { k, plane ->
                if (plane) showPlane = true
                jump(k)
            }
        }
    }

    if (keep && swing != null) KeepDialog(vm, onClose = { keep = false })
    if (numbers) {
        Dialog(onDismissRequest = { numbers = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = Pal.bg) {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("All numbers", color = Pal.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { numbers = false }) { Text("Close") }
                    }
                    MeasurementsPanel(swing, list, club, vm.referenceSet, Modifier.weight(1f).fillMaxWidth(), topPad = 8)
                }
            }
        }
    }
    if (askBody) {
        BodyDialog(profile, onDone = { p ->
            askBody = false
            if (p != null) { BodyProfileStore.save(context, p); profile = p }
        })
    }
}

/** The video, fitted ([cover] false) or filling its pane and cropped ([cover] true), with the overlay. */
@Composable
private fun VideoPane(
    player: SwingPlayer, d: ReviewData, idx: Int, cover: Boolean,
    showTrace: Boolean, live: Boolean, showPlane: Boolean, showBody: Boolean,
    onTap: () -> Unit, modifier: Modifier,
) {
    BoxWithConstraints(modifier.clipToBounds().pointerInput(Unit) { detectTapGestures { onTap() } }, contentAlignment = Alignment.Center) {
        val a = d.aspect
        val wide = maxWidth / maxHeight > a
        val (vw, vh) = if (cover == wide) maxWidth to maxWidth / a else maxHeight * a to maxHeight
        Box(Modifier.requiredSize(vw, vh)) {
            PlayerSurface(player, Modifier.fillMaxSize())
            VideoOverlay(d, idx, showTrace, live, showPlane, showBody, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun Glass(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(50)).background(Pal.glass).border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(50))) { content() }
}

@Composable
private fun Segmented(labels: List<String>, selected: Int, modifier: Modifier, onPick: (Int) -> Unit) {
    Row(modifier.clip(RoundedCornerShape(50)).background(Pal.glass).border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(50)).padding(3.dp)) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            Text(
                l, color = if (on) Pal.onAccent else Pal.soft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Pal.accent else Color.Transparent)
                    .clickable { onPick(i) }.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun ToolButton(kind: GlyphKind, on: Boolean, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(if (on) Pal.accent.copy(alpha = 0.22f) else Pal.glass)
            .border(1.dp, if (on) Pal.accent.copy(alpha = 0.75f) else Color(0x1FFFFFFF), CircleShape)
            .clickable(onClickLabel = label) { onClick() }
            .semantics { contentDescription = label; selected = on },
        contentAlignment = Alignment.Center,
    ) { Glyph(kind, if (on) Pal.accent else Pal.soft, 18.dp) }
}

@Composable
private fun RoundIcon(kind: GlyphKind, desc: String, enabled: Boolean = true, size: Int = 36, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).clickable(enabled = enabled) { onClick() }.semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { Glyph(kind, if (enabled) Pal.text else Pal.muted.copy(alpha = 0.4f), 22.dp) }
}

@Composable
private fun SavePill(decision: Decision?, onClick: () -> Unit) {
    val (label, bg, fg) = when (decision) {
        Decision.Undecided -> Triple("Save", Pal.accent, Pal.onAccent)
        is Decision.Saved -> Triple("Saved", Color(0x2235D07F), Pal.green)
        Decision.Discarded -> Triple("Discarded", Pal.panel2, Pal.muted)
        is Decision.Failed -> Triple("Problem", Color(0x33FF4D4D), Pal.red)
        else -> Triple("...", Pal.panel2, Pal.muted)
    }
    Text(
        label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).clickable { onClick() }.padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

@Composable
private fun ViewChips(cam: View3D, d: ReviewData) {
    val angle = 0.6f * kotlin.math.sign(d.faceOnYaw)
    val views = listOf("DTL" to 0f, "Angle" to angle, "Face-on" to d.faceOnYaw)
    Row(Modifier.clip(RoundedCornerShape(50)).background(Pal.glass).border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(50)).padding(3.dp)) {
        views.forEach { (l, y) ->
            val diff = ((cam.yaw - y) % (2 * PI.toFloat()) + 3 * PI.toFloat()) % (2 * PI.toFloat()) - PI.toFloat()
            val on = abs(diff) < 0.05f
            Text(
                l, color = if (on) Pal.onAccent else Pal.soft, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) Pal.accent else Color.Transparent)
                    .clickable { cam.yaw = y; cam.zoom = 1f }.padding(horizontal = 9.dp, vertical = 5.dp),
            )
        }
    }
}

private fun phaseName(d: ReviewData, k: Int): String {
    fun near(e: Int) = abs(d.realUs[k] - d.realUs[e]) <= 6_000
    return when {
        near(d.iStart) -> "Address"
        near(d.iTop) -> "Top"
        near(d.iImpact) -> "Impact"
        near(d.iFinish) -> "Finish"
        k < d.iStart -> "Address"
        k < d.iTop -> "Backswing"
        k < d.iImpact -> "Downswing"
        k < d.iFinish -> "Follow-through"
        else -> "Finish"
    }
}

@Composable
private fun PhasePill(d: ReviewData, idx: Int, modifier: Modifier) {
    Glass(modifier) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(d.phaseColor(idx)))
            Text(phaseName(d, idx), color = Pal.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 7.dp))
            Text(String.format(Locale.US, "  %+.2f s", d.secs(d.iStart, idx)), color = Pal.muted, fontSize = 12.sp)
        }
    }
}

/** Timeline over the swing window: swing band, the four moments, tempo labels and the thumb. */
@Composable
private fun Timeline(d: ReviewData, idx: Int, list: List<Measurement>?, modifier: Modifier, onSeek: (Int) -> Unit) {
    val back = list?.firstOrNull { it.key == "backswingS" }?.value ?: d.secs(d.iStart, d.iTop)
    val down = list?.firstOrNull { it.key == "downswingS" }?.value ?: d.secs(d.iTop, d.iImpact)
    val ratio = list?.firstOrNull { it.key == "tempoRatio" }?.value ?: (back / down)
    val events = listOf(d.iStart, d.iTop, d.iImpact, d.iFinish)
    Column(modifier.fillMaxWidth().padding(top = 6.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(50.dp)
                .pointerInput(d) { detectTapGestures { onSeek(seekIndex(d, events, it.x, size.width.toFloat(), 14.dp.toPx())) } }
                .pointerInput(d) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        onSeek(seekIndex(d, events, change.position.x, size.width.toFloat(), 14.dp.toPx()))
                    }
                },
        ) {
            val pad = 14.dp.toPx()
            val span = (d.realUs[d.n - 1] - d.realUs[0]).coerceAtLeast(1).toFloat()
            fun x(k: Int) = pad + (d.realUs[k] - d.realUs[0]) / span * (size.width - 2 * pad)
            val railY = 34.dp.toPx()
            val th = 4.dp.toPx()
            drawRoundRect(Pal.rail, Offset(pad, railY - th / 2), Size(size.width - 2 * pad, th), CornerRadius(th / 2))
            val x0 = x(d.iStart); val x1 = x(d.iFinish)
            if (x1 > x0) {
                val topAt = ((x(d.iTop) - x0) / (x1 - x0)).coerceIn(0.01f, 0.99f)
                drawRoundRect(
                    Brush.horizontalGradient(0f to Pal.green, topAt to Pal.orange, 1f to Pal.red, startX = x0, endX = x1),
                    Offset(x0, railY - th / 2), Size(x1 - x0, th), CornerRadius(th / 2),
                )
            }
            events.forEach { k -> drawLine(Color.White.copy(alpha = 0.55f), Offset(x(k), railY - 7.dp.toPx()), Offset(x(k), railY + 7.dp.toPx()), 1.5.dp.toPx(), cap = StrokeCap.Round) }
            val paint = android.graphics.Paint().apply {
                textSize = 11.sp.toPx(); isAntiAlias = true; isFakeBoldText = true; textAlign = android.graphics.Paint.Align.CENTER
            }
            val ty = 16.dp.toPx()
            val c = drawContext.canvas.nativeCanvas
            paint.color = Pal.green.toArgb()
            c.drawText(String.format(Locale.US, "%.2f s", back), (x(d.iStart) + x(d.iTop)) / 2, ty, paint)
            paint.color = Pal.orange.toArgb()
            val downX = ((x(d.iTop) + x(d.iImpact)) / 2).coerceAtLeast(x(d.iTop) + 6.dp.toPx())
            c.drawText(String.format(Locale.US, "%.2f s", down), downX + 10.dp.toPx(), ty, paint)
            paint.color = Pal.muted.toArgb(); paint.textAlign = android.graphics.Paint.Align.LEFT
            c.drawText(String.format(Locale.US, "%.1f : 1", ratio), (x(d.iFinish) + 8.dp.toPx()).coerceAtMost(size.width - 44.dp.toPx()), ty, paint)
            val tx = x(idx)
            drawCircle(Color.Black.copy(alpha = 0.35f), 9.dp.toPx(), Offset(tx, railY + 1.dp.toPx()))
            drawCircle(Color.White, 8.dp.toPx(), Offset(tx, railY))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
            Text(String.format(Locale.US, "%.2f s", d.secs(0, idx)), color = Pal.soft, fontSize = 11.sp)
            Text("Frame ${idx + 1} of ${d.n}", color = Pal.muted, fontSize = 11.sp, modifier = Modifier.weight(1f).padding(horizontal = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(String.format(Locale.US, "%.2f s", d.secs(0, d.n - 1)), color = Pal.muted, fontSize = 11.sp)
        }
    }
}

/** Frame under [x] on the timeline, snapping to a key moment within 30 ms. */
private fun seekIndex(d: ReviewData, events: List<Int>, x: Float, width: Float, pad: Float): Int {
    val f = ((x - pad) / (width - 2 * pad)).coerceIn(0f, 1f)
    val t = d.realUs[0] + ((d.realUs[d.n - 1] - d.realUs[0]) * f).toLong()
    events.firstOrNull { abs(d.realUs[it] - t) <= 30_000 }?.let { return it }
    return d.indexAtReal(t)
}

private class Card(val key: String, val title: String, val jumpTo: (ReviewData) -> Int, val plane: Boolean = false)

private val CARDS = listOf(
    Card("tempoRatio", "Tempo", { it.iStart }),
    Card("backswingS", "Backswing", { it.iTop }),
    Card("downswingS", "Downswing", { it.iImpact }),
    Card("clubPath", "Club path", { it.iImpact }),
    Card("clubPlaneAngle", "Shaft plane", { it.iStart }, plane = true),
    Card("overTheTop", "Over the top", { d -> handsAtHipComingDown(d) }, plane = true),
    Card("spineTiltAddress", "Spine tilt", { it.iStart }),
    Card("earlyExtension", "Hips toward ball", { it.iImpact }),
)

private fun handsAtHipComingDown(d: ReviewData): Int {
    for (k in d.iTop..d.iImpact) {
        val p = d.poses[k] ?: continue
        if (hands2D(p).y >= (p.y[23] + p.y[24]) / 2) return k
    }
    return (d.iTop + d.iImpact) / 2
}

private fun valueText(m: Measurement): Pair<String, String> = when (m.key) {
    "tempoRatio" -> String.format(Locale.US, "%.1f", m.value) to ":1"
    "clubPath" -> String.format(Locale.US, "%.1f°", abs(m.value)) to if (m.value >= 0) "in-out" else "out-in"
    else -> when (m.unit) {
        "s" -> String.format(Locale.US, "%.2f", m.value) to "s"
        "deg" -> String.format(Locale.US, "%.0f°", m.value) to ""
        else -> String.format(Locale.US, "%.0f", m.value) to m.unit
    }
}

@Composable
private fun MetricCards(d: ReviewData, list: List<Measurement>?, club: Club, vm: ScrubberViewModel, modifier: Modifier, onJump: (Int, Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (list == null) {
            Text("Measuring...", color = Pal.muted, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
        }
        list?.let { ms ->
            CARDS.forEach { card ->
                val m = ms.firstOrNull { it.key == card.key } ?: return@forEach
                val range = ProRanges.forKey(m.key, club) ?: vm.referenceSet?.range(club, m.key)
                MetricCard(card.title, m, range) { onJump(card.jumpTo(d).coerceIn(0, d.n - 1), card.plane) }
            }
        }
    }
}

@Composable
private fun MetricCard(title: String, m: Measurement, range: ProRange?, onClick: () -> Unit) {
    val (value, unit) = valueText(m)
    val dp = if (m.unit == "s") 100.0 else 10.0
    val shown = Math.round(m.value * dp) / dp
    val (status, statusColor) = when {
        m.confidence == Confidence.LOW -> "Low confidence" to Pal.amber
        range == null -> "Your number" to Pal.muted
        shown < range.low -> "Below pro range" to Pal.amber
        shown > range.high -> "Above pro range" to Pal.amber
        else -> "In pro range" to Pal.green
    }
    Column(
        Modifier.width(150.dp).clip(RoundedCornerShape(16.dp)).background(Pal.panel).border(1.dp, Pal.line, RoundedCornerShape(16.dp))
            .clickable { onClick() }.padding(12.dp),
    ) {
        Text(title, color = Pal.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 2.dp)) {
            Text(value, color = Pal.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (unit.isNotEmpty()) Text(" $unit", color = Pal.soft, fontSize = 12.sp, modifier = Modifier.padding(bottom = 3.dp))
        }
        if (range != null) {
            val (lo, hi) = when (m.key) {
                "tempoRatio" -> 1.5 to 4.5
                "backswingS" -> 0.5 to 1.0
                "downswingS" -> 0.15 to 0.45
                else -> (range.low - (range.high - range.low)) to (range.high + (range.high - range.low))
            }
            Canvas(Modifier.fillMaxWidth().height(12.dp).padding(vertical = 3.dp)) {
                fun x(v: Double) = (((v - lo) / (hi - lo)).coerceIn(0.0, 1.0) * size.width).toFloat()
                val r = size.height / 2
                drawRoundRect(Pal.rail, Offset.Zero, size, CornerRadius(r))
                drawRoundRect(Pal.green.copy(alpha = 0.45f), Offset(x(range.low), 0f), Size(x(range.high) - x(range.low), size.height), CornerRadius(r))
                drawCircle(Color.White, size.height * 0.85f, Offset(x(m.value), r))
            }
        } else {
            Spacer(Modifier.height(12.dp))
        }
        Text(status, color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        val foot = range?.let {
            fun f(v: Double) = if (m.unit == "s") String.format(Locale.US, "%.2f", v) else String.format(Locale.US, "%.1f", v)
            "Pros ${f(it.low)} to ${f(it.high)}" + if (it.short.isNotEmpty()) " · ${it.short}" else ""
        } ?: "No pro range yet"
        Text(foot, color = Pal.muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Keep this swing (brief item 6): pick the club, then Save or Discard. Discarded swings are deleted. */
@Composable
private fun KeepDialog(vm: ScrubberViewModel, onClose: () -> Unit) {
    val swing = vm.swings.getOrNull(vm.selectedSwing) ?: return
    var askRef by remember { mutableStateOf(false) }
    val d = vm.decisions[swing]
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Pal.panel,
        title = { Text(if (d == Decision.Undecided) "Keep this swing?" else "This swing", color = Pal.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (d) {
                    Decision.Undecided -> {
                        Text("Club", color = Pal.muted, fontSize = 12.sp)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Club.entries.forEach { c -> FilterChip(selected = vm.club == c, onClick = { vm.club = c }, label = { Text(c.label) }) }
                        }
                        Text("Save keeps the trimmed clip and the tracking on this phone. Discard deletes them.", color = Pal.muted, fontSize = 12.sp)
                        TextButton(onClick = { askRef = true }) { Text("Save as reference (a strong player I filmed)...") }
                        val others = vm.swings.count { vm.decisions[it] == Decision.Undecided }
                        if (others > 1) TextButton(onClick = { vm.discardAllRest(); onClose() }) { Text("Discard all the rest ($others)") }
                    }
                    is Decision.Saved -> Text(
                        "Saved as ${d.club.label}" + (if (d.reference != null) ", reference swing" else "") + ". Saved swings: ${vm.savedCount}",
                        color = Pal.text,
                    )
                    Decision.Discarded -> Text("Discarded. Its files are deleted.", color = Pal.text)
                    is Decision.Failed -> Text("Problem: ${d.message}", color = Pal.red)
                    else -> Text("Preparing this swing...", color = Pal.text)
                }
            }
        },
        confirmButton = {
            if (d == Decision.Undecided) Button(onClick = { vm.saveSelected(); onClose() }) { Text("Save") }
            else Button(onClick = onClose) { Text("OK") }
        },
        dismissButton = {
            if (d == Decision.Undecided) OutlinedButton(onClick = { vm.discardSelected(); onClose() }) { Text("Discard") }
        },
    )
    if (askRef) ReferenceDialog(vm.club, vm.lastReference, onDismiss = { askRef = false }) { ref ->
        askRef = false
        vm.saveSelected(ref)
        onClose()
    }
}
