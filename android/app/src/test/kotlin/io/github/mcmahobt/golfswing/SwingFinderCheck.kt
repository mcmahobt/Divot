package io.github.mcmahobt.golfswing

import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.swing.SwingFinder
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Real-data check of the swing finder (skipped unless SWINGFIND_INPUT is set): runs it on the
 * bodies the phone tracked, as written by debug builds (cache/debug_scan_*.json) or saved swings
 * (swing.json), and prints the swings it finds with their real times. Real data stays off the repo.
 */
class SwingFinderCheck {
    private fun arr(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }

    @Test
    fun findInPulledBodies() {
        val dir = System.getenv("SWINGFIND_INPUT")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val files = dir!!.walk().filter { it.name.startsWith("debug_scan_") || it.name == "swing.json" }.sortedBy { it.path }.toList()
        for (f in files) {
            val j = JSONObject(f.readText())
            val frames = j.getJSONArray("frames")
            val (w, h) = if (j.has("w")) j.getInt("w").toFloat() to j.getInt("h").toFloat()
            else j.optInt("width", 1080).toFloat().let { a -> j.optInt("height", 1920).toFloat().let { b -> if (j.optInt("rotation") % 180 != 0) b to a else a to b } }
            val n = frames.length()
            val t = LongArray(n) { frames.getJSONObject(it).getLong("tUs") }
            val poses = Array(n) { i ->
                val o = frames.getJSONObject(i)
                if (!o.has("x")) null else {
                    val x = arr(o.getJSONArray("x"))
                    PoseFrame(x, arr(o.getJSONArray("y")), arr(o.getJSONArray("v")), FloatArray(x.size), FloatArray(x.size), FloatArray(x.size))
                }
            }
            val why = mutableListOf<String>()
            val found = SwingFinder.find(poses, t, w, h, why)
            val name = f.relativeTo(dir).path
            println(String.format(Locale.US, "%s: %d frames, %d swing(s)", name, n, found.size))
            for (s in found) {
                val e = s.events ?: continue
                println(String.format(Locale.US, "    address %.2f  top %.2f  impact %.2f  finish %.2f  conf %.2f",
                    t[e.address] / 1e6, t[e.top] / 1e6, t[e.impact] / 1e6, t[e.finish] / 1e6, s.confidence))
            }
            why.forEach { println("    rejected: $it") }
        }
    }
}
