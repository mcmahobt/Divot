package io.github.mcmahobt.golfswing

import io.github.mcmahobt.golfswing.storage.SwingFile
import io.github.mcmahobt.golfswing.swing.Measurements
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * PC check for building pro ranges. Set PRO_INPUT to a folder of swing.json files written by the
 * phone's pro batch (ProBatch; pro clips and their data stay out of the repo). Measures each swing
 * again with today's Measurements and writes measures.csv in that folder: one row per swing and
 * number, with the "pro" fields (player, club, slow motion) for grouping. Skipped otherwise.
 */
class ProSwingsCheck {
    @Test
    fun measureProSwings() {
        val dir = System.getenv("PRO_INPUT")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val rows = StringBuilder("id,player,sex,club,slow,fps,key,value,confidence\n")
        val marks = StringBuilder("id,up,dn,upX,upY,upFilled,dnX,dnY,dnFilled,ballX,ballY,handsX,handsY\n")
        var swings = 0
        dir!!.walk().filter { it.name == "swing.json" }.sortedBy { it.path }.forEach { f ->
            val j = JSONObject(f.readText())
            val pro = j.optJSONObject("pro") ?: return@forEach
            val d = SwingFile.parse(j)
            val e = d.events ?: return@forEach
            val fps = if (d.timesUs.size > 1) (d.timesUs.size - 1) / ((d.timesUs.last() - d.timesUs.first()) / 1e6) else 0.0
            val (list, mk) = Measurements.measureWithMarks(d.poses, d.timesUs, d.width.toFloat(), d.height.toFloat(), e)
            if (mk != null) {
                fun p(v: Any?) = v?.toString() ?: ""
                marks.append(listOf(
                    pro.getString("id"), p(mk.up), p(mk.dn), p(mk.clubUp?.x), p(mk.clubUp?.y), mk.clubUpFilled,
                    p(mk.clubDn?.x), p(mk.clubDn?.y), mk.clubDnFilled, p(mk.ball?.x), p(mk.ball?.y),
                    p(mk.handsAddress?.x), p(mk.handsAddress?.y),
                ).joinToString(",")).append('\n')
            }
            swings++
            fun q(s: String) = "\"" + s.replace("\"", "'") + "\""
            for (m in list) {
                rows.append(listOf(
                    pro.getString("id"), q(pro.optString("player")), pro.optString("sex"), pro.optString("club"),
                    pro.optInt("slow"), "%.2f".format(fps), m.key, "%.4f".format(m.value), m.confidence.name,
                ).joinToString(",")).append('\n')
            }
        }
        File(dir, "measures.csv").writeText(rows.toString())
        // Where the club plane numbers were read (frame index, picture units as the app stores them).
        File(dir, "marks.csv").writeText(marks.toString())
        println("ProSwingsCheck: $swings swings measured, written to ${File(dir, "measures.csv")}")
    }
}
