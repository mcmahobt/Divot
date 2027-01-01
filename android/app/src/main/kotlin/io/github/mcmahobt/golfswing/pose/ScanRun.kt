package io.github.mcmahobt.golfswing.pose

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.mcmahobt.golfswing.club.ClubDetector
import io.github.mcmahobt.golfswing.swing.SwingFinder
import io.github.mcmahobt.golfswing.video.KeyframeReader
import io.github.mcmahobt.golfswing.video.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import java.util.Locale
import kotlin.math.hypot

/** Where a tracking run is, for the progress screen. */
data class ScanProgress(
    /** 1 = scanning keyframes (long clips only), 2 = checking each candidate, 3 = tracking every frame. */
    val stage: Int,
    /** True for long clips, which get pass 1. */
    val keyScan: Boolean,
    val stageDone: Int,
    val stageTotal: Int,
    /** Real times (us) of moments that looked like a swing in pass 1. */
    val candidatesUs: List<Long> = emptyList(),
    /** Real times (us) of the address of each real swing found in pass 2. */
    val swingsUs: List<Long> = emptyList(),
    /** Pass 3: the stretch being tracked (0-based) and how many there are. */
    val range: Int = 0,
    val ranges: Int = 0,
    /** How long each finished stage took, ms (first entry = first stage run). */
    val stageMs: List<Long> = emptyList(),
    /** Share of the whole run done, 0..1, from typical cost per frame (an estimate). */
    val fraction: Float = 0f,
    /** Frames done and planned in all passes so far (for the tools screen). */
    val done: Int = 0,
    val total: Int = 0,
)

/**
 * Tracking in passes, so only the frames the review needs are tracked at full rate.
 * Long clips (for example a 2 minute Samsung Slow motion file, about 28,000 frames):
 * pass 1 tracks keyframes only (about 7 a second of real time) and looks for the
 * hands going high. Pass 2 checks a window around each of those moments at 30 fps
 * with the swing finder (short clips: the whole clip). Pass 3 tracks every frame
 * from just before the clubhead starts back to just after the finish, with the
 * clubhead model running alongside on another thread. Frames outside pass 3 get no
 * pose. Thresholds and window sizes are first guesses.
 */
object ScanRun {
    /**
     * Debug builds only: writes the tracked body for [idxs] to cache/debug_scan_<name>.json (picture
     * x, y and visibility per landmark, real times), so the swing finder can be checked on the PC.
     */
    private fun debugDump(context: Context, name: String, idxs: List<Int>, poses: List<PoseFrame?>, info: VideoInfo) {
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        runCatching {
            fun FloatArray.js() = org.json.JSONArray().also { a -> forEach { a.put(Math.round(it * 1e4) / 1e4) } }
            val frames = org.json.JSONArray()
            for ((k, i) in idxs.withIndex()) {
                val f = org.json.JSONObject().put("i", i).put("tUs", info.realTimesUs[i])
                poses.getOrNull(k)?.let { p -> f.put("x", p.x.js()).put("y", p.y.js()).put("v", p.visibility.js()) }
                frames.put(f)
            }
            val (fw, fh) = if (info.rotationDegrees % 180 != 0) info.height to info.width else info.width to info.height
            val j = org.json.JSONObject().put("w", fw).put("h", fh).put("frames", frames)
            java.io.File(context.cacheDir, "debug_scan_$name.json").writeText(j.toString())
        }.onFailure { Log.w(TAG, "Debug dump failed", it) }
    }

    private const val TAG = "SwingTiming"
    /** Clips longer than this (real time) and with this many frames get the scan. */
    private const val SCAN_MIN_REAL_US = 20_000_000L
    private const val SCAN_MIN_FRAMES = 1500
    /** Hand height (torso lengths above the hips) that counts as "hands high". */
    private const val HIGH = 0.7f
    /** High samples closer than this belong to the same swing. */
    private const val SAME_SWING_US = 1_500_000L
    /** Window around the first high sample of each swing (that sample is near the top). */
    private const val BEFORE_US = 1_500_000L
    private const val AFTER_US = 1_200_000L
    /** Frame rate for checking each candidate (the swing finder works at 30 fps). */
    private const val CHECK_FPS = 30.0
    /**
     * Frames tracked at full rate before the hands' address and after the finish. The clubhead
     * starts back 180 to 320 ms before the hands, and the measurements need it still for 100 ms
     * and the 160 ms before that; the club trace ends 0.3 s after the finish.
     */
    private const val FULL_BEFORE_US = 600_000L
    private const val FULL_AFTER_US = 350_000L

