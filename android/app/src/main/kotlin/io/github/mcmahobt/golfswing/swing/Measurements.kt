package io.github.mcmahobt.golfswing.swing

import io.github.mcmahobt.golfswing.pose.PoseFrame
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sqrt

enum class Confidence { HIGH, MEDIUM, LOW }

/** One recorded number. No pro range here: ranges must come from sourced pro data later. */
data class Measurement(
    val key: String,
    val label: String,
    val value: Double,
    val unit: String,
    val confidence: Confidence,
    /** What it means, in plain words. */
    val note: String,
)

/**
 * Measurements for one swing from the 2D video landmarks (brief: score from
 * the video, not the 3D view). Down-the-line camera assumed. Distances are in
 * percent of torso length (shoulders to hips at address) until the golfer's
 * height is known. Only items on the brief's "OK to score" list.
 * Club path and plane need clubhead tracking (step 4); "hands path" is a
 * body-only stand-in until then.
 */
object Measurements {

    private class Pt(val x: Double, val y: Double)

    fun measure(poses: Array<PoseFrame?>, t: LongArray, w: Float, h: Float, e: SwingEvents): List<Measurement> {
        val a = poses.getOrNull(e.address) ?: return emptyList()
        val top = poses.getOrNull(e.top) ?: return emptyList()
        val imp = poses.getOrNull(e.impact) ?: return emptyList()
        fun p(f: PoseFrame, i: Int) = Pt(f.x[i] * w.toDouble(), f.y[i] * h.toDouble())
        fun mid(f: PoseFrame, i: Int, j: Int) = Pt((f.x[i] + f.x[j]) / 2.0 * w, (f.y[i] + f.y[j]) / 2.0 * h)
        fun vis(f: PoseFrame, vararg ids: Int) = ids.minOf { f.visibility[it] }
        fun conf(v: Float) = when { v >= 0.8f -> Confidence.HIGH; v >= 0.5f -> Confidence.MEDIUM; else -> Confidence.LOW }
        fun lower(c1: Confidence, c2: Confidence) = if (c1.ordinal >= c2.ordinal) c1 else c2

        val torso = dist(mid(a, 11, 12), mid(a, 23, 24))
        if (torso < 1) return emptyList()

        // Which way the golfer faces in the picture (toward the ball): toes ahead of heels.
        val toeDx = (a.x[31] + a.x[32] - a.x[29] - a.x[30]) / 2.0
        val noseDx = a.x[0] - (a.x[23] + a.x[24]) / 2.0
        val dir = if (abs(toeDx) > 0.005) sign(toeDx) else sign(noseDx)
        val dirConf = if (abs(toeDx) > 0.005) conf(vis(a, 29, 30, 31, 32)) else Confidence.LOW

        val out = mutableListOf<Measurement>()

        // Tempo. Timing error is about one frame at each end.
        val back = (t[e.top] - t[e.address]) / 1e6
        val down = (t[e.impact] - t[e.top]) / 1e6
        val frameS = if (t.size > 1) (t.last() - t.first()) / 1e6 / (t.size - 1) else 0.033
        val tempoConf = when {
            frameS / down < 0.05 -> Confidence.HIGH
            frameS / down < 0.12 -> Confidence.MEDIUM
            else -> Confidence.LOW
        }
        out += Measurement("backswingS", "Backswing time", back, "s", tempoConf, "Address to top.")
        out += Measurement("downswingS", "Downswing time", down, "s", tempoConf, "Top to impact.")
        if (down > 0) {
            out += Measurement(
                "tempoRatio", "Tempo ratio", back / down, ": 1", tempoConf,
                "Backswing time divided by downswing time. At 30 fps each time can be off by a frame.",
            )
        }

        // Posture at address.
        val tiltA = spineTilt(mid(a, 11, 12), mid(a, 23, 24))
        out += Measurement(
            "spineTiltAddress", "Spine tilt at address", tiltA, "deg", conf(vis(a, 11, 12, 23, 24)),
            "Forward bend of the line from hips to shoulders, from vertical.",
        )
        val kneeL = angle(p(a, 23), p(a, 25), p(a, 27))
        val kneeR = angle(p(a, 24), p(a, 26), p(a, 28))
        val vL = vis(a, 23, 25, 27); val vR = vis(a, 24, 26, 28)
        val knee = if (vL + vR > 0) (kneeL * vL + kneeR * vR) / (vL + vR) else (kneeL + kneeR) / 2
        out += Measurement(
            "kneeFlexAddress", "Knee bend at address", 180 - knee, "deg", conf(maxOf(vL, vR)),
            "How far the knees bend from straight (0 = straight legs).",
        )

        // Keeping posture: spine tilt change from address to impact.
        val tiltI = spineTilt(mid(imp, 11, 12), mid(imp, 23, 24))
        out += Measurement(
            "spineTiltChange", "Spine tilt change, address to impact", tiltI - tiltA, "deg",
            lower(conf(vis(a, 11, 12, 23, 24)), conf(vis(imp, 11, 12, 23, 24))),
            "Negative means standing up through the ball.",
        )

        // Early extension: hips moving toward the ball by impact.
        val hipMove = (mid(imp, 23, 24).x - mid(a, 23, 24).x) * dir / torso * 100
        out += Measurement(
            "earlyExtension", "Hips toward ball, address to impact", hipMove, "% torso",
            lower(conf(minOf(vis(a, 23, 24), vis(imp, 23, 24))), dirConf),
            "Positive means the hips moved toward the ball (early extension).",
        )

        // Hands path stand-in for over-the-top: hand position (toward the ball, from the hips)
        // when the hands pass shoulder height going up and coming down.
        val up = crossing(poses, h, e.address, e.top, rising = true)
        val dn = crossing(poses, h, e.top, e.impact, rising = false)
        if (up != null && dn != null) {
            fun handOut(i: Int): Double {
                val f = poses[i]!!
                return ((f.x[15] + f.x[16]) / 2.0 * w - (f.x[23] + f.x[24]) / 2.0 * w) * dir / torso * 100
            }
            val diff = handOut(dn) - handOut(up)
            val v = minOf(poses[up]!!.let { vis(it, 15, 16) }, poses[dn]!!.let { vis(it, 15, 16) })
            out += Measurement(
                "handsOutsideDownswing", "Hands outside on the way down", diff, "% torso",
                lower(lower(conf(v), dirConf), Confidence.MEDIUM),
                "At shoulder height, how much farther toward the ball the hands are coming down than going up. " +
                    "Positive suggests over the top. Body-only stand-in until clubhead tracking.",
            )
        }

        // Hands height at the top (length of backswing, body only).
        val handTop = ((top.y[23] + top.y[24]) / 2.0 - (top.y[15] + top.y[16]) / 2.0) * h / torso * 100
        out += Measurement(
            "handsHeightTop", "Hands height at top", handTop, "% torso", conf(vis(top, 15, 16, 23, 24)),
            "Hands above the hips at the top, in torso lengths times 100.",
        )
        return out
    }

