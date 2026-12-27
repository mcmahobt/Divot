package io.github.mcmahobt.golfswing.club

import android.content.Context
import android.graphics.Bitmap
import io.github.mcmahobt.golfswing.video.VideoInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Where the clubhead is in one frame. x and y are 0..1 of the upright picture; null = not visible. */
data class ClubLabel(val frame: Int, val timeUs: Long, val x: Float?, val y: Float?)

/**
 * Hand-made clubhead labels, for training and checking the detector (step 4).
 * Kept in the app's own external folder (Android/data/<package>/files/labels/<clip>/):
 * labels.json plus a JPEG of every labelled frame. Real swing pictures: never commit them.
 */
class ClubLabels(context: Context, info: VideoInfo) {
    val dir: File = File(context.getExternalFilesDir(null), "labels/" + clipId(info)).apply { mkdirs() }
    private val json = File(dir, "labels.json")
    private val clipName = info.name
    private val size = "${info.width}x${info.height} rot ${info.rotationDegrees}"

    fun load(): Map<Int, ClubLabel> {
        if (!json.exists()) return emptyMap()
        val arr = JSONObject(json.readText()).getJSONArray("labels")
        return (0 until arr.length()).associate { i ->
            val o = arr.getJSONObject(i)
            val l = ClubLabel(
                o.getInt("frame"), o.getLong("timeUs"),
                if (o.isNull("x")) null else o.getDouble("x").toFloat(),
                if (o.isNull("y")) null else o.getDouble("y").toFloat(),
            )
            l.frame to l
        }
    }

    /** Writes the label and the frame picture. Returns the full set. */
    fun put(label: ClubLabel, picture: Bitmap?, all: Map<Int, ClubLabel>): Map<Int, ClubLabel> {
        val next = all + (label.frame to label)
        if (picture != null) {
            File(dir, "frame_%06d.jpg".format(label.frame)).outputStream().use {
                picture.compress(Bitmap.CompressFormat.JPEG, 95, it)
            }
        }
        write(next)
        return next
    }

    fun remove(frame: Int, all: Map<Int, ClubLabel>): Map<Int, ClubLabel> {
        File(dir, "frame_%06d.jpg".format(frame)).delete()
        val next = all - frame
        write(next)
        return next
    }

    private fun write(all: Map<Int, ClubLabel>) {
        val arr = JSONArray()
        all.values.sortedBy { it.frame }.forEach { l ->
            arr.put(
                JSONObject().put("frame", l.frame).put("timeUs", l.timeUs)
                    .put("x", l.x ?: JSONObject.NULL).put("y", l.y ?: JSONObject.NULL),
            )
        }
        val tmp = File(dir, "labels.json.tmp")
        tmp.writeText(JSONObject().put("clip", clipName).put("video", size).put("labels", arr).toString(1))
        tmp.renameTo(json)
    }

    companion object {
        /** Same clip gives the same folder, whichever way it was opened. */
        fun clipId(info: VideoInfo): String {
            val h = (info.name + "|" + info.frameCount + "|" + info.durationUs).hashCode()
            return "clip_%08x".format(h)
        }

        /** Labelled frames across all clips, for the progress count. */
        fun totalCount(context: Context): Int {
            val root = File(context.getExternalFilesDir(null), "labels")
            return root.listFiles()?.sumOf { d ->
                File(d, "labels.json").takeIf { it.exists() }?.let {
                    runCatching { JSONObject(it.readText()).getJSONArray("labels").length() }.getOrDefault(0)
                } ?: 0
            } ?: 0
        }
    }
}