    // Typical cost on the S22 Ultra (GPU, Full model, 7-iron clip, 2026-12-29): pass 1 about
    // 30 ms per keyframe, pass 2 about 42 ms per frame, pass 3 about 24 ms per frame, plus about
    // 2.2 s to start each tracker. Used only for progress and the time estimate.
    private const val KEY_MS = 30.0
    private const val CHECK_MS = 42.0
    private const val FULL_MS = 24.0
    private const val GPU_MS = 2200.0
    /** Guesses before the counts are known: a candidate every 10 s of real time, half of them real swings. */
    private const val CANDIDATE_EVERY_US = 10_000_000.0
    private const val REAL_SHARE = 0.5
    /** Real time tracked at full rate per swing (0.6 s before address, swing, 0.35 s after finish). */
    private const val FULL_PER_SWING_US = 1_900_000.0

    private fun realUs(info: VideoInfo) = ((info.realTimesUs.lastOrNull() ?: 0L) - (info.realTimesUs.firstOrNull() ?: 0L)).toDouble()

    private fun checkFramesPer(info: VideoInfo) = (BEFORE_US + AFTER_US) / 1e6 * CHECK_FPS

    /** Pass 3 frames expected for [swings] swings (capped at the whole clip). */
    private fun fullFrames(info: VideoInfo, swings: Double) =
        minOf(info.frameCount.toDouble(), swings * FULL_PER_SWING_US / 1e6 * info.realFps)

    /**
     * Rough time to track [info] on this phone, ms: from the typical costs above and a guess at
     * how many swings the clip holds. Shown before tracking starts, labelled as an estimate.
     */
    fun estimateMs(info: VideoInfo): Long {
        val every = maxOf(1, Math.round(info.realFps / CHECK_FPS).toInt())
        val ms = if (wanted(info)) {
            val cand = maxOf(1.0, realUs(info) / CANDIDATE_EVERY_US)
            GPU_MS + info.syncTimesUs.size * KEY_MS + GPU_MS + cand * checkFramesPer(info) * CHECK_MS +
                fullFrames(info, cand * REAL_SHARE) * FULL_MS
        } else {
            GPU_MS + info.frameCount.toDouble() / every * CHECK_MS + fullFrames(info, 1.0) * FULL_MS
        }
        return ms.toLong()
    }

    /** Long clip: find candidates from keyframes first (pass 1). */
    fun wanted(info: VideoInfo): Boolean =
        info.frameCount >= SCAN_MIN_FRAMES &&
            (info.realTimesUs.lastOrNull() ?: 0L) - (info.realTimesUs.firstOrNull() ?: 0L) >= SCAN_MIN_REAL_US