    fun toJson(list: List<Measurement>): JSONArray = JSONArray().also { arr ->
        list.forEach {
            arr.put(
                JSONObject().put("key", it.key).put("value", it.value).put("unit", it.unit)
                    .put("confidence", it.confidence.name),
            )
        }
    }

    private fun dist(p: Pt, q: Pt) = hypot(p.x - q.x, p.y - q.y)

    /** Degrees from vertical of the hips-to-shoulders line (image y grows downward). */
    private fun spineTilt(sh: Pt, hip: Pt) = Math.toDegrees(atan2(abs(sh.x - hip.x), hip.y - sh.y))

    /** Angle at b, in degrees. */
    private fun angle(a: Pt, b: Pt, c: Pt): Double {
        val ux = a.x - b.x; val uy = a.y - b.y; val vx = c.x - b.x; val vy = c.y - b.y
        val d = sqrt(ux * ux + uy * uy) * sqrt(vx * vx + vy * vy)
        if (d == 0.0) return 180.0
        return Math.toDegrees(acos(((ux * vx + uy * vy) / d).coerceIn(-1.0, 1.0)))
    }

    /** First frame in [from, to] where the hands pass shoulder height in the given direction. */
    private fun crossing(poses: Array<PoseFrame?>, h: Float, from: Int, to: Int, rising: Boolean): Int? {
        var prev: Double? = null
        for (i in from..to) {
            val f = poses.getOrNull(i) ?: continue
            val above = ((f.y[11] + f.y[12]) / 2.0 - (f.y[15] + f.y[16]) / 2.0) * h // positive = hands above shoulders
            if (prev != null) {
                if (rising && prev < 0 && above >= 0) return i
                if (!rising && prev > 0 && above <= 0) return i
            }
            prev = above
        }
        return null
    }
}
