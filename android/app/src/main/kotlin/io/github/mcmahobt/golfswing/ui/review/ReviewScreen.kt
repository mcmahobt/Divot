package io.github.mcmahobt.golfswing.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import io.github.mcmahobt.golfswing.storage.Club
import io.github.mcmahobt.golfswing.swing.Confidence
import io.github.mcmahobt.golfswing.swing.Finding
import io.github.mcmahobt.golfswing.swing.FindingMoment
import io.github.mcmahobt.golfswing.swing.FindingStatus
import io.github.mcmahobt.golfswing.swing.Findings
import io.github.mcmahobt.golfswing.swing.MeasureMarks
import io.github.mcmahobt.golfswing.swing.Measurement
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
import kotlin.math.abs

private val SPEEDS = listOf(0.125f to "⅛×", 0.25f to "¼×", 0.5f to "½×", 1f to "1×")

/**
 * Swing review: the film with the clubhead trace up front, a play bar, and the findings as cards
 * below. Tapping a card jumps the film to where that number was measured, draws it on the film,
 * and opens its recommendation under the card (findings mockup v2, approved 2026-12-30).
 * Everything else sits behind the menu. (The 3D view and Split were taken out on 2026-12-30; the
 * raw 3D is still under "Whole clip and tools".)
 */
