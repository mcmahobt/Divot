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
    val probeMillis: Long,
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

    /** Gap before frame [index], or null for the first frame. */
    fun gapBeforeUs(index: Int): Long? = if (index in 1 until frameCount) gapsUs[index - 1] else null

    /** Multi-line summary for logcat, to compare against ffprobe on the PC. */
    fun timingReport(): String = buildString {
        appendLine("file=$name mime=$mime size=${width}x$height rot=$rotationDegrees")
        appendLine("frames=$frameCount first=${frameTimesUs.firstOrNull()}us last=${frameTimesUs.lastOrNull()}us durationUs=$durationUs")
        appendLine("containerFps=$containerFps captureFps=$captureFps timestampFps=${"%.2f".format(Locale.US, timestampFps)}")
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
