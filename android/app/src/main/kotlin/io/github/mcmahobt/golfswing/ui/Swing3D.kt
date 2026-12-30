package io.github.mcmahobt.golfswing.ui

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.mcmahobt.golfswing.club.ClubDepth
import io.github.mcmahobt.golfswing.club.ClubTrack
import io.github.mcmahobt.golfswing.pose.BodyProfile
import io.github.mcmahobt.golfswing.pose.BodyProfileStore
import io.github.mcmahobt.golfswing.pose.Cleanup3D
import io.github.mcmahobt.golfswing.video.VideoInfo
import java.util.Locale

private enum class Look(val label: String) { RAW("Raw"), CLEANED("Cleaned"), BODY("Body") }

/** 3D view of the selected swing: raw model output, cleaned skeleton, or scaled mannequin. */
@Composable
fun Swing3D(vm: ScrubberViewModel, done: TrackingState.Done, info: VideoInfo) {
    val context = LocalContext.current
    var profile by remember { mutableStateOf(BodyProfileStore.load(context)) }
    var look by remember { mutableStateOf(Look.BODY) }
    var asking by remember { mutableStateOf(false) }
    var growing by remember { mutableStateOf(false) }
    val s = vm.swings.getOrNull(vm.selectedSwing)
    val from = s?.start ?: 0
    val to = s?.end ?: -1

    var cleanScale = 1f
    var cleanPitch = 0f
    val cleaned = remember(done, vm.selectedSwing, profile) {
        if (to < from) return@remember null
        val t0 = System.nanoTime()
        val raw = done.result.poses.slice(from..to)
        val times = info.realTimesUs.copyOfRange(from, to + 1)
        val addr = ((s?.events?.address ?: from) - from).coerceIn(0, raw.size - 1)
        val (iw, ih) = if (info.rotationDegrees % 180 != 0) info.height to info.width else info.width to info.height
        val r = Cleanup3D.clean(raw, times, addr, profile, iw, ih)
        Log.i(
            "SwingTiming",
            String.format(
                Locale.US, "3D cleanup: %d frames in %.1f ms, scale %.2f, height from body %.2f m, camera tilt %.1f deg",
                raw.size, (System.nanoTime() - t0) / 1e6, r.scale, r.estimatedHeightM, Math.toDegrees(r.pitch.toDouble()),
            ),
        )
        val poses3d = r.asPoses(raw)
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            // Debug builds only: cleaned joints for checking on the PC (stays in the app's cache).
            runCatching {
                val arr = org.json.JSONArray()
                poses3d.forEachIndexed { k, p ->
                    if (p != null) arr.put(org.json.JSONObject().put("tUs", times[k])
                        .put("x", org.json.JSONArray(p.worldX.toList())).put("y", org.json.JSONArray(p.worldY.toList()))
                        .put("z", org.json.JSONArray(p.worldZ.toList())))
                }
                java.io.File(context.cacheDir, "debug3d_swing${vm.selectedSwing + 1}.json").writeText(arr.toString())
            }
        }
        Triple(poses3d, r.scale, r.pitch)
    }?.also { cleanScale = it.second; cleanPitch = it.third }?.first
    // Clubhead offsets from the hands for the whole swing, in raw world units, and the smoothed track.
    val clubRaw = remember(done, vm.selectedSwing) {
        if (s == null || to < from) return@remember null
        val (w, h) = if (info.rotationDegrees % 180 != 0) info.height to info.width else info.width to info.height
        val raw = done.result.poses.slice(from..to)
        val times = info.realTimesUs.copyOfRange(from, to + 1)
        val track = ClubTrack.track(raw.map { it?.club }, times, w.toFloat() / h, s.events?.let { info.realTimesUs[it.impact] })
        val t0 = System.nanoTime()
        val off = ClubDepth.offsets(raw, track, times, s.events, from, w, h)
        val ev = s.events
        if (ev != null) {
            val at = listOf("address" to ev.address, "top" to ev.top, "impact" to ev.impact, "finish" to ev.finish).joinToString(" ") { (n, k) ->
                val o = off.getOrNull(k - from)
                if (o == null) "$n -" else String.format(Locale.US, "%s %.2f,%.2f,%.2f", n, o[0], o[1], o[2])
            }
            Log.i("SwingTiming", String.format(Locale.US, "Club 3D: %d frames in %.1f ms. %s", off.count { it != null }, (System.nanoTime() - t0) / 1e6, at))
        }
        // Low frame rate: show the whole path as an estimate (faint).
        if (ClubTrack.fps(info.realTimesUs, from, to) < ClubTrack.MIN_FULL_FPS) off.forEach { it?.set(3, 1f) }
        if (off.any { it != null }) off to track else null
    }
    // Club as drawn: scaled to the shown body, ball where the clubhead sat still before the
    // takeaway, clubhead brought to the ball at impact (a guess, not measured).
    val clubView = remember(clubRaw, cleaned, look) {
        val (off, track) = clubRaw ?: return@remember null
        val ev = s?.events ?: return@remember null
        val (w, h) = if (info.rotationDegrees % 180 != 0) info.height to info.width else info.width to info.height
        val useClean = look != Look.RAW && cleaned != null
        val body = if (useClean) cleaned!! else done.result.poses.slice(from..to)
        ClubDepth.forView(off, track, info.realTimesUs.copyOfRange(from, to + 1), ev.address - from, ev.impact - from,
            body, if (useClean) cleanScale else 1f, w.toFloat() / h, if (useClean) cleanPitch else 0f)
    }
    val clubOff = clubView?.off
    // The trace starts where the clubhead starts back (often 100 to 250 ms before the hands).
    val trailFrom = clubView?.start ?: ((s?.events?.address ?: from) - from)
    val trailTo = (s?.events?.finish ?: to) - from
    val i = vm.frameIndex - from
    val inSwing = cleaned != null && i in cleaned.indices

    val (pose, trail) = if (look == Look.RAW || !inSwing) {
        val raw = if (to >= from) done.result.poses.slice((from + trailFrom)..(from + trailTo)) else emptyList()
        vm.currentPose to raw
    } else {
        cleaned!![i] to cleaned.slice(trailFrom.coerceAtLeast(0)..trailTo.coerceAtMost(cleaned.size - 1))
    }
    val clubScale = 1f // clubView is already in the body's units
    val clubTrail = if (clubOff != null && to >= from) clubOff.slice(trailFrom.coerceAtLeast(0)..trailTo.coerceAtMost(clubOff.size - 1)) else emptyList()
    val clubNow = if (clubOff != null && i in clubOff.indices) clubOff[i] else null
    // Trace colour by phase: green at address, orange at the top, red at the finish.
    val trailColors = remember(vm.selectedSwing, trailFrom, trailTo) {
        val ev = s?.events
        if (ev == null || to < from) null else {
            val tA = info.realTimesUs[from + trailFrom.coerceAtLeast(0)].toFloat(); val tT = info.realTimesUs[ev.top].toFloat()
            val tF = info.realTimesUs[ev.finish].toFloat()
            val green = Color(0xFF4CDF6A); val orange = Color(0xFFFFA726); val red = Color(0xFFFF3B3B)
            (trailFrom..trailTo).map { k ->
                val tk = info.realTimesUs[(from + k).coerceIn(0, info.realTimesUs.size - 1)].toFloat()
                if (tk <= tT) lerp(green, orange, ((tk - tA) / (tT - tA).coerceAtLeast(1f)).coerceIn(0f, 1f))
                else lerp(orange, red, ((tk - tT) / (tF - tT).coerceAtLeast(1f)).coerceIn(0f, 1f))
            }
        }
    }
    val traceTo = if (growing && inSwing) i - trailFrom.coerceAtLeast(0) else null
    // Ball on the floor where the clubhead sat before the takeaway (x, z).
    val ball = clubView?.ball?.let { floatArrayOf(it[0], it[2]) }
    val body = if (look == Look.BODY && inSwing) profile ?: BodyProfile(1.75f, 75f, false) else null
    val label3d = when {
        look == Look.RAW || !inSwing -> "Raw 3D"
        look == Look.CLEANED -> "Cleaned 3D"
        profile == null -> "Body (average size: tap Your body)"
        else -> "Body"
    }

    val slowFps = s != null && ClubTrack.fps(info.realTimesUs, from, to) < ClubTrack.MIN_FULL_FPS
    val label = if (slowFps && clubOff != null) "$label3d. Club path estimated (low frame rate)" else label3d
    var full by remember { mutableStateOf(false) }
    val controls: @Composable () -> Unit = {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Look.entries.forEach { l ->
                FilterChip(selected = look == l, onClick = { look = l }, label = { Text(l.label) })
            }
            FilterChip(selected = growing, onClick = { growing = !growing }, label = { Text("Trace as it plays") })
            TextButton(onClick = { asking = true }) { Text("Your body") }
            if (!full) TextButton(onClick = { full = true }) { Text("Full screen") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Pose3DView(pose, trail, Modifier.weight(1f).fillMaxWidth(), body = body, label = label, clubTrail = clubTrail, clubNow = clubNow, clubScale = clubScale,
            trailColors = trailColors, traceTo = traceTo, ball = ball)
        controls()
    }
    if (full) {
        Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(8.dp)) {
                    Pose3DView(pose, trail, Modifier.weight(1f).fillMaxWidth(), body = body, label = label, clubTrail = clubTrail, clubNow = clubNow, clubScale = clubScale,
            trailColors = trailColors, traceTo = traceTo, ball = ball)
                    controls()
                    if (to > from) {
                        Slider(
                            value = vm.frameIndex.coerceIn(from, to).toFloat(),
                            onValueChange = { vm.seekTo(it.toInt()) },
                            valueRange = from.toFloat()..to.toFloat(),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.step(-1) }) { Text("-1") }
                        OutlinedButton(onClick = { vm.step(1) }) { Text("+1") }
                        Button(onClick = { full = false }) { Text("Close") }
                    }
                }
            }
        }
    }
    if (asking) {
        BodyDialog(profile, onDone = { p ->
            asking = false
            if (p != null) { BodyProfileStore.save(context, p); profile = p }
        })
    }
}

