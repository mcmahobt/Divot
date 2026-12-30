package io.github.mcmahobt.golfswing

import io.github.mcmahobt.golfswing.club.ClubDepth
import io.github.mcmahobt.golfswing.club.ClubPoint
import io.github.mcmahobt.golfswing.club.ClubTrack
import io.github.mcmahobt.golfswing.pose.BodyProfile
import io.github.mcmahobt.golfswing.pose.Cleanup3D
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.swing.SwingEvents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * PC check of the 3D view's data. Set GOLF3D_INPUT to a folder holding swing_N/swing.json
 * files pulled from the phone (real swings: keep them out of the repo). Writes swing3d.json
 * next to each: cleaned body, clubhead offsets and ball, as the 3D view gets them.
 * Skipped when GOLF3D_INPUT is not set.
 */
class Swing3DCheck {
    @Test
    fun writeSwing3D() {
        val dir = System.getenv("GOLF3D_INPUT")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val heightM = System.getenv("GOLF3D_HEIGHT_M")?.toFloatOrNull()
        dir!!.walk().filter { it.name == "swing.json" }.forEach { run(it, heightM) }
    }

    private fun FloatArray.ja() = JSONArray(this.toList())

    private fun run(file: File, heightM: Float?) {
        val j = JSONObject(file.readText())
        val fr = j.getJSONArray("frames")
        val n = fr.length()
        val times = LongArray(n) { fr.getJSONObject(it).getLong("tUs") }
        fun arr(o: JSONObject, k: String) = o.getJSONArray(k).let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } }
        val poses = (0 until n).map { k ->
            val o = fr.getJSONObject(k)
            if (!o.has("wx")) null else PoseFrame(arr(o, "x"), arr(o, "y"), arr(o, "v"), arr(o, "wx"), arr(o, "wy"), arr(o, "wz")).also { p ->
                o.optJSONObject("club")?.let { c -> p.club = ClubPoint(c.getDouble("x").toFloat(), c.getDouble("y").toFloat(), c.getDouble("vis").toFloat(), c.getDouble("peak").toFloat()) }
            }
        }
        val ev = j.getJSONObject("eventsUs")
        fun idx(name: String) = times.indices.minBy { kotlin.math.abs(times[it] - ev.getLong(name)) }
        val events = SwingEvents(idx("address"), idx("top"), idx("impact"), idx("finish"))
        val rot = j.optInt("rotation", 0)
        val (w, h) = if (rot % 180 != 0) j.getInt("height") to j.getInt("width") else j.getInt("width") to j.getInt("height")
        val profile = heightM?.let { BodyProfile(it, 75f, false) }

        val t0 = System.nanoTime()
        val r = Cleanup3D.clean(poses, times, events.address, profile, w, h)
        val t1 = System.nanoTime()
        val track = ClubTrack.track(poses.map { it?.club }, times, w.toFloat() / h, times[events.impact])
        val off = ClubDepth.offsets(poses, track, times, events, 0, w, h)
        val cleaned = r.asPoses(poses)
        val fv = ClubDepth.forView(off, track, times, events.address, events.impact, cleaned, r.scale, w.toFloat() / h, r.pitch)

        val out = JSONObject()
        out.put("scale", r.scale.toDouble()).put("pitchDeg", Math.toDegrees(r.pitch.toDouble())).put("estHeightM", r.estimatedHeightM.toDouble())
            .put("cleanMs", (t1 - t0) / 1e6)
            .put("ball", fv.ball?.ja()).put("start", fv.start)
            .put("events", JSONObject().put("address", events.address).put("top", events.top).put("impact", events.impact).put("finish", events.finish))
        val frames = JSONArray()
        for (k in 0 until n) {
            val o = JSONObject().put("tUs", times[k])
            cleaned[k]?.let { p -> o.put("x", p.worldX.ja()).put("y", p.worldY.ja()).put("z", p.worldZ.ja()).put("c", p.visibility.ja()) }
            fv.off.getOrNull(k)?.let { c -> o.put("club", c.ja()) }
            frames.put(o)
        }
        out.put("frames", frames)
        File(file.parentFile, "swing3d.json").writeText(out.toString())
        println("${file.parentFile.name}: ${n} frames, cleanup ${"%.1f".format((t1 - t0) / 1e6)} ms, scale ${r.scale}")
        val ms = io.github.mcmahobt.golfswing.swing.Measurements.measure(poses.toTypedArray(), times, w.toFloat(), h.toFloat(), events)
        println("    " + ms.joinToString("  ") { "${it.key}=${"%.2f".format(it.value)}" })
    }
}
