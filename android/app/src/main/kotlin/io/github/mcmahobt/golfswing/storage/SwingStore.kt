package io.github.mcmahobt.golfswing.storage

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import io.github.mcmahobt.golfswing.club.ClubTrack
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.pose.PoseModel
import io.github.mcmahobt.golfswing.swing.Measurement
import io.github.mcmahobt.golfswing.swing.Measurements
import io.github.mcmahobt.golfswing.swing.Swing
import io.github.mcmahobt.golfswing.video.VideoInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Club(val label: String) {
    DRIVER("Driver"), WOOD("Wood/Hybrid"), IRON("Iron"), WEDGE("Wedge"), PUTTER("Putter")
}

/**
 * Swing files. A rendered swing first goes to a pending folder in the app's
 * cache. Save moves it to the app's private files folder; Discard deletes it.
 * Nothing here touches the original video.
 */
object SwingStore {

    fun pendingRoot(context: Context) = File(context.cacheDir, "pending")
    fun savedRoot(context: Context) = File(context.filesDir, "swings")

    /** Leftovers from a clip the user left without choosing. */
    fun clearPending(context: Context) {
        pendingRoot(context).deleteRecursively()
    }

    fun savedCount(context: Context): Int =
        savedRoot(context).listFiles()?.count { File(it, "swing.json").exists() } ?: 0

    /** Trims the clip and writes the tracking data for one swing into a pending folder. */
    fun writePending(
        context: Context,
        info: VideoInfo,
        swing: Swing,
        number: Int,
        poses: Array<PoseFrame?>,
        model: PoseModel,
        processingMs: Long,
        measurements: List<Measurement>,
    ): File {
        val dir = File(pendingRoot(context), "swing_$number").apply { deleteRecursively(); mkdirs() }
        val startUs = info.frameTimesUs[swing.start]
        val endUs = info.frameTimesUs[swing.end]
        val clipStartUs = trim(context, info, startUs, endUs, File(dir, "clip.mp4"))

        val json = JSONObject()
            .put("source", info.name)
            .put("sourceStartUs", startUs)
            .put("sourceEndUs", endUs)
            .put("clipStartUs", clipStartUs)
            .put("manual", swing.manual)
            .put("confidence", swing.confidence.toDouble())
            .put("poseModel", model.name)
            .put("processingMs", processingMs)
            .put("width", info.width)
            .put("height", info.height)
            .put("rotation", info.rotationDegrees)
            .put("timestampFps", info.timestampFps)
            .put("captureFps", info.captureFps?.toDouble() ?: JSONObject.NULL)
            .put("timeScale", info.timeScale)
            .put("clubModel", io.github.mcmahobt.golfswing.club.ClubDetector.ASSET)
            .put("clubPathEstimate", ClubTrack.fps(info.realTimesUs, swing.start, swing.end) < ClubTrack.MIN_FULL_FPS)
            .put("timesNote", "event and frame times are real (filmed) time, microseconds")
        swing.events?.let { e ->
            json.put(
                "eventsUs",
                JSONObject()
                    .put("address", info.realTimesUs[e.address])
                    .put("top", info.realTimesUs[e.top])
                    .put("impact", info.realTimesUs[e.impact])
                    .put("finish", info.realTimesUs[e.finish]),
            )
        }
        json.put("measurements", Measurements.toJson(measurements))
        val (fw, fh) = if (info.rotationDegrees % 180 != 0) info.height to info.width else info.width to info.height
        val tracked = ClubTrack.track(
            (swing.start..swing.end).map { poses.getOrNull(it)?.club },
            LongArray(swing.end - swing.start + 1) { info.realTimesUs[swing.start + it] },
            fw.toFloat() / fh, swing.events?.let { info.realTimesUs[it.impact] },
        )
        val frames = JSONArray()
        for (i in swing.start..swing.end) {
            val p = poses.getOrNull(i)
            val f = JSONObject().put("tUs", info.realTimesUs[i])
            if (p != null) {
                f.put("x", p.x.toJson()).put("y", p.y.toJson()).put("v", p.visibility.toJson())
                    .put("wx", p.worldX.toJson()).put("wy", p.worldY.toJson()).put("wz", p.worldZ.toJson())
                p.club?.let { c ->
                    f.put("club", JSONObject().put("x", c.x.r4()).put("y", c.y.r4()).put("vis", c.visible.r4()).put("peak", c.peak.r4()))
                }
            }
            tracked[i - swing.start]?.let { c ->
                f.put("clubTrack", JSONObject().put("x", c.x.r4()).put("y", c.y.r4()).put("est", c.estimated))
            }
            frames.put(f)
        }
        json.put("frames", frames)
        File(dir, "swing.json").writeText(json.toString())
        return dir
    }

    /**
     * Moves a pending swing into saved storage with the chosen club, and [reference] if it is a
     * strong player's swing for building pro ranges. Returns the saved folder.
     */
    fun save(context: Context, pendingDir: File, club: Club, reference: ReferenceInfo? = null): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val target = File(savedRoot(context), "${stamp}_${pendingDir.name}").apply { parentFile?.mkdirs() }
        val jsonFile = File(pendingDir, "swing.json")
        val json = JSONObject(jsonFile.readText()).put("club", club.name).put("savedAt", stamp)
        reference?.let { json.put("reference", it.toJson(stamp)) }
        jsonFile.writeText(json.toString())
        if (!pendingDir.renameTo(target)) {
            pendingDir.copyRecursively(target, overwrite = true)
            pendingDir.deleteRecursively()
        }
        return target
    }

    /** Deletes a pending swing. Returns true only if nothing is left on disk. */
    fun discard(pendingDir: File): Boolean {
        pendingDir.deleteRecursively()
        return !pendingDir.exists()
    }

    /**
     * Copies the samples between [startUs] and [endUs] into a new file without
     * re-encoding. Video has to start on a keyframe, so the clip may begin a
     * little early. Returns the source time the new clip starts at.
     */
    private fun trim(context: Context, info: VideoInfo, startUs: Long, endUs: Long, out: File): Long {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(context, info.uri, null)
            muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer.setOrientationHint(info.rotationDegrees)
            val map = HashMap<Int, Int>()
            var maxSize = 1 shl 20
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                extractor.selectTrack(i)
                map[i] = muxer.addTrack(f)
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxSize = maxOf(maxSize, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
            }
            muxer.start()
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = ByteBuffer.allocate(maxOf(maxSize, 8 shl 20))
            val bufferInfo = MediaCodec.BufferInfo()
            var base = -1L
            val finished = HashSet<Int>()
            while (true) {
                val track = extractor.sampleTrackIndex
                if (track < 0) break
                val t = extractor.sampleTime
                if (t > endUs) {
                    finished += track
                    if (finished.size >= map.size) break
                } else if (map.containsKey(track)) {
                    if (base < 0) base = t
                    val size = extractor.readSampleData(buffer, 0)
                    if (size >= 0 && t >= base) {
                        bufferInfo.set(
                            0, size, t - base,
                            if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                                MediaCodec.BUFFER_FLAG_KEY_FRAME
                            } else 0,
                        )
                        muxer.writeSampleData(map.getValue(track), buffer, bufferInfo)
                    }
                }
                if (!extractor.advance()) break
            }
            return maxOf(base, 0L)
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    private fun Float.r4() = (this * 10000).toInt() / 10000.0
    private fun FloatArray.toJson() = JSONArray().also { a -> forEach { a.put((it * 10000).toInt() / 10000.0) } }
}
