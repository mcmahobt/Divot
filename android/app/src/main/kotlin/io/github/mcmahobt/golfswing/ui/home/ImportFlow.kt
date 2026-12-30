package io.github.mcmahobt.golfswing.ui.home

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mcmahobt.golfswing.pose.BodyProfileStore
import io.github.mcmahobt.golfswing.pose.PoseModel
import io.github.mcmahobt.golfswing.pose.ScanProgress
import io.github.mcmahobt.golfswing.pose.ScanRun
import io.github.mcmahobt.golfswing.storage.Club
import io.github.mcmahobt.golfswing.storage.SavedSummary
import io.github.mcmahobt.golfswing.swing.Confidence
import io.github.mcmahobt.golfswing.swing.Measurement
import io.github.mcmahobt.golfswing.swing.ProRanges
import io.github.mcmahobt.golfswing.swing.Swing
import io.github.mcmahobt.golfswing.ui.BodyDialog
import io.github.mcmahobt.golfswing.ui.Decision
import io.github.mcmahobt.golfswing.ui.Page
import io.github.mcmahobt.golfswing.ui.ScreenState
import io.github.mcmahobt.golfswing.ui.ScrubberViewModel
import io.github.mcmahobt.golfswing.ui.TrackingState
import io.github.mcmahobt.golfswing.ui.review.Glyph
import io.github.mcmahobt.golfswing.ui.review.GlyphKind
import io.github.mcmahobt.golfswing.ui.review.Pal
import io.github.mcmahobt.golfswing.ui.review.ReviewData
import io.github.mcmahobt.golfswing.video.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// The import flow (mockup v1, approved 2026-12-30): Home, clip check, finding swings, swings found.

// ---------------------------------------------------------------- Home

@Composable
fun HomeScreen(vm: ScrubberViewModel, onImport: () -> Unit, onRecord: () -> Unit, onTools: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var askBody by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().background(Pal.bg).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF1B2A1D), Color(0xFF0F1611))))
                    .border(1.dp, Pal.accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) { TraceArt(Modifier.size(22.dp)) }
            Text(
                "Golf Swing Analyzer", color = Pal.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(start = 10.dp),
            )
            Box {
                IconButton(Ico.GEAR, "Settings") { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    PoseModel.entries.forEach { m ->
                        DropdownMenuItem(
                            text = { Text("Body tracking: ${m.label}" + if (m == PoseModel.FULL) " (faster)" else " (slower)") },
                            trailingIcon = { if (vm.poseModel == m) Ico(Ico.CHECK, Pal.accent, 18.dp) },
                            onClick = { menu = false; vm.poseModel = m },
                        )
                    }
                    DropdownMenuItem(text = { Text("Your body (height, weight)") }, onClick = { menu = false; askBody = true })
                    DropdownMenuItem(
                        text = { Text("Frame-by-frame tools") },
                        enabled = vm.state is ScreenState.Loaded,
                        onClick = { menu = false; onTools() },
                    )
                }
            }
        }

        Column(Modifier.padding(horizontal = 16.dp)) {
            CurrentClip(vm)

            // Import: the main action.
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFFB9EE76), Pal.accent, Color(0xFF86C544)), Offset.Zero, Offset(900f, 700f)))
                    .clickable(onClickLabel = "Import a swing video") { onImport() }
                    .padding(start = 18.dp, end = 16.dp, top = 18.dp, bottom = 16.dp),
            ) {
                TraceArt(Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-6).dp).size(130.dp).alpha(0.3f), mono = Pal.onAccent)
                Column {
                    Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x1F0C1208)), contentAlignment = Alignment.Center) {
                        Ico(Ico.FILM, Pal.onAccent, 24.dp)
                    }
                    Spacer(Modifier.height(26.dp))
                    Text("Import a swing video", color = Pal.onAccent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Pick a clip from your gallery. The app finds every swing in it.",
                        color = Pal.onAccent.copy(alpha = 0.78f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 4.dp, end = 56.dp),
                    )
                }
                Box(Modifier.align(Alignment.BottomEnd).size(42.dp).clip(CircleShape).background(Pal.onAccent), contentAlignment = Alignment.Center) {
                    Ico(Ico.ARROW, Pal.accent, 20.dp)
                }
            }

            // Record hands-free.
            Row(
                Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Pal.panel)
                    .border(1.dp, Pal.line, RoundedCornerShape(20.dp)).clickable(onClickLabel = "Record hands-free") { onRecord() }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Pal.panel2), contentAlignment = Alignment.Center) {
                    Ico(Ico.CAMERA, Pal.soft, 22.dp)
                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(8.dp).clip(CircleShape).background(Pal.red))
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("Record hands-free", color = Pal.text, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                    Text("Phone on a stand. Each swing saves itself.", color = Pal.muted, fontSize = 12.5.sp)
                }
                Glyph(GlyphKind.RIGHT, Pal.muted.copy(alpha = 0.6f), 18.dp)
            }

            SectionLabel("For the best results")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tip(Ico.TARGET, "Down the line", "Behind you, on the target line")
                Tip(Ico.CLOCK, "Slow motion", "Not Super slow-mo")
                Tip(Ico.FRAME, "All in frame", "Whole body and the club")
            }

            SectionLabel(if (vm.saved.isEmpty()) "Saved swings" else "Saved swings (${vm.saved.size})")
            SavedList(vm.saved)
            Spacer(Modifier.height(24.dp))
        }
    }
    if (askBody) {
        BodyDialog(BodyProfileStore.load(context), onDone = { p ->
            askBody = false
            if (p != null) BodyProfileStore.save(context, p)
        })
    }
}

