package io.github.mcmahobt.golfswing

import io.github.mcmahobt.golfswing.storage.SwingFile
import io.github.mcmahobt.golfswing.swing.Measurements
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * PC check of the clubhead sanity check (ClubCheck). Set CLUBCHECK_INPUT to a folder of swing.json
 * files (real swings stay out of the repo); prints which swings have their club numbers marked as
 * a wrong track. Skipped otherwise.
 */
class ClubCheckCheck {
    @Test
    fun listWrongTracks() {
        val dir = System.getenv("CLUBCHECK_INPUT")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        dir!!.walk().filter { it.name == "swing.json" }.sortedBy { it.path }.forEach { f ->
            val d = SwingFile.parse(JSONObject(f.readText()))
            val e = d.events ?: return@forEach
            val list = Measurements.measureWithMarks(d.poses, d.timesUs, d.width.toFloat(), d.height.toFloat(), e).first
            val wrong = list.any { it.reason.startsWith("The clubhead track looked wrong") }
            println("ClubCheck ${f.parentFile.name}: ${if (wrong) "WRONG" else "ok"} tempo=${list.firstOrNull { it.key == "tempoRatio" }?.let { "%.2f %s".format(it.value, it.confidence) }}")
        }
    }
}