    suspend fun run(
        context: Context,
        info: VideoInfo,
        model: PoseModel,
        onProgress: (ScanProgress) -> Unit,
    ): TrackResult {
        val start = SystemClock.elapsedRealtime()
        context.cacheDir.listFiles { f -> f.name.startsWith("debug_scan_") }?.forEach { it.delete() }
        // Progress as a share of the expected cost; it never goes backwards.
        var shown = 0f
        fun share(doneMs: Double, totalMs: Double): Float {
            shown = maxOf(shown, (doneMs / totalMs.coerceAtLeast(1.0)).toFloat().coerceIn(0f, 0.99f))
            return shown
        }
        var decodeMs = 0L
        var poseMs = 0L
        run {
            val keyScan = wanted(info)
            val syncs = if (keyScan) info.syncTimesUs else LongArray(0)
            val sampleIdx = syncs.map { indexAtFileTime(info, it) }.distinct()
            var total = sampleIdx.size

            // Pass 1: keyframes only, decoded small by one hardware decoder.
            val high = ArrayList<Long>()
            var bodies = 0
            var k = 0
            var lastTs = -1L
            val job = currentCoroutineContext()[Job]
            val keyReader = KeyframeReader(context, info.uri, info.rotationDegrees, step = 4)
            val every = maxOf(1, Math.round(info.realFps / CHECK_FPS).toInt())
            val guessCand = maxOf(1.0, realUs(info) / CANDIDATE_EVERY_US)
            val guessRest = GPU_MS + guessCand * checkFramesPer(info) * CHECK_MS + fullFrames(info, guessCand * REAL_SHARE) * FULL_MS
            if (keyScan) onProgress(ScanProgress(1, true, 0, total, fraction = 0f, total = total))
            if (keyScan) PoseTracker(context, model).use { tracker ->
                var t0 = SystemClock.elapsedRealtime()
                keyReader.read(
                    LongArray(sampleIdx.size) { info.frameTimesUs[sampleIdx[it]] },
                ) { fileUs, bmp ->
                    if (job != null && !job.isActive) throw CancellationException()
                    decodeMs += SystemClock.elapsedRealtime() - t0
                    if (k == 0) Log.i(TAG, "Scan frame size ${bmp.width}x${bmp.height}")
                    val idx = indexAtFileTime(info, fileUs)
                    var ts = info.realTimesUs[idx] / 1000
                    if (ts <= lastTs) ts = lastTs + 1
                    lastTs = ts
                    val t1 = SystemClock.elapsedRealtime()
                    val p = tracker.detect(bmp, ts)
                    poseMs += SystemClock.elapsedRealtime() - t1
                    if (p != null) {
                        bodies++
                        val hh = handHeight(p, bmp.width.toFloat(), bmp.height.toFloat())
                        if (hh != null && hh >= HIGH) high.add(info.realTimesUs[idx])
                    }
                    k++
                    if (k % 8 == 0) {
                        val doneMs = GPU_MS + k * KEY_MS
                        onProgress(
                            ScanProgress(
                                1, true, k, total, candidatesUs = group(high),
                                fraction = share(doneMs, GPU_MS + total * KEY_MS + guessRest), done = k, total = total,
                            ),
                        )
                    }
                    t0 = SystemClock.elapsedRealtime()
                }
            }
            Log.i(TAG, String.format(Locale.US, "Scan pass 1: decode %.1f s (%s; file %.1f s, convert %.1f s), pose %.1f s", decodeMs / 1000.0, keyReader.decoderName, keyReader.feedMs / 1000.0, keyReader.convertMs / 1000.0, poseMs / 1000.0))
            val scanMs = SystemClock.elapsedRealtime() - start

            // Group "hands high" samples into swings, then one window per swing.
            val anchors = group(high)
            val windows = ArrayList<IntRange>()
            // Short clip: the whole clip is the one candidate.
            if (!keyScan) windows.add(0 until info.frameCount)
            for (a in anchors) {
                val from = indexAtRealTime(info, a - BEFORE_US)
                val to = indexAtRealTime(info, a + AFTER_US)
                val prev = windows.lastOrNull()
                if (prev != null && from <= prev.last + 1) windows[windows.size - 1] = prev.first..maxOf(prev.last, to)
                else windows.add(from..to)
            }
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "Scan: %d keyframes in %.1f s, body in %d, hands high in %d, candidate swings at %s",
                    sampleIdx.size, scanMs / 1000.0, bodies, high.size,
                    anchors.joinToString { String.format(Locale.US, "%.1f s", it / 1e6) },
                ),
            )