/** The clip that is open now, so going Home does not lose it. */
@Composable
private fun CurrentClip(vm: ScrubberViewModel) {
    val st = vm.state
    if (st is ScreenState.Empty) return
    val info = (st as? ScreenState.Loaded)?.info
    val t = vm.tracking
    val preparing = vm.swings.any { vm.decisions[it] == Decision.Preparing }
    val status = when {
        st is ScreenState.Loading -> "Reading the clip..."
        st is ScreenState.Error -> "Could not open it"
        t is TrackingState.Running -> "Finding swings, ${((t.scan?.fraction ?: 0f) * 97).roundToInt()}%"
        t is TrackingState.Done && preparing -> "Measuring..."
        t is TrackingState.Done -> {
            val n = vm.swings.size
            val savedN = vm.swings.count { vm.decisions[it] is Decision.Saved }
            (if (n == 1) "1 swing found" else "$n swings found") + if (savedN > 0) " · $savedN saved" else ""
        }
        else -> "Ready to find swings"
    }
    val toFound = t is TrackingState.Done && !preparing
    Row(
        Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Pal.panel2)
            .border(1.dp, Pal.accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .clickable { vm.page = if (toFound) Page.FOUND else Page.CLIP }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(Pal.accent))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text("Current clip" + (info?.let { " · " + clipTitle(it) } ?: ""), color = Pal.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, color = Pal.muted, fontSize = 12.sp)
        }
        Glyph(GlyphKind.RIGHT, Pal.soft, 18.dp)
    }
}

