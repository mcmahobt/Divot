package io.github.mcmahobt.golfswing.storage

import io.github.mcmahobt.golfswing.club.ClubPoint
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.swing.SwingEvents
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** One swing read back from its swing.json, ready to measure again. */
class SwingData(
    val poses: Array<PoseFrame?>,
    /** Real (filmed) time per frame, microseconds. */
    val timesUs: LongArray,
    val events: SwingEvents?,
    /** Picture size as shown (rotation applied). */
    val width: Int,
    val height: Int,
)

/** Who a reference swing belongs to (a strong player the user filmed). Kept on the phone only. */
data class ReferenceInfo(
    val golfer: String,
    val level: GolferLevel,
    /** As typed, for example "2" or "+1". Empty if not given. */
    val handicap: String,
    /** The user confirmed the golfer gave written permission. */
    val consent: Boolean,
) {
    fun toJson(stamp: String): JSONObject = JSONObject()
        .put("golfer", golfer).put("level", level.name).put("handicap", handicap)
        .put("consent", consent).put("consentConfirmedAt", stamp)

    companion object {
        fun fromJson(o: JSONObject?): ReferenceInfo? {
            if (o == null) return null
            val level = runCatching { GolferLevel.valueOf(o.optString("level")) }.getOrNull() ?: return null
            return ReferenceInfo(o.optString("golfer"), level, o.optString("handicap"), o.optBoolean("consent"))
        }
    }
}

enum class GolferLevel(val label: String) {
    TOUR("Tour pro"), CLUB_PRO("Club or teaching pro"), AMATEUR("Amateur")
}

/** Reads swing.json files written by [SwingStore]. */
object SwingFile {
    fun parse(j: JSONObject): SwingData {
        val fr = j.getJSONArray("frames")
        val n = fr.length()
        val times = LongArray(n) { fr.getJSONObject(it).getLong("tUs") }
        fun arr(o: JSONObject, k: String): FloatArray = o.getJSONArray(k).let { a: JSONArray -> FloatArray(a.length()) { a.getDouble(it).toFloat() } }
        val poses = Array(n) { k ->
            val o = fr.getJSONObject(k)
            if (!o.has("wx")) null else PoseFrame(arr(o, "x"), arr(o, "y"), arr(o, "v"), arr(o, "wx"), arr(o, "wy"), arr(o, "wz")).also { p ->
                o.optJSONObject("club")?.let { c ->
                    p.club = ClubPoint(c.getDouble("x").toFloat(), c.getDouble("y").toFloat(), c.getDouble("vis").toFloat(), c.getDouble("peak").toFloat())
                }
            }
        }
        val events = j.optJSONObject("eventsUs")?.let { ev ->
            fun idx(name: String) = times.indices.minBy { abs(times[it] - ev.getLong(name)) }
            SwingEvents(idx("address"), idx("top"), idx("impact"), idx("finish"))
        }
        val rot = j.optInt("rotation", 0)
        val (w, h) = if (rot % 180 != 0) j.getInt("height") to j.getInt("width") else j.getInt("width") to j.getInt("height")
        return SwingData(poses, times, events, w, h)
    }
}