@Composable
fun ReviewScreen(
    vm: ScrubberViewModel,
    info: VideoInfo,
    done: TrackingState.Done,
    onImport: () -> Unit,
    onCamera: () -> Unit,
    onTools: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val swing = vm.swings.getOrNull(vm.selectedSwing)
    val list = swing?.let { vm.measurements[it] }
    val marks = swing?.let { vm.marks[it] }
    val data by produceState<ReviewData?>(null, done, swing, list) {
        value = null
        value = if (swing == null) null else withContext(Dispatchers.Default) {
            runCatching { ReviewData.build(info, done.result.poses, swing, list) }
                .onFailure { android.util.Log.e("SwingTiming", "Review data failed", it) }.getOrNull()
        }
    }
    // The swing's own trimmed copy (the opened clip until that is written).
    val dir = swing?.let { vm.swingDir(it) }
    val film = remember(info.uri, swing, dir) { FilmSource.pick(context, info.uri, dir) }
    // If Android's media service crashes, a new player is made (a few times at most).
    var restarts by remember(film.uri) { mutableIntStateOf(0) }
    val player = remember(film.uri, restarts) { SwingPlayer(context, film.uri) }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, player.failed) {
        if (player.failed && player.serverDied && restarts < 3) {
            kotlinx.coroutines.delay(700)
            android.util.Log.i("SwingTiming", "Player restarted after the media service stopped")
            restarts++
        }
    }
    val filmNote = when {
        !player.failed -> null
        player.serverDied && restarts < 3 -> "Restarting the video player..."
        player.serverDied -> "The phone's video player keeps stopping. Tracking shown without the film."
        else -> "Video file not found. Tracking shown without the film."
    }

    var idx by remember(swing) { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(0.25f) }
    var showTrace by remember { mutableStateOf(true) }
    var live by remember { mutableStateOf(false) }
    var showPlane by remember { mutableStateOf(true) }
    var showBody by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    var keep by remember { mutableStateOf(false) }
    var numbers by remember { mutableStateOf(false) }

    val d = data
    // New swing: start paused at address.
    LaunchedEffect(d?.from, d?.iStart) {
        if (d != null) {
            playing = false
            idx = d.iStart
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playing = false }
    // Paused: show exactly this frame.
    LaunchedEffect(d, idx, playing, player) {
        if (d != null && !playing) player.seekMs(film.ms(d.fileUs[idx.coerceIn(0, d.n - 1)]))
    }
    // Playing: the video's clock moves the frame; if the film will not play, a clock at the
    // chosen speed moves the overlay instead.
    LaunchedEffect(d, playing, speed, player, player.ready) {
        if (d == null || !playing) { player.pause(); return@LaunchedEffect }
        if (idx >= d.n - 1) idx = 0
        if (player.ready) {
            player.seekMs(film.ms(d.fileUs[idx]))
            player.play((speed / info.timeScale).toFloat())
            while (isActive) {
                withFrameNanos { }
                val us = film.fileUs(player.positionMs)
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
    val findings = remember(list, club, vm.referenceSet) { list?.let { Findings.build(it, club, vm.referenceSet) } }
    var sel by remember(swing) { mutableStateOf<String?>(null) }
    val selected = findings?.firstOrNull { it.key == sel }
    fun momentIndex(f: Finding): Int {
        val dd = d ?: return 0
        fun win(i: Int?) = i?.let { (it - dd.from).coerceIn(0, dd.n - 1) }
        return when (f.moment) {
            FindingMoment.CLUB_START -> dd.iStart
            FindingMoment.ADDRESS -> win(marks?.address) ?: dd.iStart
            FindingMoment.TOP -> dd.iTop
            FindingMoment.GOING_BACK -> win(marks?.up) ?: ((dd.iStart + dd.iTop) / 2)
            FindingMoment.COMING_DOWN -> win(marks?.dn) ?: ((dd.iTop + dd.iImpact) / 2)
            FindingMoment.IMPACT -> dd.iImpact
        }
    }
    // Lead with the biggest issue: open it once per swing, when the numbers arrive.
    var autoPicked by remember(swing) { mutableStateOf(false) }
    LaunchedEffect(d?.from, findings) {
        if (d == null || findings == null || autoPicked) return@LaunchedEffect
        autoPicked = true
        findings.firstOrNull { it.rank == 1 }?.let { sel = it.key; jump(momentIndex(it)) }
    }

    Column(modifier.fillMaxSize().background(Pal.bg)) {
        // Header.
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(GlyphKind.BACK, "Back to the swings found", size = 40) { playing = false; onBack() }
            Column(Modifier.weight(1f).padding(start = 2.dp)) {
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

        // Stage: the film.
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp).clip(RoundedCornerShape(18.dp)).background(Color.Black)) {
            if (d == null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Pal.accent)
                    Text("Preparing the swing...", color = Pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                }
            } else {
                VideoPane(player, filmNote, d, idx, showTrace, live, showPlane, showBody, selected, marks, onTap = { playing = !playing }, modifier = Modifier.fillMaxSize())
                // Tools, top right.
                Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToolButton(GlyphKind.TRACE, showTrace, "Club trace") { showTrace = !showTrace }
                    ToolButton(GlyphKind.LIVE, live, "Trace as it plays") { live = !live }
                    ToolButton(GlyphKind.PLANE, showPlane, "Swing plane") { showPlane = !showPlane }
                    ToolButton(GlyphKind.BODY, showBody, "Body lines") { showBody = !showBody }
                }
                // Phase, bottom left.
                PhasePill(d, idx, Modifier.align(Alignment.BottomStart).padding(8.dp))
                Column(Modifier.align(Alignment.TopStart).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (selected != null) Glass {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(findingColor(selected)))
                            Text(selected.title, color = findingColor(selected), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                    if (d.clubWrong) Glass {
                        Text("Club tracking looked wrong on this swing: trace hidden, club numbers not judged", color = Pal.amber, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                    }
                    if (d.slow && !d.clubWrong) Glass {
                        Text("Low frame rate: club path is an estimate", color = Pal.amber, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                    }
                }
            }
        }

        if (d != null) {
            // Play bar: frame back, play, frame forward, timeline, speed.
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(GlyphKind.LEFT, "Back one frame", size = 36) { jump(idx - 1) }
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(Color.White).clickable { playing = !playing }
                        .semantics { contentDescription = if (playing) "Pause" else "Play" },
                    contentAlignment = Alignment.Center,
                ) { Glyph(if (playing) GlyphKind.PAUSE else GlyphKind.PLAY, Color(0xFF0B0F0D), 20.dp) }
                RoundIcon(GlyphKind.RIGHT, "Forward one frame", size = 36) { jump(idx + 1) }
                Timeline(d, idx, list, Modifier.weight(1f)) { k -> playing = false; idx = k }
                val label = SPEEDS.firstOrNull { it.first == speed }?.second ?: "¼×"
                Text(
                    label, color = Pal.soft, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Pal.panel)
                        .clickable { speed = SPEEDS[(SPEEDS.indexOfFirst { it.first == speed } + 1) % SPEEDS.size].first }
                        .semantics { contentDescription = "Speed $label, tap to change" }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
            // Findings: a card per number; the tapped one is drawn on the film and opens below.
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("FINDINGS", color = Pal.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
                if (findings != null) {
                    val work = findings.any { it.status == FindingStatus.WORK_ON }
                    Text(
                        Findings.summary(findings), color = if (work) Pal.amber else if (findings.any { it.status == FindingStatus.MATCHES }) Color(0xFF6EE3A4) else Pal.soft,
                        fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                } else Spacer(Modifier.weight(1f))
                Text("All numbers", color = Pal.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { numbers = true }.padding(4.dp))
            }
            if (findings == null) {
                Text("Measuring...", color = Pal.muted, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp, bottom = 12.dp))
            } else {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    findings.forEach { f ->
                        FindingCard(f, f.key == sel) {
                            if (sel == f.key) sel = null
                            else { sel = f.key; jump(momentIndex(f)) }
                        }
                    }
                }
                if (selected != null) {
                    FindingPanel(selected, Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp).fillMaxWidth().height(236.dp))
                } else {
                    Spacer(Modifier.height(10.dp))
                }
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
}

/**
 * The video in its pane, with the overlay and the tapped finding drawn on it. Starts zoomed to the
 * swing (body and clubhead path) so the drawings are readable; pinch or double-tap to zoom out.
 */
@Composable
private fun VideoPane(
    player: SwingPlayer, note: String?, d: ReviewData, idx: Int,
    showTrace: Boolean, live: Boolean, showPlane: Boolean, showBody: Boolean,
    finding: Finding?, marks: MeasureMarks?,
    onTap: () -> Unit, modifier: Modifier,
) {
    val box = remember(d) { d.swingBox() }
    var zoom by remember(d) { mutableFloatStateOf(-1f) } // -1 = zoomed to the swing
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val a = d.aspect
        val wide = maxWidth / maxHeight > a
        val (vw, vh) = if (!wide) maxWidth to maxWidth / a else maxHeight * a to maxHeight
        // Zoom that fits the swing box in the pane.
        val zSwing = minOf(maxWidth / (vw * box.width), maxHeight / (vh * box.height)).coerceIn(1f, 3f)
        val z = if (zoom < 0f) zSwing else zoom
        val f = if (zSwing > 1.001f) ((z - 1f) / (zSwing - 1f)).coerceIn(0f, 1f) else 0f
        val cx = 0.5f + (box.center.x - 0.5f) * f
        val cy = 0.5f + (box.center.y - 0.5f) * f
        val sw = vw * z; val sh = vh * z
        // Keep the pane covered where the zoomed picture is bigger than it.
        val maxDx = ((sw - maxWidth) / 2).coerceAtLeast(0.dp)
        val maxDy = ((sh - maxHeight) / 2).coerceAtLeast(0.dp)
        val dx = (sw * (0.5f - cx)).coerceIn(-maxDx, maxDx)
        val dy = (sh * (0.5f - cy)).coerceIn(-maxDy, maxDy)
        val density = LocalDensity.current
        val view = with(density) {
            val left = (sw - maxWidth) / 2 - dx
            val top = (sh - maxHeight) / 2 - dy
            Rect(left.toPx(), top.toPx(), (left + maxWidth).toPx(), (top + maxHeight).toPx())
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(d) { detectTapGestures(onTap = { onTap() }, onDoubleTap = { zoom = if (z > 1.05f) 1f else -1f }) }
                .pointerInput(d, zSwing) { detectTransformGestures { _, _, g, _ -> zoom = ((if (zoom < 0f) zSwing else zoom) * g).coerceIn(1f, zSwing * 1.5f) } },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.requiredSize(sw, sh).offset(dx, dy)) {
                PlayerSurface(player, Modifier.fillMaxSize())
                VideoOverlay(d, idx, showTrace && finding == null, live, showPlane && finding == null, showBody, Modifier.fillMaxSize())
                if (finding != null) FindingOverlay(d, finding, marks, view, Modifier.fillMaxSize())
            }
        }
        if (note != null) {
            Text(
                note, color = Pal.soft, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
                    .clip(RoundedCornerShape(8.dp)).background(Pal.glass).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun Glass(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(50)).background(Pal.glass).border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(50))) { content() }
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
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(44.dp)
                .pointerInput(d) { detectTapGestures { onSeek(seekIndex(d, events, it.x, size.width.toFloat(), 10.dp.toPx())) } }
                .pointerInput(d) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        onSeek(seekIndex(d, events, change.position.x, size.width.toFloat(), 10.dp.toPx()))
                    }
                },
        ) {
            val pad = 10.dp.toPx()
            val span = (d.realUs[d.n - 1] - d.realUs[0]).coerceAtLeast(1).toFloat()
            fun x(k: Int) = pad + (d.realUs[k] - d.realUs[0]) / span * (size.width - 2 * pad)
            val railY = 30.dp.toPx()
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
            val ty = 13.dp.toPx()
            val c = drawContext.canvas.nativeCanvas
            paint.color = Pal.green.toArgb()
            c.drawText(String.format(Locale.US, "%.2f s", back), (x(d.iStart) + x(d.iTop)) / 2, ty, paint)
            paint.color = Pal.orange.toArgb()
            val downX = ((x(d.iTop) + x(d.iImpact)) / 2).coerceAtLeast(x(d.iTop) + 6.dp.toPx())
            c.drawText(String.format(Locale.US, "%.2f s", down), downX + 10.dp.toPx(), ty, paint)
            paint.color = Pal.muted.toArgb(); paint.textAlign = android.graphics.Paint.Align.LEFT
            c.drawText(String.format(Locale.US, "%.1f : 1", ratio), (x(d.iFinish) + 6.dp.toPx()).coerceAtMost(size.width - 40.dp.toPx()), ty, paint)
            val tx = x(idx)
            drawCircle(Color.Black.copy(alpha = 0.35f), 9.dp.toPx(), Offset(tx, railY + 1.dp.toPx()))
            drawCircle(Color.White, 8.dp.toPx(), Offset(tx, railY))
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