@Composable
private fun RowScope.Tip(icon: Ico, title: String, sub: String) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Pal.panel).border(1.dp, Pal.line, RoundedCornerShape(16.dp))
            .padding(start = 10.dp, end = 8.dp, top = 11.dp, bottom = 10.dp),
    ) {
        Ico(icon, Pal.accent, 22.dp)
        Text(title, color = Pal.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp), lineHeight = 15.sp)
        Text(sub, color = Pal.muted, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Saved swings grouped by the day they were filmed and the club. Opening one is not built yet. */
@Composable
private fun SavedList(saved: List<SavedSummary>) {
    if (saved.isEmpty()) {
        Text(
            "No saved swings yet. Swings you save show up here.", color = Pal.muted, fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Pal.panel)
                .border(1.dp, Pal.line, RoundedCornerShape(18.dp)).padding(16.dp),
        )
        return
    }
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    val groups = saved.groupBy { day.format(Date(it.filmedAtMs ?: it.savedAtMs)) to it.club }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        groups.entries.take(6).forEach { (key, list) ->
            val club = key.second
            val tempos = list.mapNotNull { it.tempo }
            val range = ProRanges.forKey("tempoRatio", club)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Pal.panel).border(1.dp, Pal.line, RoundedCornerShape(18.dp))
                    .padding(start = 10.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Thumb { TraceArt(Modifier.size(38.dp)) }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(club.label + if (list.all { it.reference }) " · reference" else "", color = Pal.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        shortDate(list.first().filmedAtMs ?: list.first().savedAtMs) + " · " + (if (list.size == 1) "1 swing" else "${list.size} swings"),
                        color = Pal.muted, fontSize = 12.sp,
                    )
                }
                if (tempos.isNotEmpty()) Column(horizontalAlignment = Alignment.End) {
                    Text(rangeText(tempos.min(), tempos.max(), "%.1f"), color = Pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("tempo", color = Pal.muted, fontSize = 11.sp)
                        val inside = range != null && tempos.all { Math.round(it * 10) / 10.0 in range.low..range.high }
                        if (inside) Pill("Pro range", Pal.green, Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
        Text("Opening a saved swing comes in a later update.", color = Pal.muted.copy(alpha = 0.8f), fontSize = 11.5.sp, modifier = Modifier.padding(start = 4.dp))
    }
}

// ---------------------------------------------------------------- Clip check and finding swings

@Composable
fun ClipScreen(vm: ScrubberViewModel, onImport: () -> Unit, modifier: Modifier = Modifier) {
    val st = vm.state
    val t = vm.tracking
    val preparing = vm.swings.any { vm.decisions[it] == Decision.Preparing }
    // Came back here after it finished (from Home): the list is the place to be.
    LaunchedEffect(t, preparing) { if (t is TrackingState.Done && !preparing) vm.page = Page.FOUND }
    Column(modifier.fillMaxSize().background(Pal.bg)) {
        when {
            st is ScreenState.Loaded && (t is TrackingState.Running || (t is TrackingState.Done && preparing)) -> FindingView(vm, st.info)
            st is ScreenState.Loaded -> CheckView(vm, st.info)
            else -> {
                Header("New clip", onBack = { vm.page = Page.HOME })
                Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    if (st is ScreenState.Error) {
                        Text("Couldn't open that video", color = Pal.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(st.message, color = Pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp, bottom = 18.dp))
                        BigButton("Choose another video", Ico.FILM, onClick = onImport)
                    } else {
                        CircularProgressIndicator(color = Pal.accent)
                        Text("Reading the clip...", color = Pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CheckView(vm: ScrubberViewModel, info: VideoInfo) {
    Header("New clip", onBack = { vm.page = Page.HOME })
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Pal.panel).border(1.dp, Pal.line, RoundedCornerShape(22.dp)).padding(12.dp),
        ) {
            Box(
                Modifier.width(92.dp).height(164.dp).clip(RoundedCornerShape(14.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFF1B2630), Color(0xFF121A18), Color(0xFF18301D))))
                    .border(1.dp, Pal.line, RoundedCornerShape(14.dp)),
            ) {
                vm.frame?.let { Image(it, contentDescription = "First frame of the clip", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                if (info.stretched) Badge("SLOW-MO", Pal.accent, Modifier.align(Alignment.TopStart).padding(6.dp))
                Badge(clock(info.realDurationUs), Color.White, Modifier.align(Alignment.BottomEnd).padding(6.dp))
            }
            Column(Modifier.weight(1f).padding(start = 14.dp, top = 2.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Column {
                    Text(clipTitle(info), color = Pal.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (info.takenAtMs != null) Text(info.name, color = Pal.muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val slow = info.realFps < LOW_FPS
                Fact(if (slow) Ico.WARN else Ico.OK, String.format(Locale.US, "%.0f fps", info.realFps), "real frame rate")
                Fact(Ico.OK, clock(info.realDurationUs), "of real time")
                val (w, h) = if (info.rotationDegrees % 180 != 0) info.height to info.width else info.width to info.height
                Fact(Ico.OK, "$w × $h", info.sizeBytes?.let { "· " + bytes(it) } ?: "")
                if (info.lateFrames == 0) Fact(Ico.OK, "No dropped frames", "")
                else Fact(Ico.INFO, if (info.lateFrames == 1) "1 late frame" else "${info.lateFrames} late frames", "(real times used)")
            }
        }
        if (info.stretched) Note(
            String.format(
                Locale.US, "Slow motion found. The file plays at %.0f fps, so timing is converted back to the real %.0f fps.",
                info.timestampFps, info.realFps,
            ),
            warn = false,
        )
        if (info.realFps < LOW_FPS) Note(
            String.format(
                Locale.US, "At %.0f fps the club moves too far between frames, so the club path will be an estimate. " +
                    "Slow motion (240 fps) gives the full path.", info.realFps,
            ),
            warn = true,
        )
        val t = vm.tracking
        if (t is TrackingState.Failed) Note("Finding swings stopped: ${t.message}", warn = true)

        SectionLabel("Club in this clip")
        ClubChips(vm.club) { vm.club = it }
        Text(
            "Sets which pro ranges you see. You can change it for any swing when you save it.",
            color = Pal.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        BigButton("Find swings", Ico.SEARCH) { vm.trackBody() }
        Text(
            "About ${duration(ScanRun.estimateMs(info))} for this clip · everything stays on your phone",
            color = Pal.muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(top = 9.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun ColumnScope.FindingView(vm: ScrubberViewModel, info: VideoInfo) {
    val t = vm.tracking
    val run = t as? TrackingState.Running
    val scan: ScanProgress? = run?.scan
    val measuring = t is TrackingState.Done
    val total = vm.swings.size
    val measured = vm.swings.count { vm.decisions[it] != Decision.Preparing }
    val fraction = if (measuring) 0.97f + 0.03f * measured / total.coerceAtLeast(1) else (scan?.fraction ?: 0f) * 0.97f
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = SystemClock.elapsedRealtime() } }
    val estimate = remember(info) { ScanRun.estimateMs(info) }
    val left = when {
        measuring -> null
        run == null || run.startedMs == 0L -> estimate
        fraction >= 0.08f -> ((now - run.startedMs) * (1 - fraction) / fraction).toLong()
        else -> (estimate - (now - run.startedMs)).coerceAtLeast(5_000L)
    }

    Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Finding swings", color = Pal.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text("${vm.club.label} · ${clipTitle(info)}", color = Pal.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!measuring) Text(
            "Cancel", color = Pal.soft, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Pal.panel).border(1.dp, Pal.line, RoundedCornerShape(50))
                .clickable { vm.cancelTracking() }.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Box(Modifier.padding(top = 12.dp, bottom = 6.dp).size(196.dp).align(Alignment.CenterHorizontally), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val sw = 12.dp.toPx()
                val tl = Offset(sw / 2, sw / 2)
                val sz = Size(size.width - sw, size.height - sw)
                drawArc(Color(0xFF1A2023), 0f, 360f, false, tl, sz, style = Stroke(sw))
                drawArc(Pal.accent, -90f, 360f * fraction, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${(fraction * 100).toInt()}%", color = Pal.text, fontSize = 44.sp, fontWeight = FontWeight.Bold)
                Text(left?.let { "about ${duration(it)} left" } ?: "finishing", color = Pal.muted, fontSize = 12.5.sp)
            }
        }

        // Steps.
        val stage = when { measuring -> 4; scan == null -> if (ScanRun.wanted(info)) 1 else 2; else -> scan.stage }
        val keyScan = scan?.keyScan ?: ScanRun.wanted(info)
        val swingsUs = scan?.swingsUs.orEmpty()
        val cands = scan?.candidatesUs.orEmpty()
        val ms = scan?.stageMs.orEmpty()
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (keyScan) Step(
                state(1, stage), if (stage > 1) "Scanned the clip" else "Scanning the clip",
                when {
                    stage > 1 -> plural(cands.size, "moment") + " that look like a swing"
                    else -> "Looking for hands up high · " + plural(cands.size, "so far", "so far")
                },
                time = ms.getOrNull(0), bar = if (stage == 1 && scan != null) scan.stageDone.toFloat() / scan.stageTotal.coerceAtLeast(1) else null,
            )
            val checkTitle = if (keyScan) (if (stage > 2) "Checked each one" else "Checking each one") else (if (stage > 2) "Looked for swings" else "Looking for swings")
            Step(
                state(2, stage), checkTitle,
                when {
                    stage <= 1 -> "Keeps real swings, skips practice moves"
                    stage == 2 -> plural(swingsUs.size, "swing") + " so far"
                    keyScan -> plural(swingsUs.size, "real swing") + ", " + plural((cands.size - swingsUs.size).coerceAtLeast(0), "move") + " skipped"
                    swingsUs.isEmpty() -> "No swing found: tracking the whole clip"
                    else -> plural(swingsUs.size, "swing") + " found"
                },
                time = ms.getOrNull(if (keyScan) 1 else 0),
                bar = if (stage == 2 && scan != null) scan.stageDone.toFloat() / scan.stageTotal.coerceAtLeast(1) else null,
            )
            Step(
                state(3, stage), "Tracking body and club",
                when {
                    stage < 3 -> "Every frame of each swing"
                    stage == 3 && scan != null && scan.ranges > 1 -> "Swing ${scan.range + 1} of ${scan.ranges}"
                    stage == 3 -> "Every frame of the swing"
                    else -> "Done"
                },
                bar = if (stage == 3 && scan != null) scan.stageDone.toFloat() / scan.stageTotal.coerceAtLeast(1) else null,
            )
            Step(
                state(4, stage), "Measuring",
                if (measuring && total > 0) "Swing ${(measured + 1).coerceAtMost(total)} of $total" else "Tempo, plane, club path, posture",
                bar = if (measuring) measured.toFloat() / total.coerceAtLeast(1) else null,
            )
        }

        // Where the swings are in the clip.
        val span = info.realDurationUs.coerceAtLeast(1L).toFloat()
        val t0 = info.realTimesUs.firstOrNull() ?: 0L
        Column(
            Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Pal.panel)
                .border(1.dp, Pal.line, RoundedCornerShape(18.dp)).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Text("Clip", color = Pal.muted, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
                Text(
                    if (stage <= 2 && swingsUs.isEmpty()) "Looking..." else plural(swingsUs.size, "swing") + " found",
                    color = Pal.soft, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(clock(info.realDurationUs), color = Pal.muted, fontSize = 11.5.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
            val on = if (stage == 3 && scan != null && scan.ranges == swingsUs.size) scan.range else -1
            Canvas(Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF0C100F))) {
                fun x(us: Long) = ((us - t0) / span).coerceIn(0f, 1f) * size.width
                cands.forEach { c ->
                    drawRoundRectAt(x(c), 7.dp.toPx(), 3.dp.toPx(), Color(0x2EFFFFFF))
                }
                swingsUs.forEachIndexed { i, s ->
                    if (i == on) drawRoundRectAt(x(s), 2.dp.toPx(), 9.dp.toPx(), Pal.accent.copy(alpha = 0.35f))
                    drawRoundRectAt(x(s), 4.dp.toPx(), 5.dp.toPx(), if (i == on) Color.White else Pal.accent)
                }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Legend(Pal.accent, "Swing")
                if (keyScan) Legend(Color(0x40FFFFFF), "Skipped (practice, setup)")
            }
        }
        Text(
            "Keep the app open while it works.", color = Pal.muted, fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 16.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

private fun DrawScope.drawRoundRectAt(x: Float, inset: Float, w: Float, c: Color) {
    drawRoundRect(c, Offset(x - w / 2, inset), Size(w, size.height - 2 * inset), androidx.compose.ui.geometry.CornerRadius(w / 2))
}

private enum class StepState { DONE, NOW, NEXT }

private fun state(step: Int, stage: Int) = when {
    step < stage -> StepState.DONE
    step == stage -> StepState.NOW
    else -> StepState.NEXT
}

@Composable
private fun Step(st: StepState, title: String, sub: String, time: Long? = null, bar: Float? = null) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .then(if (st == StepState.NOW) Modifier.background(Pal.panel).border(1.dp, Pal.line, RoundedCornerShape(16.dp)) else Modifier)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(
                when (st) {
                    StepState.DONE -> Pal.green.copy(alpha = 0.16f)
                    StepState.NOW -> Pal.accent.copy(alpha = 0.16f)
                    StepState.NEXT -> Pal.panel2
                },
            ),
            contentAlignment = Alignment.Center,
        ) {
            when (st) {
                StepState.DONE -> Ico(Ico.CHECK, Color(0xFF6EE3A4), 14.dp)
                StepState.NOW -> Box(Modifier.size(10.dp).clip(CircleShape).background(Pal.accent))
                StepState.NEXT -> Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF5D6762)))
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                title, color = if (st == StepState.NEXT) Pal.muted else Pal.text, fontSize = 14.sp,
                fontWeight = if (st == StepState.NEXT) FontWeight.Medium else FontWeight.SemiBold,
            )
            Text(sub, color = Pal.muted, fontSize = 12.sp)
            if (bar != null) Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Pal.rail)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(bar.coerceIn(0f, 1f)).clip(RoundedCornerShape(2.dp)).background(Pal.accent))
            }
        }
        if (time != null && st == StepState.DONE) Text(duration(time), color = Pal.muted, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun Legend(c: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(c))
        Text(label, color = Pal.muted, fontSize = 11.sp, modifier = Modifier.padding(start = 5.dp))
    }
}

// ---------------------------------------------------------------- Swings found

@Composable
fun FoundScreen(vm: ScrubberViewModel, onReview: (Int) -> Unit, onTools: () -> Unit, modifier: Modifier = Modifier) {
    val info = (vm.state as? ScreenState.Loaded)?.info
    val done = vm.tracking as? TrackingState.Done
    if (info == null || done == null) {
        LaunchedEffect(Unit) { vm.page = if (info == null) Page.HOME else Page.CLIP }
        return
    }
    val swings = vm.swings
    val reviewable = swings.indices.filter { swings[it].events != null }
    // Each swing's clubhead trace for its thumbnail (cheap: no 3D).
    val traces by produceState<Map<Swing, ReviewData>>(emptyMap(), done, swings, vm.measurements) {
        value = withContext(Dispatchers.Default) {
            swings.filter { it.events != null }.mapNotNull { s ->
                runCatching { ReviewData.build(info, done.result.poses, s, vm.measurements[s]) }.getOrNull()?.let { s to it }
            }.toMap()
        }
    }
    var menu by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().background(Pal.bg)) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(null, "Home", glyph = GlyphKind.BACK) { vm.page = Page.HOME }
            Column(Modifier.weight(1f).padding(start = 2.dp)) {
                Text(
                    when (swings.size) { 0 -> "No swing found"; 1 -> "1 swing found"; else -> "${swings.size} swings found" },
                    color = Pal.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                )
                Text("${vm.club.label} · ${clipTitle(info)} · in ${duration(done.result.totalMs)}", color = Pal.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton(null, "More", glyph = GlyphKind.MORE) { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Frame-by-frame tools") }, onClick = { menu = false; onTools() })
                    val rest = swings.count { vm.decisions[it] == Decision.Undecided }
                    if (rest > 0) DropdownMenuItem(text = { Text("Discard all not saved ($rest)") }, onClick = { menu = false; vm.discardAllRest() })
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            val ms = reviewable.mapNotNull { vm.measurements[swings[it]] }
            fun values(key: String) = ms.mapNotNull { l -> l.firstOrNull { it.key == key }?.value }
            val tempo = values("tempoRatio")
            val back = values("backswingS")
            if (tempo.isNotEmpty() || back.isNotEmpty()) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tempo.isNotEmpty()) Summary("Tempo", rangeText(tempo.min(), tempo.max(), "%.1f") + if (tempo.size == 1) ":1" else "")
                if (back.isNotEmpty()) Summary("Backswing", rangeText(back.min(), back.max(), "%.2f") + " s")
            }
            if (swings.isEmpty()) {
                Text(
                    "The app looks for a settled address, the hands going up high, a fast drop and the hands high again. " +
                        "Check the clip is down the line with the whole body and club in frame, or mark the swing yourself.",
                    color = Pal.soft, fontSize = 13.5.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                SectionLabel("Tap a swing to review it")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    swings.forEachIndexed { i, s ->
                        SwingRow(vm, info, i, s, traces[s]) { if (s.events != null) onReview(i) else { vm.selectSwing(i); onTools() } }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp).height(44.dp).clip(RoundedCornerShape(12.dp)).clickable { onTools() },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Ico(Ico.PLUS, Pal.accent, 18.dp)
                Text(
                    if (swings.isEmpty()) "Mark a swing by hand" else "Missed one? Mark a swing by hand",
                    color = Pal.accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        val next = reviewable.firstOrNull { vm.decisions[swings[it]] == Decision.Undecided } ?: reviewable.firstOrNull()
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp)) {
            if (next != null) BigButton("Review swing ${next + 1}", Ico.ARROW, iconAfter = true) { onReview(next) }
            else BigButton("Import another video", Ico.FILM) { vm.page = Page.HOME }
        }
    }
}

@Composable
private fun SwingRow(vm: ScrubberViewModel, info: VideoInfo, i: Int, s: Swing, d: ReviewData?, onClick: () -> Unit) {
    val decision = vm.decisions[s]
    val list = vm.measurements[s]
    fun m(key: String) = list?.firstOrNull { it.key == key }
    val dim = decision == Decision.Discarded
    Row(
        Modifier.fillMaxWidth().alpha(if (dim) 0.45f else 1f).clip(RoundedCornerShape(18.dp)).background(Pal.panel)
            .border(1.dp, Pal.line, RoundedCornerShape(18.dp)).clickable(onClickLabel = "Review swing ${i + 1}") { onClick() }
            .padding(start = 10.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Thumb { if (d != null) SwingTrace(d, Modifier.fillMaxSize().padding(6.dp)) else TraceArt(Modifier.size(38.dp)) }
            Box(
                Modifier.offset(x = (-4).dp, y = (-4).dp).size(20.dp).clip(CircleShape).background(Pal.accent).border(3.dp, Pal.panel, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text("${i + 1}", color = Pal.onAccent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Swing ${i + 1}", color = Pal.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                val at = s.events?.address ?: s.start
                Text("at ${clock(info.realTimesUs[at] - (info.realTimesUs.firstOrNull() ?: 0L))}", color = Pal.muted, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
                when (decision) {
                    is Decision.Saved -> Pill("Saved", Pal.green, Modifier.padding(start = 6.dp))
                    Decision.Discarded -> Pill("Discarded", Pal.muted, Modifier.padding(start = 6.dp))
                    else -> {}
                }
            }
            val b = m("backswingS")
            val dn = m("downswingS")
            Text(
                when {
                    s.events == null -> "Marked by hand: open it in the tools"
                    list == null -> "Measuring..."
                    b != null && dn != null -> String.format(Locale.US, "Back %.2f s · Down %.2f s", b.value, dn.value)
                    else -> "Tempo not measured"
                },
                color = Pal.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp),
            )
        }
        val tempo = m("tempoRatio")
        if (tempo != null) Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(String.format(Locale.US, "%.1f", tempo.value), color = Pal.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(":1", color = Pal.soft, fontSize = 11.sp, modifier = Modifier.padding(bottom = 2.dp))
            }
            status(vm, tempo)?.let { (label, c) -> Pill(label, c, Modifier.padding(top = 3.dp)) }
        }
    }
}

/** Same wording and rule as the review's number cards: compare the number as shown. */
private fun status(vm: ScrubberViewModel, m: Measurement): Pair<String, Color>? {
    val range = ProRanges.forKey(m.key, vm.club) ?: vm.referenceSet?.range(vm.club, m.key)
    val shown = Math.round(m.value * 10) / 10.0
    return when {
        m.confidence == Confidence.LOW -> "Low confidence" to Pal.amber
        range == null -> null
        shown < range.low -> "Below pro range" to Pal.amber
        shown > range.high -> "Above pro range" to Pal.amber
        else -> "Pro range" to Pal.green
    }
}

/** The swing's own clubhead trace, fitted into the box, green to orange to red. */
@Composable
private fun SwingTrace(d: ReviewData, modifier: Modifier) {
    Canvas(modifier) {
        val pts = (d.iStart..d.iEnd).mapNotNull { k -> d.track.getOrNull(k)?.let { k to it } }
        if (pts.size < 2) return@Canvas
        val xs = pts.map { it.second.x * d.aspect }
        val ys = pts.map { it.second.y }
        val minX = xs.min(); val maxX = xs.max(); val minY = ys.min(); val maxY = ys.max()
        val sc = minOf(size.width / (maxX - minX).coerceAtLeast(1e-3f), size.height / (maxY - minY).coerceAtLeast(1e-3f))
        val ox = (size.width - (maxX - minX) * sc) / 2
        val oy = (size.height - (maxY - minY) * sc) / 2
        fun at(i: Int) = Offset(ox + (xs[i] - minX) * sc, oy + (ys[i] - minY) * sc)
        for (i in 1 until pts.size) {
            if (pts[i].first - pts[i - 1].first > 2) continue
            val c = d.phaseColor(pts[i].first)
            drawLine(c.copy(alpha = if (pts[i].second.estimated) 0.45f else 1f), at(i - 1), at(i), 2.dp.toPx(), cap = StrokeCap.Round)
        }
        drawCircle(Color.White, 2.dp.toPx(), at(0))
    }
}

// ---------------------------------------------------------------- Shared pieces

private const val LOW_FPS = 100.0

@Composable
private fun Header(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 6.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(null, "Back", glyph = GlyphKind.BACK, onClick = onBack)
        Text(title, color = Pal.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 2.dp))
    }
}

@Composable
private fun IconButton(icon: Ico?, desc: String, glyph: GlyphKind? = null, onClick: () -> Unit) {
    Box(
        Modifier.size(42.dp).clip(CircleShape).clickable { onClick() }.semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        if (glyph != null) Glyph(glyph, Pal.text, 22.dp) else if (icon != null) Ico(icon, Color(0xFFCFD6D2), 22.dp)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(Locale.US), color = Pal.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp,
        modifier = Modifier.padding(top = 22.dp, bottom = 10.dp),
    )
}

@Composable
private fun BigButton(label: String, icon: Ico, iconAfter: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(27.dp)).background(Pal.accent).clickable(onClickLabel = label) { onClick() },
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!iconAfter) Ico(icon, Pal.onAccent, 20.dp)
        Text(
            label, color = Pal.onAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = if (iconAfter) 0.dp else 10.dp, end = if (iconAfter) 10.dp else 0.dp),
        )
        if (iconAfter) Ico(icon, Pal.onAccent, 20.dp)
    }
}

