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
import java.util.Locale
import kotlin.math.hypot

/**
 * Two-pass tracking for long clips (for example a 2 minute Samsung Slow motion
 * file, about 28,000 frames). Pass 1 tracks keyframes only (about 7 a second
 * of real time on Samsung Slow motion) and looks for the hands going high.
 * Pass 2 tracks every frame, but only in a window around each of those moments.
 * Frames outside the windows get no pose. Thresholds and window sizes are first
 * guesses.
 */
object ScanRun {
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
    /** Frames tracked at full rate before address and after finish. */
    private const val FULL_MARGIN_US = 500_000L

    fun wanted(info: VideoInfo): Boolean =
        info.frameCount >= SCAN_MIN_FRAMES &&
            (info.realTimesUs.lastOrNull() ?: 0L) - (info.realTimesUs.firstOrNull() ?: 0L) >= SCAN_MIN_REAL_US

    suspend fun run(
        context: Context,
        info: VideoInfo,
        model: PoseModel,
        onProgress: (done: Int, total: Int) -> Unit,
    ): TrackResult {
        val start = SystemClock.elapsedRealtime()
        var decodeMs = 0L
        var poseMs = 0L
        run {
            val syncs = info.syncTimesUs
            val sampleIdx = syncs.map { indexAtFileTime(info, it) }.distinct()
            var total = sampleIdx.size

            // Pass 1: keyframes only, decoded small by one hardware decoder.
            val high = ArrayList<Long>()
            var bodies = 0
            var k = 0
            var lastTs = -1L
            val job = currentCoroutineContext()[Job]
            val keyReader = KeyframeReader(context, info.uri, info.rotationDegrees, step = 4)
            PoseTracker(context, model).use { tracker ->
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
                    if (k % 8 == 0) onProgress(k, total)
                    t0 = SystemClock.elapsedRealtime()
                }
            }
            Log.i(TAG, String.format(Locale.US, "Scan pass 1: decode %.1f s (%s; file %.1f s, convert %.1f s), pose %.1f s", decodeMs / 1000.0, keyReader.decoderName, keyReader.feedMs / 1000.0, keyReader.convertMs / 1000.0, poseMs / 1000.0))
            val scanMs = SystemClock.elapsedRealtime() - start

            // Group "hands high" samples into swings, then one window per swing.
            val anchors = ArrayList<Long>()
            var last = Long.MIN_VALUE
            for (t in high) {
                if (last == Long.MIN_VALUE || t - last > SAME_SWING_US) anchors.add(t)
                last = t
            }
            val windows = ArrayList<IntRange>()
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
            val every = maxOf(1, Math.round(info.realFps / CHECK_FPS).toInt())
            val reader = KeyframeReader(context, info.uri, info.rotationDegrees, step = 3)
            val checkFrames = windows.sumOf { (it.last - it.first) / every + 1 }
            total = sampleIdx.size + checkFrames
            var done = sampleIdx.size
            val swings = ArrayList<IntRange>()
            val t2 = SystemClock.elapsedRealtime()
            val checker = PoseTracker(context, model)
            for (w in windows) {
                val idxs = (w.first..w.last step every).toList()
                val want = idxs.map { info.frameTimesUs[it] }.toHashSet()
                val sparse = arrayOfNulls<PoseFrame>(idxs.size)
                track(context, model, reader, checker, info, w, { it in want }, job) { idx, p ->
                    val k = (idx - w.first) / every
                    if (k in sparse.indices) sparse[k] = p
                    done++
                    if (done % 8 == 0) onProgress(done, total)
                }.also { decodeMs += it.first; poseMs += it.second }
                val times = LongArray(idxs.size) { info.realTimesUs[idxs[it]] }
                SwingFinder.find(sparse, times, fw, fh).forEach { s ->
                    val e = s.events ?: return@forEach
                    val a = indexAtRealTime(info, times[e.address] - FULL_MARGIN_US)
                    val b = indexAtRealTime(info, times[e.finish] + FULL_MARGIN_US)
                    swings.add(a..b)
                }
            }
            checker.close()
            val checkMs = SystemClock.elapsedRealtime() - t2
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
            val fine = PoseTracker(context, model)
            val club = ClubDetector(context)
            var clubMs = 0L
            for (w in merged) {
                track(context, model, reader, fine, info, w, { true }, job, club, { clubMs += it }) { idx, p ->
                    poses[idx] = p
                    done++
                    if (done % 16 == 0) onProgress(done, total)
                }.also { decodeMs += it.first; poseMs += it.second }
            }
            fine.close()
            club.close()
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

    /** Tracks frames of [range] that [keep] accepts, in order. Returns decode and pose ms. */
    private fun track(
        context: Context,
        model: PoseModel,
        reader: KeyframeReader,
        tracker: PoseTracker,
        info: VideoInfo,
        range: IntRange,
        keep: (Long) -> Boolean,
        job: Job?,
        club: ClubDetector? = null,
        onClubMs: (Long) -> Unit = {},
        onPose: (idx: Int, p: PoseFrame?) -> Unit,
    ): Pair<Long, Long> {
        var dMs = 0L
        var pMs = 0L
        var t0 = SystemClock.elapsedRealtime()
        reader.readRange(info.frameTimesUs[range.first], info.frameTimesUs[range.last], keep) { fileUs, bmp ->
            if (job != null && !job.isActive) throw CancellationException()
            dMs += SystemClock.elapsedRealtime() - t0
            val idx = indexAtFileTime(info, fileUs)
            val ts = info.realTimesUs[idx] / 1000
            val t1 = SystemClock.elapsedRealtime()
            val p = if (ts > tracker.lastTs) tracker.detect(bmp, ts) else null
            pMs += SystemClock.elapsedRealtime() - t1
            if (club != null && p != null) {
                val t2 = SystemClock.elapsedRealtime()
                p.club = club.detect(bmp, p)
                onClubMs(SystemClock.elapsedRealtime() - t2)
            }
            onPose(idx, p)
            t0 = SystemClock.elapsedRealtime()
        }
        return dMs to pMs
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
