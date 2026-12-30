package io.github.mcmahobt.golfswing.video

import android.net.Uri
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What we know about one imported video. Frame times are the real presentation
 * timestamps from the file, sorted, in microseconds. Nothing is assumed from a
 * nominal frame rate.
 */
class VideoInfo(
    val uri: Uri,
    val name: String,
    val mime: String,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val durationUs: Long,
    /** Frame rate the container claims, if any. Often missing or rounded. */
    val containerFps: Float?,
    /** Capture rate tag written by some cameras for slow motion, if any. */
    val captureFps: Float?,
    val frameTimesUs: LongArray,
    /** File times of keyframes (frames that decode on their own), sorted. */
    val syncTimesUs: LongArray,
    val probeMillis: Long,
    /** File size in bytes, if the system says. */
    val sizeBytes: Long? = null,
    /** When it was filmed (ms since 1970), from the file's date tag or a Samsung-style name. */
    val takenAtMs: Long? = null,
) {
    val frameCount: Int get() = frameTimesUs.size

    /** Gap before each frame after the first, in microseconds. */
    val gapsUs: LongArray by lazy {
        LongArray(maxOf(0, frameCount - 1)) { frameTimesUs[it + 1] - frameTimesUs[it] }
    }

    private val sortedGaps: LongArray by lazy { gapsUs.sortedArray() }

    val medianGapUs: Long get() = if (sortedGaps.isEmpty()) 0 else sortedGaps[sortedGaps.size / 2]
    val minGapUs: Long get() = sortedGaps.firstOrNull() ?: 0
    val maxGapUs: Long get() = sortedGaps.lastOrNull() ?: 0

    /** Frame rate implied by the typical gap between real timestamps. */
    val timestampFps: Double get() = if (medianGapUs > 0) 1_000_000.0 / medianGapUs else 0.0

    val codecLabel: String
        get() = when (mime) {
            "video/avc" -> "H.264"
            "video/hevc" -> "HEVC"
            "video/av01" -> "AV1"
            "video/x-vnd.on2.vp9" -> "VP9"
            else -> mime.removePrefix("video/")
        }

    /**
     * Real seconds per file second. Samsung Slow motion stores 240 fps frames with
     * timestamps stretched to 30 fps and a 240 capture-rate tag, so real time is file
     * time x 1/8. 1.0 for ordinary files and true 240 fps files.
     */
    val timeScale: Double by lazy {
        val c = captureFps?.toDouble() ?: return@lazy 1.0
        val t = timestampFps
        if (t <= 0 || c < t * 1.5) return@lazy 1.0
        val ratio = c / t
        val whole = ratio.roundToInt()
        if (kotlin.math.abs(ratio - whole) < 0.1) 1.0 / whole else 1.0 / ratio
    }

    /** True if the file's timestamps are stretched (slow motion stored for playback). */
    val stretched: Boolean get() = timeScale < 1.0

    /**
     * Frame times in real (filmed) time. Use these for all timing and analysis.
     * Use [frameTimesUs] (file time) only to seek and decode the file.
     */
    val realTimesUs: LongArray by lazy {
        if (timeScale == 1.0) frameTimesUs else LongArray(frameCount) { Math.round(frameTimesUs[it] * timeScale) }
    }

    /** Frame rate in real time (240 for Samsung Slow motion). */
    val realFps: Double get() = timestampFps / timeScale

    /** Real length of the clip, microseconds. */
    val realDurationUs: Long get() = (realTimesUs.lastOrNull() ?: 0L) - (realTimesUs.firstOrNull() ?: 0L)

    /**
     * Frames that came late (gap over 1.5x the usual), not counting the first gap: Samsung Slow
     * motion files often hold the first frame about 1 s before the rest. Analysis uses the real
     * times, so these are reported, not corrected.
     */
    val lateFrames: Int by lazy { (1 until gapsUs.size).count { gapsUs[it] > medianGapUs * 3 / 2 } }

    /** Real-time gap before frame [index], or null for the first frame. */
    fun gapBeforeUs(index: Int): Long? =
        if (index in 1 until frameCount) realTimesUs[index] - realTimesUs[index - 1] else null

    /** Multi-line summary for logcat, to compare against ffprobe on the PC. */
    fun timingReport(): String = buildString {
        appendLine("file=$name mime=$mime size=${width}x$height rot=$rotationDegrees")
        appendLine("frames=$frameCount first=${frameTimesUs.firstOrNull()}us last=${frameTimesUs.lastOrNull()}us durationUs=$durationUs")
        appendLine("containerFps=$containerFps captureFps=$captureFps timestampFps=${"%.2f".format(Locale.US, timestampFps)}")
        appendLine("timeScale=${"%.4f".format(Locale.US, timeScale)} realFps=${"%.1f".format(Locale.US, realFps)} realDurationS=${"%.2f".format(Locale.US, (realTimesUs.lastOrNull() ?: 0L) / 1e6)}")
        appendLine("keyframes=${syncTimesUs.size} every ${"%.1f".format(Locale.US, if (syncTimesUs.size > 1) (syncTimesUs.last() - syncTimesUs.first()) / 1e3 / (syncTimesUs.size - 1) else 0.0)} ms file time")
        appendLine("gapMs min=${ms(minGapUs)} median=${ms(medianGapUs)} max=${ms(maxGapUs)} probeMs=$probeMillis")
        append("histogramMs ")
        gapsUs.groupBy { (it / 1000.0).roundToInt() }.toSortedMap().forEach { (k, v) -> append("$k:${v.size} ") }
        appendLine()
        append("largestGaps ")
        gapsUs.indices.sortedByDescending { gapsUs[it] }.take(6).forEach { i ->
            append("@${ms(frameTimesUs[i])}ms->${ms(gapsUs[i])}ms ")
        }
    }

    private fun ms(us: Long) = "%.2f".format(Locale.US, us / 1000.0)
}