@Composable
private fun ClubChips(selected: Club, onPick: (Club) -> Unit) {
    // Two rows so all five fit on a phone.
    val rows = listOf(listOf(Club.DRIVER, Club.WOOD, Club.IRON), listOf(Club.WEDGE, Club.PUTTER))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                r.forEach { c ->
                    val soon = c == Club.PUTTER
                    val on = c == selected
                    Row(
                        Modifier.height(38.dp).alpha(if (soon) 0.45f else 1f).clip(RoundedCornerShape(19.dp))
                            .background(if (on) Pal.accent.copy(alpha = 0.14f) else Pal.panel)
                            .border(1.dp, if (on) Pal.accent.copy(alpha = 0.6f) else Pal.line, RoundedCornerShape(19.dp))
                            .clickable(enabled = !soon) { onPick(c) }.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (on) Ico(Ico.CHECK, Pal.accent, 14.dp)
                        Text(
                            c.label.replace("/", " / "), color = if (on) Pal.accent else Pal.soft, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = if (on) 6.dp else 0.dp),
                        )
                        if (soon) Text("SOON", color = Pal.muted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Fact(icon: Ico, strong: String, rest: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Ico(icon, if (icon == Ico.WARN) Pal.amber else if (icon == Ico.INFO) Pal.soft else Color(0xFF6EE3A4), 16.dp)
        Text(strong, color = Pal.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
        if (rest.isNotEmpty()) Text(" $rest", color = Pal.soft, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Note(text: String, warn: Boolean) {
    val c = if (warn) Pal.amber else Pal.green
    Row(
        Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.copy(alpha = 0.08f))
            .border(1.dp, c.copy(alpha = 0.25f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Ico(if (warn) Ico.WARN else Ico.INFO, if (warn) Pal.amber else Color(0xFF6EE3A4), 16.dp)
        Text(
            text, color = if (warn) Color(0xFFF1DFB7) else Color(0xFFCFE9DA), fontSize = 12.5.sp, lineHeight = 17.5.sp,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

@Composable
private fun RowScope.Summary(label: String, value: String) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Pal.panel).border(1.dp, Pal.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label.uppercase(Locale.US), color = Pal.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
        Text(value, color = Pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Thumb(content: @Composable () -> Unit) {
    Box(
        Modifier.size(54.dp).clip(RoundedCornerShape(14.dp))
            .background(Brush.radialGradient(listOf(Color(0xFF1A221E), Color(0xFF0B0E0D))))
            .border(1.dp, Pal.line, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun Pill(text: String, c: Color, modifier: Modifier = Modifier) {
    Text(
        text, color = c, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(c.copy(alpha = 0.16f)).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun Badge(text: String, c: Color, modifier: Modifier) {
    Text(
        text, color = c, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.4.sp,
        modifier = modifier.clip(RoundedCornerShape(7.dp)).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 3.dp),
    )
}

/** A stylised swing trace (no real data), in the trace colours or one colour. */
@Composable
private fun TraceArt(modifier: Modifier, mono: Color? = null) {
    Canvas(modifier) {
        scale(size.width / 64f, pivot = Offset.Zero) {
            val st = Stroke(3.4f, cap = StrokeCap.Round)
            val back = Path().apply { moveTo(43f, 54f); cubicTo(30f, 50f, 15f, 38f, 14f, 13f) }
            val down = Path().apply { moveTo(14f, 13f); cubicTo(21f, 30f, 33f, 47f, 43f, 54f) }
            val thru = Path().apply { moveTo(43f, 54f); cubicTo(53f, 47f, 44f, 19f, 22f, 8f) }
            if (mono != null) {
                listOf(back, down, thru).forEach { drawPath(it, mono, style = st) }
                drawCircle(mono, 2.6f, Offset(44f, 55f))
            } else {
                drawPath(back, Brush.verticalGradient(listOf(Pal.orange, Pal.green), 13f, 54f), style = st)
                drawPath(down, Brush.verticalGradient(listOf(Pal.orange, Color(0xFFFF6A2E)), 13f, 54f), style = st)
                drawPath(thru, Brush.verticalGradient(listOf(Pal.red, Color(0xFFFF6A2E)), 8f, 54f), style = st)
                drawCircle(Color.White, 2.4f, Offset(44f, 55f))
            }
        }
    }
}

private enum class Ico { FILM, CAMERA, GEAR, CHECK, OK, SEARCH, PLUS, ARROW, CLOCK, TARGET, FRAME, INFO, WARN }

/** Line icons on a 24-unit grid. */
@Composable
private fun Ico(kind: Ico, tint: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            val st = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(vararg p: Float) = Path().apply { moveTo(p[0], p[1]); var i = 2; while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 } }
            when (kind) {
                Ico.FILM -> {
                    drawRoundRect(tint, Offset(3f, 5f), Size(18f, 14f), androidx.compose.ui.geometry.CornerRadius(3f), style = st)
                    drawPath(Path().apply { moveTo(10f, 9.5f); lineTo(10f, 14.5f); lineTo(14.5f, 12f); close() }, tint)
                }
                Ico.CAMERA -> {
                    drawRoundRect(tint, Offset(3f, 6f), Size(12f, 12f), androidx.compose.ui.geometry.CornerRadius(3f), style = st)
                    drawPath(line(15f, 10f, 20f, 7f, 20f, 17f, 15f, 14f), tint, style = st)
                }
                Ico.GEAR -> {
                    drawCircle(tint, 3f, Offset(12f, 12f), style = st)
                    drawCircle(tint, 6.6f, Offset(12f, 12f), style = st)
                    for (k in 0 until 8) {
                        val a = k * Math.PI / 4
                        drawLine(tint, Offset(12f + 6.6f * cos(a).toFloat(), 12f + 6.6f * sin(a).toFloat()), Offset(12f + 9.4f * cos(a).toFloat(), 12f + 9.4f * sin(a).toFloat()), 2.4f, StrokeCap.Round)
                    }
                }
                Ico.CHECK -> drawPath(line(5f, 12.5f, 9.5f, 17f, 19f, 7.5f), tint, style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                Ico.OK -> {
                    drawCircle(tint.copy(alpha = 0.18f), 12f, Offset(12f, 12f))
                    drawPath(line(6.9f, 12.3f, 10.2f, 15.6f, 17.1f, 8.4f), tint, style = Stroke(2.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                Ico.SEARCH -> {
                    drawCircle(tint, 6.5f, Offset(11f, 11f), style = Stroke(2.3f))
                    drawLine(tint, Offset(15.8f, 15.8f), Offset(20f, 20f), 2.3f, StrokeCap.Round)
                }
                Ico.PLUS -> {
                    drawLine(tint, Offset(12f, 5f), Offset(12f, 19f), 2.2f, StrokeCap.Round)
                    drawLine(tint, Offset(5f, 12f), Offset(19f, 12f), 2.2f, StrokeCap.Round)
                }
                Ico.ARROW -> drawPath(line(5f, 12f, 19f, 12f), tint, style = Stroke(2.4f, cap = StrokeCap.Round)).also {
                    drawPath(line(13f, 6f, 19f, 12f, 13f, 18f), tint, style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                Ico.CLOCK -> {
                    drawCircle(tint, 8.5f, Offset(12f, 12f), style = st)
                    drawPath(line(12f, 7.5f, 12f, 12f, 15f, 14f), tint, style = st)
                }
                Ico.TARGET -> {
                    drawLine(tint, Offset(3f, 18f), Offset(21f, 18f), 1.9f, StrokeCap.Round)
                    drawLine(tint, Offset(12f, 18f), Offset(12f, 8f), 1.9f, StrokeCap.Round)
                    drawPath(line(8f, 11f, 12f, 7f, 16f, 11f), tint, style = st)
                }
                Ico.FRAME -> {
                    drawPath(line(4f, 8f, 4f, 4f, 8f, 4f), tint, style = st)
                    drawPath(line(16f, 4f, 20f, 4f, 20f, 8f), tint, style = st)
                    drawPath(line(20f, 16f, 20f, 20f, 16f, 20f), tint, style = st)
                    drawPath(line(8f, 20f, 4f, 20f, 4f, 16f), tint, style = st)
                    drawCircle(tint, 2f, Offset(12f, 9f), style = st)
                    drawPath(line(12f, 11f, 12f, 16f), tint, style = st)
                    drawPath(line(9.5f, 13.5f, 14.5f, 13.5f), tint, style = st)
                }
                Ico.INFO -> {
                    drawCircle(tint, 9f, Offset(12f, 12f), style = Stroke(2.2f))
                    drawLine(tint, Offset(12f, 11f), Offset(12f, 16.5f), 2.2f, StrokeCap.Round)
                    drawCircle(tint, 1.3f, Offset(12f, 7.8f))
                }
                Ico.WARN -> {
                    drawPath(Path().apply { moveTo(12f, 3.5f); lineTo(21.5f, 20f); lineTo(2.5f, 20f); close() }, tint, style = Stroke(2.1f, join = StrokeJoin.Round))
                    drawLine(tint, Offset(12f, 9.5f), Offset(12f, 14f), 2.2f, StrokeCap.Round)
                    drawCircle(tint, 1.3f, Offset(12f, 17f))
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Text helpers

/** "Dec 27 · 3:39 PM" when the filming time is known, else the file name. */
internal fun clipTitle(info: VideoInfo): String =
    info.takenAtMs?.let { SimpleDateFormat("MMM d · h:mm a", Locale.US).format(Date(it)) } ?: info.name

private fun shortDate(ms: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    val today = Calendar.getInstance()
    return when {
        c.get(Calendar.YEAR) == today.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR) -> "Today"
        c.get(Calendar.YEAR) == today.get(Calendar.YEAR) -> SimpleDateFormat("MMM d", Locale.US).format(Date(ms))
        else -> SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(ms))
    }
}

/** Real time: "2.9 s" under a minute, else m:ss. */
private fun clock(us: Long): String {
    if (us < 59_950_000L) return String.format(Locale.US, "%.1f s", us.coerceAtLeast(0L) / 1e6)
    val s = us / 1_000_000L
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

/** "45 s", "2 min", "2 min 10 s" (rounded so it does not flicker). */
private fun duration(ms: Long): String {
    val s = (ms / 1000.0).roundToInt().coerceAtLeast(1)
    return when {
        s < 20 -> "$s s"
        s < 90 -> "${(s + 2) / 5 * 5} s"
        else -> {
            val r = (s + 5) / 10 * 10
            if (r % 60 == 0) "${r / 60} min" else "${r / 60} min ${r % 60} s"
        }
    }
}

private fun bytes(b: Long): String = when {
    b >= 1_000_000_000L -> String.format(Locale.US, "%.1f GB", b / 1e9)
    b >= 1_000_000L -> String.format(Locale.US, "%.0f MB", b / 1e6)
    else -> String.format(Locale.US, "%.0f KB", b / 1e3)
}

private fun rangeText(lo: Double, hi: Double, fmt: String): String {
    val a = String.format(Locale.US, fmt, lo)
    val b = String.format(Locale.US, fmt, hi)
    return if (a == b) a else "$a–$b"
}

private fun plural(n: Int, word: String, many: String = word + "s") = "$n " + if (n == 1) word else many
