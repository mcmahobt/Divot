package io.github.mcmahobt.golfswing.pose

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import io.github.mcmahobt.golfswing.club.ClubDetector
import io.github.mcmahobt.golfswing.storage.SwingStore
import io.github.mcmahobt.golfswing.swing.Measurements
import io.github.mcmahobt.golfswing.swing.Swing
import io.github.mcmahobt.golfswing.swing.SwingEvents
import io.github.mcmahobt.golfswing.video.KeyframeReader
import io.github.mcmahobt.golfswing.video.VideoProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Debug builds only: runs short pro swing clips through the same tracking and measurements as
 * the user's swings, to build pro ranges on the PC. The swing moments come from labels (GolfDB),
 * so the swing finder is skipped. Reads [dir]/jobs.json:
 * {"jobs": [{"id": "...", "file": "clip.mp4", "address": 12, "top": 40, "impact": 52, "finish": 70, ...}]}
 * (0-based frame numbers of the clip; extra fields are copied into the output as "pro").
 * Writes [dir]/out/<id>/swing.json in the usual format. Jobs already done are skipped.
 */
object ProBatch {
    private const val TAG = "SwingTiming"

    suspend fun run(context: Context, dir: File, model: PoseModel = PoseModel.FULL, onProgress: (Int, Int) -> Unit = { _, _ -> }) =
        withContext(Dispatchers.Default) {
            val jobs = JSONObject(File(dir, "jobs.json").readText()).getJSONArray("jobs")
            val out = File(dir, "out").apply { mkdirs() }
            val total = jobs.length()
            val t0 = SystemClock.elapsedRealtime()
            Log.i(TAG, "ProBatch: $total jobs in $dir")
            val club = ClubDetector(context)
            try {
                for (k in 0 until total) {
                    val j = jobs.getJSONObject(k)
                    val id = j.getString("id")
                    val dst = File(out, id)
                    if (File(dst, "swing.json").exists()) { onProgress(k + 1, total); continue }
                    runCatching {
                        val t1 = SystemClock.elapsedRealtime()
                        val info = VideoProbe.probe(context, Uri.fromFile(File(dir, j.getString("file"))))
                        val n = info.frameCount
                        // About 640 px on the long side, as for the user's clips (1080p read at step 3).
                        val step = maxOf(1, Math.round(maxOf(info.width, info.height) / 640f))
                        val reader = KeyframeReader(context, info.uri, info.rotationDegrees, step = step)
                        val poses = arrayOfNulls<PoseFrame>(n)
                        // A new tracker per clip, so one golfer's position does not carry into the next.
                        PoseTracker(context, model).use { tracker ->
                            ScanRun.track(reader, tracker, info, 0 until n, { true }, null, 0L, club) { idx, p -> poses[idx] = p }
                        }
                        fun ev(name: String) = j.getInt(name).coerceIn(0, n - 1)
                        val e = SwingEvents(ev("address"), ev("top"), ev("impact"), ev("finish"))
                        val (fw, fh) = if (info.rotationDegrees % 180 != 0) info.height to info.width else info.width to info.height
                        val ms = Measurements.measure(poses, info.realTimesUs, fw.toFloat(), fh.toFloat(), e)
                        val took = SystemClock.elapsedRealtime() - t1
                        val json = SwingStore.swingJson(
                            info, Swing(0, n - 1, e, manual = true, confidence = 1f), poses, model, took, ms,
                            info.frameTimesUs[0], info.frameTimesUs[n - 1], 0L,
                        ).put("pro", j)
                        dst.mkdirs()
                        File(dst, "swing.json").writeText(json.toString())
                        Log.i(TAG, "ProBatch ${k + 1}/$total $id: $n frames (${fw}x$fh, step $step), body ${poses.count { it != null }}, " +
                            "club seen ${poses.count { (it?.club?.visible ?: 0f) > 0.5f }}, ${ms.size} numbers, $took ms")
                    }.onFailure { Log.e(TAG, "ProBatch $id failed", it) }
                    onProgress(k + 1, total)
                }
            } finally {
                club.close()
            }
            Log.i(TAG, "ProBatch done: $total jobs in ${(SystemClock.elapsedRealtime() - t0) / 1000} s")
        }
}