            // Pass 2: each candidate at about 30 fps real; keep only real swings.
            val (fw, fh) = if (info.rotationDegrees % 180 != 0) info.height.toFloat() to info.width.toFloat()
            else info.width.toFloat() to info.height.toFloat()
            val reader = KeyframeReader(context, info.uri, info.rotationDegrees, step = 3)
            val checkFrames = windows.sumOf { (it.last - it.first) / every + 1 }
            total = sampleIdx.size + checkFrames
            var done = sampleIdx.size
            val swings = ArrayList<IntRange>()
            val swingsUs = ArrayList<Long>()
            val stageMs = ArrayList<Long>()
            if (keyScan) stageMs.add(scanMs)
            val cands = if (keyScan) anchors.toList() else emptyList()
            val p1Ms = if (keyScan) GPU_MS + sampleIdx.size * KEY_MS else 0.0
            val p2Ms = GPU_MS + checkFrames * CHECK_MS
            val p3Guess = fullFrames(info, if (keyScan) anchors.size * REAL_SHARE else 1.0) * FULL_MS
            var checked = 0
            fun p2(): ScanProgress = ScanProgress(
                2, keyScan, checked, checkFrames, cands, swingsUs.toList(), stageMs = stageMs.toList(),
                fraction = share(p1Ms + GPU_MS + checked * CHECK_MS, p1Ms + p2Ms + p3Guess), done = done, total = total,
            )
            onProgress(p2())
            val t2 = SystemClock.elapsedRealtime()
            // One tracker for passes 2 and 3 (GPU start-up costs about 2 s each time).
            val tracker = PoseTracker(context, model)
            for (w in windows) {
                val idxs = (w.first..w.last step every).toList()
                val want = idxs.map { info.frameTimesUs[it] }.toHashSet()
                val sparse = arrayOfNulls<PoseFrame>(idxs.size)
                track(reader, tracker, info, w, { it in want }, job, 0L) { idx, p ->
                    val k = (idx - w.first) / every
                    if (k in sparse.indices) sparse[k] = p
                    done++
                    checked++
                    if (checked % 8 == 0) onProgress(p2())
                }.also { decodeMs += it.first; poseMs += it.second }
                val times = LongArray(idxs.size) { info.realTimesUs[idxs[it]] }
                debugDump(context, "pass2_${w.first}", idxs, sparse.toList(), info)
                SwingFinder.find(sparse, times, fw, fh).forEach { s ->
                    val e = s.events ?: return@forEach
                    val a = indexAtRealTime(info, times[e.address] - FULL_BEFORE_US)
                    val b = indexAtRealTime(info, times[e.finish] + FULL_AFTER_US)
                    swings.add(a..b)
                    swingsUs.add(times[e.address])
                }
                onProgress(p2())
            }
            // Short clip with no swing found: track it all, so a swing marked by hand has a body.
            if (!keyScan && swings.isEmpty()) swings.add(0 until info.frameCount)
            val checkMs = SystemClock.elapsedRealtime() - t2
            stageMs.add(checkMs)
            Log.i(TAG, String.format(Locale.US, "Scan pass 2: %d candidates checked at %d fps in %.1f s, %d swings", windows.size, Math.round(info.realFps / every), checkMs / 1000.0, swings.size))

