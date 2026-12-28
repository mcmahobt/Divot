package io.github.mcmahobt.golfswing.pose

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import io.github.mcmahobt.golfswing.club.ClubDetector
import io.github.mcmahobt.golfswing.video.VideoInfo
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Result of tracking a whole clip, with timings to compare models. */
class TrackResult(
    val model: PoseModel,
    val poses: Array<PoseFrame?>,
    val decodeMs: Long,
    val poseMs: Long,
    val totalMs: Long,
    /** Frame ranges that were tracked, when only parts of a long clip were (ScanRun). Null = all. */
    val windows: List<IntRange>? = null,
    /** Time spent finding the clubhead, ms. */
    val clubMs: Long = 0,
) {
    val framesWithBody: Int get() = poses.count { it != null }
    val poseMsPerFrame: Double get() = if (poses.isEmpty()) 0.0 else poseMs.toDouble() / poses.size
}

object TrackRun {
    private const val BATCH = 16

    /**
     * Decodes every frame in order and runs pose tracking on it.
     * Frame i is assumed to match sorted timestamp i (display order). True for
     * clips without B-frames; to check on Samsung HEVC slow motion.
     */
    suspend fun run(
        context: Context,
        info: VideoInfo,
        model: PoseModel,
        onProgress: (done: Int, total: Int) -> Unit,
    ): TrackResult {
        val start = SystemClock.elapsedRealtime()
        var decodeMs = 0L
        var poseMs = 0L
        val retriever = MediaMetadataRetriever()
        val tracker = PoseTracker(context, model)
        val club = ClubDetector(context)
        var clubMs = 0L
        try {
            retriever.setDataSource(context, info.uri)
            val metaCount = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
            val total = minOf(info.frameCount, metaCount ?: info.frameCount)
            val poses = arrayOfNulls<PoseFrame>(info.frameCount)
            val params = MediaMetadataRetriever.BitmapParams().apply {
                preferredConfig = Bitmap.Config.ARGB_8888
            }
            var lastTs = -1L
            var i = 0
            while (i < total) {
                currentCoroutineContext().ensureActive()
                val count = minOf(BATCH, total - i)
                val t0 = SystemClock.elapsedRealtime()
                val frames = retriever.getFramesAtIndex(i, count, params)
                decodeMs += SystemClock.elapsedRealtime() - t0
                frames.forEachIndexed { k, bmp ->
                    val idx = i + k
                    var ts = info.realTimesUs[idx] / 1000
                    if (ts <= lastTs) ts = lastTs + 1
                    lastTs = ts
                    val t1 = SystemClock.elapsedRealtime()
                    val p = tracker.detect(bmp, ts)
                    poses[idx] = p
                    poseMs += SystemClock.elapsedRealtime() - t1
                    if (p != null) {
                        val t2 = SystemClock.elapsedRealtime()
                        p.club = club.detect(bmp, p)
                        clubMs += SystemClock.elapsedRealtime() - t2
                    }
                    bmp.recycle()
                }
                i += count
                onProgress(i, total)
            }
            return TrackResult(model, poses, decodeMs, poseMs, SystemClock.elapsedRealtime() - start, clubMs = clubMs)
        } finally {
            tracker.close()
            club.close()
            retriever.release()
        }
    }
}