@Composable
internal fun BodyDialog(start: BodyProfile?, onDone: (BodyProfile?) -> Unit) {
    // Shown in US units; stored in metres and kilograms.
    val startIn = start?.let { Math.round(it.heightM / 0.0254f) }
    var ft by remember { mutableStateOf(startIn?.let { (it / 12).toString() } ?: "") }
    var inch by remember { mutableStateOf(startIn?.let { (it % 12).toString() } ?: "") }
    var lb by remember { mutableStateOf(start?.let { Math.round(it.weightKg / 0.45359237f).toString() } ?: "") }
    var female by remember { mutableStateOf(start?.female ?: false) }
    val f = ft.toIntOrNull()
    val i = if (inch.isEmpty()) 0 else inch.toIntOrNull()
    val w = lb.toIntOrNull()
    val totalIn = if (f != null && i != null && i in 0..11) f * 12 + i else null
    val ok = totalIn != null && totalIn in 48..90 && w != null && w in 70..450
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text("Your body") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sets the 3D scale and the body's shape. Stays on this phone.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        ft, { ft = it.filter(Char::isDigit).take(1) }, label = { Text("Height (ft)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        inch, { inch = it.filter(Char::isDigit).take(2) }, label = { Text("(in)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    lb, { lb = it.filter(Char::isDigit).take(3) }, label = { Text("Weight (lb)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !female, onClick = { female = false }, label = { Text("Male") })
                    FilterChip(selected = female, onClick = { female = true }, label = { Text("Female") })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = { onDone(BodyProfile(totalIn!! * 0.0254f, w!! * 0.45359237f, female)) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}