            // Pass 3: every frame, address to finish plus a margin, real swings only.
            val poses = arrayOfNulls<PoseFrame>(info.frameCount)
            val merged = ArrayList<IntRange>()
            for (r in swings.sortedBy { it.first }) {
                val prev = merged.lastOrNull()
                if (prev != null && r.first <= prev.last + 1) merged[merged.size - 1] = prev.first..maxOf(prev.last, r.last)
                else merged.add(r)
            }
            val fineFrames = merged.sumOf { it.last - it.first + 1 }
            total = done + fineFrames
            var fine = 0
            var range = 0
            fun p3(): ScanProgress = ScanProgress(
                3, keyScan, fine, fineFrames, cands, swingsUs.toList(), range, merged.size, stageMs.toList(),
                fraction = share(p1Ms + p2Ms + fine * FULL_MS, p1Ms + p2Ms + fineFrames * FULL_MS), done = done, total = total,
            )
            onProgress(p3())
            val club = ClubDetector(context)
            val clubBusy = AtomicLong()
            val clubWait = AtomicLong()
            val t3 = SystemClock.elapsedRealtime()
            try {
                // Timestamps must keep rising for the tracker, so pass 3 continues after pass 2's.
                val offset = merged.firstOrNull()?.let { maxOf(0L, tracker.lastTs + 1000 - info.realTimesUs[it.first] / 1000) } ?: 0L
                for ((i, w) in merged.withIndex()) {
                    range = i
                    track(reader, tracker, info, w, { true }, job, offset, club, clubBusy, clubWait) { idx, p ->
                        poses[idx] = p
                        done++
                        fine++
                        if (fine % 16 == 0) onProgress(p3())
                    }.also { decodeMs += it.first; poseMs += it.second }
                }
            } finally {
                tracker.close()
                club.close()
            }
            val clubMs = clubBusy.get()
            for (w in merged) debugDump(context, "pass3_${w.first}", w.toList(), w.map { poses[it] }, info)
            Log.i(TAG, String.format(Locale.US, "Pass 3: %.1f s; clubhead model busy %.1f s alongside, waited %.1f s for it at the end",
                (SystemClock.elapsedRealtime() - t3) / 1000.0, clubMs / 1000.0, clubWait.get() / 1000.0))
            Log.i(TAG, String.format(Locale.US, "Clubhead: %d frames in %.1f s (%.1f ms/frame), visible in %d",
                poses.count { it?.club != null }, clubMs / 1000.0, clubMs.toDouble() / maxOf(1, poses.count { it?.club != null }),
                poses.count { (it?.club?.visible ?: 0f) > 0.5f }))
            val windowsOut = merged
            val totalMs = SystemClock.elapsedRealtime() - start
            Log.i(TAG, String.format(Locale.US, "Scan totals: decode %.1f s (pass 2 file %.1f s, convert %.1f s), pose %.1f s", decodeMs / 1000.0, reader.feedMs / 1000.0, reader.convertMs / 1000.0, poseMs / 1000.0))
            Log.i(
                TAG,
                String.format(
                    Locale.US, "Scan pass 3: %d frames tracked in %.1f s. Whole clip %.1f s",
                    fineFrames, (totalMs - scanMs - checkMs) / 1000.0, totalMs / 1000.0,
                ),
            )
            return TrackResult(model, poses, decodeMs, poseMs, totalMs, windowsOut, clubMs)
        }
    }

    /**
     * Tracks frames of [range] that [keep] accepts, in order. Returns decode and pose ms.
     * With [club], the clubhead model runs on its own thread while the next frames are
     * decoded and tracked; all of it is finished when this returns.
     */
    internal fun track(
        reader: KeyframeReader,
        tracker: PoseTracker,
        info: VideoInfo,
        range: IntRange,
        keep: (Long) -> Boolean,
        job: Job?,
        tsOffsetMs: Long,
        club: ClubDetector? = null,
        clubBusy: AtomicLong? = null,
        clubWait: AtomicLong? = null,
        onPose: (idx: Int, p: PoseFrame?) -> Unit,
    ): Pair<Long, Long> {
        var dMs = 0L
        var pMs = 0L
        val exec = if (club != null) Executors.newSingleThreadExecutor() else null
        val pending = ArrayList<Future<*>>()
        try {
            var t0 = SystemClock.elapsedRealtime()
            reader.readRange(info.frameTimesUs[range.first], info.frameTimesUs[range.last], keep) { fileUs, bmp ->
                if (job != null && !job.isActive) throw CancellationException()
                dMs += SystemClock.elapsedRealtime() - t0
                val idx = indexAtFileTime(info, fileUs)
                val ts = info.realTimesUs[idx] / 1000 + tsOffsetMs
                val t1 = SystemClock.elapsedRealtime()
                val p = if (ts > tracker.lastTs) tracker.detect(bmp, ts) else null
                pMs += SystemClock.elapsedRealtime() - t1
                if (club != null && exec != null && p != null) {
                    val prep = club.prepare(bmp, p)
                    if (prep != null) pending += exec.submit {
                        val t2 = SystemClock.elapsedRealtime()
                        p.club = club.run(prep)
                        clubBusy?.addAndGet(SystemClock.elapsedRealtime() - t2)
                    }
                }
                onPose(idx, p)
                t0 = SystemClock.elapsedRealtime()
            }
            val tw = SystemClock.elapsedRealtime()
            pending.forEach { it.get() }
            clubWait?.addAndGet(SystemClock.elapsedRealtime() - tw)
        } finally {
            exec?.shutdownNow()
        }
        return dMs to pMs
    }

    /** "Hands high" sample times grouped into swings: the first sample of each group. */
    private fun group(high: List<Long>): List<Long> {
        val anchors = ArrayList<Long>()
        var last = Long.MIN_VALUE
        for (t in high) {
            if (last == Long.MIN_VALUE || t - last > SAME_SWING_US) anchors.add(t)
            last = t
        }
        return anchors
    }

    /** Hand height in torso lengths above the hips, from image coordinates. */
    private fun handHeight(p: PoseFrame, w: Float, h: Float): Float? {
        if (p.x.size < 25) return null
        val shX = (p.x[11] + p.x[12]) / 2 * w
        val shY = (p.y[11] + p.y[12]) / 2 * h
        val hipX = (p.x[23] + p.x[24]) / 2 * w
        val hipY = (p.y[23] + p.y[24]) / 2 * h
        val torso = hypot(shX - hipX, shY - hipY)
        if (torso < 1f) return null
        return (hipY - (p.y[15] + p.y[16]) / 2 * h) / torso
    }

    private fun indexAtFileTime(info: VideoInfo, us: Long): Int {
        val k = info.frameTimesUs.binarySearch(us)
        return (if (k >= 0) k else -k - 1).coerceIn(0, info.frameCount - 1)
    }

    private fun indexAtRealTime(info: VideoInfo, us: Long): Int {
        val k = info.realTimesUs.binarySearch(us)
        return (if (k >= 0) k else -k - 1).coerceIn(0, info.frameCount - 1)
    }
}
