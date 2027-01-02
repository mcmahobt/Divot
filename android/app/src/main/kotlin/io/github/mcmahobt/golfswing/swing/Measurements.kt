package io.github.mcmahobt.golfswing.swing

import io.github.mcmahobt.golfswing.club.ClubDepth
import io.github.mcmahobt.golfswing.club.ClubTrack
import io.github.mcmahobt.golfswing.club.TrackedClub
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

/** One recorded number. Pro ranges are looked up separately ([ProRanges]), always sourced. */
data class Measurement(
    val key: String,
    val label: String,
    val value: Double,
    val unit: String,
    val confidence: Confidence,
    /** What it means, in plain words. */
    val note: String,
    /** Why the confidence is what it is, in plain words ("" if not given). */
    val reason: String = "",
)

/** A point on the upright picture, 0..1 of its width and height. */
data class P2(val x: Float, val y: Float)

/**
 * Where on the picture a swing's numbers were measured, so the review can draw them on the film
 * exactly as measured. Frame indices are into the clip's frames (as [SwingEvents]).
 */
data class MeasureMarks(
    /** Hands' address (posture numbers) and impact. */
    val address: Int,
    val impact: Int,
    /** Tempo moments from the clubhead: starts back, changes direction at the top. Null = timed from the hands. */
    val clubStart: Int?,
    val clubTop: Int?,
    /** Plane line at address: the ball (clubhead) and the hands. */
    val ball: P2?,
    val handsAddress: P2?,
    /** Hands a third of the way from hips to lead shoulder, going back and coming down, and the clubhead there. */
    val up: Int?,
    val dn: Int?,
    val clubUp: P2?,
    val clubDn: P2?,
    val clubUpFilled: Boolean,
    val clubDnFilled: Boolean,
    /** Middle of the hips at address and impact, middle of the shoulders at address and impact. */
    val hipAddress: P2,
    val hipImpact: P2,
    val shoulderAddress: P2,
    val shoulderImpact: P2,
    /** +1 if the ball is toward larger x on the picture, else -1. */
    val toward: Int,
)

/** Collects [MeasureMarks] while measuring. */
private class MarksSink {
    var clubStart: Int? = null; var clubTop: Int? = null
    var ball: P2? = null; var hands: P2? = null
    var up: Int? = null; var dn: Int? = null
    var clubUp: P2? = null; var clubDn: P2? = null
    var upFilled = false; var dnFilled = false
    var hipA: P2? = null; var hipI: P2? = null; var shA: P2? = null; var shI: P2? = null
    var toward = 1
    var address: Int? = null
    var impact: Int? = null
    fun build(e: SwingEvents): MeasureMarks? {
        return MeasureMarks(
            address ?: e.address, impact ?: e.impact, clubStart, clubTop, ball, hands, up, dn, clubUp, clubDn, upFilled, dnFilled,
            hipA ?: return null, hipI ?: return null, shA ?: return null, shI ?: return null, toward,
        )
    }
}

/**
 * Measurements for one swing from the 2D video landmarks (brief: score from
 * the video, not the 3D view). Down-the-line camera assumed. Distances are in
 * percent of torso length (shoulders to hips at address) until the golfer's
 * height is known. Only items on the brief's "OK to score" list.
 * Club plane, over-the-top and path come from the tracked clubhead; the
 * body-only "hands outside" stand-in is used only when there is no clubhead.
 */
object Measurements {

    private class Pt(val x: Double, val y: Double)

    fun measure(poses: Array<PoseFrame?>, t: LongArray, w: Float, h: Float, e: SwingEvents): List<Measurement> =
        analyze(poses, t, w, h, e, null)

    /** As [measure], plus where on the picture each number was measured (null if it could not be measured). */
    fun measureWithMarks(poses: Array<PoseFrame?>, t: LongArray, w: Float, h: Float, e: SwingEvents): Pair<List<Measurement>, MeasureMarks?> {
        val sink = MarksSink()
        val list = analyze(poses, t, w, h, e, sink)
        return list to (if (list.isEmpty()) null else sink.build(e))
    }

    private fun analyze(poses: Array<PoseFrame?>, t: LongArray, w: Float, h: Float, e0: SwingEvents, sink: MarksSink?): List<Measurement> {
        val run = clubRun(poses, t, w, h, e0)
        // A clubhead track that followed something else (see ClubCheck) is not used to judge anything.
        // Checked over the whole drawn trace (to 300 ms after the finish): a person walking through
        // often shows up after impact, beyond the part the numbers use.
        val clubWrong = run != null && run.from < e0.address && run.let { r ->
            val to2 = (e0.finish until poses.size).lastOrNull { t[it] - t[e0.finish] <= 300_000L } ?: r.to
            val times = LongArray(to2 - r.from + 1) { t[r.from + it] }
            val wide = ClubTrack.track((r.from..to2).map { poses[it]?.club }, times, w / h, t[e0.impact])
            io.github.mcmahobt.golfswing.club.ClubCheck.check(wide, (r.from..to2).map { poses[it] }, w / h, e0.address - r.from).wrong
        }
        val list = analyzeWith(poses, t, w, h, e0, sink, run)
        if (!clubWrong) return list
        val why = "The clubhead track looked wrong on this swing (it jumped or went farther from the hands than a club can reach, " +
            "for example when someone walks through the picture), so club numbers are not judged."
        val byClub = setOf("backswingS", "downswingS", "tempoRatio", "clubPlaneBack", "clubPlaneDown", "overTheTop", "clubPath")
        return list.map { if (it.key in byClub) it.copy(confidence = Confidence.LOW, reason = why) else it }
    }

    private fun analyzeWith(poses: Array<PoseFrame?>, t: LongArray, w: Float, h: Float, e0: SwingEvents, sink: MarksSink?, run: ClubRun?): List<Measurement> {
        // Impact where the clubhead reaches the ball, not where the hands bottom out (2026-12-31).
        val e = run?.impact?.let { e0.copy(impact = it) } ?: e0
        sink?.impact = e.impact
        // Posture at address is read where the clubhead starts back (the golfer is still set up).
        // The swing finder's address is when the hands start moving, 180 to 320 ms later on the
        // range clips, which is already in the takeaway (changed 2026-12-30).
        val ia = run?.start?.takeIf { poses.getOrNull(it) != null } ?: e.address
        val a = poses.getOrNull(ia) ?: return emptyList()
        sink?.address = ia
        val top = poses.getOrNull(e.top) ?: return emptyList()
        val imp = poses.getOrNull(e.impact) ?: return emptyList()
        fun p(f: PoseFrame, i: Int) = Pt(f.x[i] * w.toDouble(), f.y[i] * h.toDouble())
        fun mid(f: PoseFrame, i: Int, j: Int) = Pt((f.x[i] + f.x[j]) / 2.0 * w, (f.y[i] + f.y[j]) / 2.0 * h)
        fun vis(f: PoseFrame, vararg ids: Int) = ids.minOf { f.visibility[it] }
        fun conf(v: Float) = when { v >= 0.8f -> Confidence.HIGH; v >= 0.5f -> Confidence.MEDIUM; else -> Confidence.LOW }
        fun lower(c1: Confidence, c2: Confidence) = if (c1.ordinal >= c2.ordinal) c1 else c2

        val torso = dist(mid(a, 11, 12), mid(a, 23, 24))
        if (torso < 1) return emptyList()
        fun norm(p: Pt) = P2((p.x / w).toFloat(), (p.y / h).toFloat())
        // The point that sets a confidence: the lowest part, or [ok] when every part is high.
        fun reasonOf(ok: String, vararg parts: Pair<Confidence, String>): String =
            parts.maxByOrNull { it.first.ordinal }?.takeIf { it.first != Confidence.HIGH }?.second ?: ok

        // Which way the golfer faces in the picture (toward the ball): toes ahead of heels.
        val toeDx = (a.x[31] + a.x[32] - a.x[29] - a.x[30]) / 2.0
        val noseDx = a.x[0] - (a.x[23] + a.x[24]) / 2.0
        val dir = if (abs(toeDx) > 0.005) sign(toeDx) else sign(noseDx)
        val dirConf = if (abs(toeDx) > 0.005) conf(vis(a, 29, 30, 31, 32)) else Confidence.LOW
        val dirWhy = if (abs(toeDx) > 0.005) "Which way you face comes from your feet, and they are partly hidden."
        else "Which way you face is a guess: your feet were not clear."
        sink?.apply {
            toward = if (dir < 0) -1 else 1
            hipA = norm(mid(a, 23, 24)); hipI = norm(mid(imp, 23, 24))
            shA = norm(mid(a, 11, 12)); shI = norm(mid(imp, 11, 12))
        }

        val out = mutableListOf<Measurement>()

        // Tempo, timed by the clubhead as in the pro data it is compared with (shaft sensors:
        // start = club starts moving, top = club changes direction). On the range clips the
        // hands start back 180 to 320 ms after the clubhead, so timing from the hands made the
        // backswing look about 40% shorter (ratios 1.3 to 1.8 instead of 2.6 to 3.3).
        // Timing error is about one frame at each end.
        val byClub = run?.start != null && run.top != null
        val t0 = if (byClub) run!!.start!! else e.address
        val tTop = if (byClub) run!!.top!! else e.top
        val back = (t[tTop] - t[t0]) / 1e6
        val down = (t[e.impact] - t[tTop]) / 1e6
        val frameS = if (t.size > 1) (t.last() - t.first()) / 1e6 / (t.size - 1) else 0.033
        val tempoConf = when {
            !byClub -> Confidence.LOW
            frameS / down < 0.05 -> Confidence.HIGH
            frameS / down < 0.12 -> Confidence.MEDIUM
            else -> Confidence.LOW
        }
        if (byClub) { sink?.clubStart = t0; sink?.clubTop = tTop }
        val tempoWhy = when {
            !byClub -> "The clubhead was not seen still before the takeaway or at the top, so this is timed from the hands."
            tempoConf == Confidence.HIGH -> String.format(java.util.Locale.US, "Clubhead seen still at the start and turning at the top, %.0f fps.", 1 / frameS)
            else -> String.format(java.util.Locale.US, "At %.0f fps each time can be off by a frame.", 1 / frameS)
        }
        val how = if (byClub) "" else " Clubhead not seen still before the takeaway or at the top: timed from the hands " +
            "instead, which starts later, so the backswing reads short and does not match the pro data."
        out += Measurement("backswingS", "Backswing time", back, "s", tempoConf,
            "From when the clubhead starts back to when it changes direction at the top.$how", tempoWhy)
        out += Measurement("downswingS", "Downswing time", down, "s", tempoConf,
            "From the clubhead changing direction at the top to impact.$how", tempoWhy)
        if (down > 0) {
            out += Measurement(
                "tempoRatio", "Tempo ratio", back / down, ": 1", tempoConf,
                "Backswing time divided by downswing time. At 30 fps each time can be off by a frame.$how",
                tempoWhy,
            )
        }

        // Posture at address.
        val tiltA = spineTilt(mid(a, 11, 12), mid(a, 23, 24))
        out += Measurement(
            "spineTiltAddress", "Spine tilt at address", tiltA, "deg", conf(vis(a, 11, 12, 23, 24)),
            "Forward bend of the line from hips to shoulders, from vertical.",
            reasonOf("Hips and shoulders clearly seen.", conf(vis(a, 11, 12, 23, 24)) to "Hips or shoulders partly hidden at address."),
        )
        val kneeL = angle(p(a, 23), p(a, 25), p(a, 27))
        val kneeR = angle(p(a, 24), p(a, 26), p(a, 28))
        val vL = vis(a, 23, 25, 27); val vR = vis(a, 24, 26, 28)
        val knee = if (vL + vR > 0) (kneeL * vL + kneeR * vR) / (vL + vR) else (kneeL + kneeR) / 2
        out += Measurement(
            "kneeFlexAddress", "Knee bend at address", 180 - knee, "deg", conf(maxOf(vL, vR)),
            "How far the knees bend from straight (0 = straight legs).",
            reasonOf("Legs clearly seen.", conf(maxOf(vL, vR)) to "Legs partly hidden at address."),
        )

        // Keeping posture: spine tilt change from address to impact.
        val tiltI = spineTilt(mid(imp, 11, 12), mid(imp, 23, 24))
        out += Measurement(
            "spineTiltChange", "Spine tilt change, address to impact", tiltI - tiltA, "deg",
            lower(conf(vis(a, 11, 12, 23, 24)), conf(vis(imp, 11, 12, 23, 24))),
            "Negative means standing up through the ball.",
            reasonOf(
                "Hips and shoulders clearly seen.",
                conf(vis(a, 11, 12, 23, 24)) to "Hips or shoulders partly hidden at address.",
                conf(vis(imp, 11, 12, 23, 24)) to "Hips or shoulders partly hidden at impact.",
            ),
        )

        // Early extension: hips moving toward the ball by impact.
        val hipMove = (mid(imp, 23, 24).x - mid(a, 23, 24).x) * dir / torso * 100
        out += Measurement(
            "earlyExtension", "Hips toward ball, address to impact", hipMove, "% torso",
            lower(conf(minOf(vis(a, 23, 24), vis(imp, 23, 24))), dirConf),
            "Positive means the hips moved toward the ball (early extension).",
            reasonOf("Hips and feet clearly seen.", conf(minOf(vis(a, 23, 24), vis(imp, 23, 24))) to "Hips partly hidden at address or impact.", dirConf to dirWhy),
        )

        val club = if (run == null) emptyList() else clubMeasures(poses, t, w, h, e, torso, dir, dirConf, dirWhy, run, sink)
        out += club
        // Hands path stand-in for over-the-top (only when the clubhead was not tracked): hand position (toward the ball, from the hips)
        // when the hands pass shoulder height going up and coming down.
        val up = crossing(poses, h, e.address, e.top, rising = true)
        val dn = crossing(poses, h, e.top, e.impact, rising = false)
        if (club.isEmpty() && up != null && dn != null) {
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
            reasonOf("Hands and hips clearly seen.", conf(vis(top, 15, 16, 23, 24)) to "Hands or hips partly hidden at the top."),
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

    /**
     * Club plane and path from the tracked clubhead in the video (down-the-line).
     * Plane line = shaft line at address: from the clubhead (ball) through the
     * hands. Distances from it in % torso, positive = outside (farther from the
     * golfer, above the line in the picture), negative = inside (under it).
     */
    private class ClubRun(val from: Int, val to: Int, val tr: Array<TrackedClub?>, val start: Int?, val top: Int?, val impact: Int?)

    /**
     * Tracked clubhead from 600 ms before the hands start back to just after impact, with the
     * moment it starts back (last frame it sat still for 100 ms, see [ClubDepth.stillBefore]) and
     * the top (the middle of its slow stretch where it changes direction, searched from 200 ms
     * before to 120 ms after the hands' highest point). The old single-slowest-frame top was
     * checked by eye on two 7-iron swings; this one moves it up to about 25 ms, not re-checked.
     */
    private fun clubRun(poses: Array<PoseFrame?>, t: LongArray, w: Float, h: Float, e: SwingEvents): ClubRun? {
        val from = (0 until e.address).firstOrNull { t[e.address] - t[it] <= 600_000L } ?: e.address
        val to = (e.impact + 30).coerceAtMost(poses.size - 1)
        if (to <= from) return null
        val times = LongArray(to - from + 1) { t[from + it] }
        val tr = ClubTrack.track((from..to).map { poses[it]?.club }, times, w / h, t[e.impact])
        if (tr.all { it == null }) return null
        val still = ClubDepth.stillBefore(tr, times, e.address - from, w / h)
        val start = if (still >= 0) still + from else null
        // Speed per frame in the search window; the club often pauses at the top, so the slowest
        // single frame can jump 30 to 50 ms between near-equal lows. Take the middle of the slow
        // stretch instead (frames within 30% of the slowest, next to it).
        val speed = HashMap<Int, Double>()
        for (i in (from + 1) until to) {
            if (t[i] - t[e.top] !in -200_000L..120_000L) continue
            val a = tr[i - 1 - from]; val b = tr[i + 1 - from]; val c = tr[i - from]
            if (a == null || b == null || c == null || c.estimated) continue
            speed[i] = hypot((b.x - a.x) * w.toDouble(), (b.y - a.y) * h.toDouble()) / ((t[i + 1] - t[i - 1]) / 1e6)
        }
        val slowest = speed.minByOrNull { it.value }
        val top = slowest?.let { (k, v) ->
            var lo = k; var hi = k
            while (speed[lo - 1]?.let { it <= v * 1.3 } == true) lo--
            while (speed[hi + 1]?.let { it <= v * 1.3 } == true) hi++
            (lo + hi) / 2
        }
        val impact = if (still >= 0) ClubTrack.impactAtBall(tr, times, e.impact - from, tr[still], w / h) + from else null
        return ClubRun(from, to, tr, start, top, impact)
    }

    private fun clubMeasures(
        poses: Array<PoseFrame?>, t: LongArray, w: Float, h: Float, e: SwingEvents,
        torso: Double, dir: Double, dirConf: Confidence, dirWhy: String, run: ClubRun, sink: MarksSink?,
    ): List<Measurement> {
        val from = run.from; val to = run.to; val tr = run.tr
        fun club(i: Int): Pt? = tr.getOrNull(i - from)?.let { Pt(it.x * w.toDouble(), it.y * h.toDouble()) }
        fun estimated(i: Int) = tr.getOrNull(i - from)?.estimated ?: true
        fun hands(i: Int): Pt? = poses.getOrNull(i)?.let { f ->
            Pt(HANDS.sumOf { f.x[it].toDouble() } / 4 * w, HANDS.sumOf { f.y[it].toDouble() } / 4 * h)
        }
        // Ball and hands at the settled address: the 160 ms before the clubhead starts back (by
        // time, so it means the same at any frame rate). Without that moment, 170 to 12 ms before
        // the hands start back, when the clubhead may already be moving.
        val s0 = run.start
        val pre = (from until e.address).filter {
            (if (s0 != null) t[s0] - t[it] in 0L..160_000L else t[e.address] - t[it] in 12_000L..170_000L) &&
                club(it) != null && hands(it) != null
        }
        if (pre.size < 3) return emptyList()
        fun med(v: List<Double>) = v.sorted()[v.size / 2]
        val ball = Pt(med(pre.map { club(it)!!.x }), med(pre.map { club(it)!!.y }))
        val hA = Pt(med(pre.map { hands(it)!!.x }), med(pre.map { hands(it)!!.y }))
        val len = dist(ball, hA)
        if (len < 1) return emptyList()
        sink?.ball = P2((ball.x / w).toFloat(), (ball.y / h).toFloat())
        sink?.hands = P2((hA.x / w).toFloat(), (hA.y / h).toFloat())
        val ux = (hA.x - ball.x) / len; val uy = (hA.y - ball.y) / len
        var nx = -uy; var ny = ux
        if (nx * dir < 0) { nx = -nx; ny = -ny }
        fun off(p: Pt) = ((p.x - ball.x) * nx + (p.y - ball.y) * ny) / torso * 100
        // Hands a third of the way from hip height up to the lead shoulder, going back and coming
        // down (between P2 and P3, and P5 and P6). Until 2027-01-01 this was hip height, where a
        // pro's club often points at the camera and hides behind the hands; at the lead shoulder
        // (lead arm parallel) the club points straight up and often leaves the picture. On the 77
        // GolfDB pro swings a third of the way up had the clubhead clear of the hands and in the
        // picture most often (58 of 77 going back, 63 coming down, v3 model).
        val lead = if (dir > 0) 11 else 12  // golfer's left shoulder for a right-hander
        fun levelCross(a: Int, b: Int, rising: Boolean): Int? {
            var prev: Double? = null
            for (i in a..b) {
                val f = poses.getOrNull(i) ?: continue
                val hip = (f.y[23] + f.y[24]) / 2.0
                val level = (hip + (f.y[lead] - hip) / 3.0) * h
                val above = level - hands(i)!!.y // positive = hands above the level
                if (prev != null && club(i) != null) {
                    if (rising && prev < 0 && above >= 0) return i
                    if (!rising && prev > 0 && above <= 0) return i
                }
                prev = above
            }
            return null
        }
        val out = mutableListOf<Measurement>()
        val fps = ClubTrack.fps(t, from, to)
        val slow = fps < ClubTrack.MIN_FULL_FPS
        val slowNote = if (slow) String.format(java.util.Locale.US, " Low frame rate (%.0f fps): the club moves far between frames, so this is an estimate.", fps) else ""
        val angle = Math.toDegrees(atan2(ball.y - hA.y, abs(hA.x - ball.x)))
        out += Measurement(
            "clubPlaneAngle", "Shaft angle at address", angle, "deg", lower(Confidence.HIGH, dirConf),
            "Angle of the shaft from the ground in the picture. This line is the plane line below.",
            if (dirConf == Confidence.HIGH) "Clubhead and hands clearly seen at address." else dirWhy,
        )
        val up = levelCross(from, e.top, rising = true)
        val dn = levelCross(e.top, e.impact, rising = false)
        sink?.up = up; sink?.dn = dn
        up?.let { i -> club(i)?.let { sink?.clubUp = P2((it.x / w).toFloat(), (it.y / h).toFloat()) }; sink?.upFilled = estimated(i) }
        dn?.let { i -> club(i)?.let { sink?.clubDn = P2((it.x / w).toFloat(), (it.y / h).toFloat()) }; sink?.dnFilled = estimated(i) }
        fun c(i: Int) = lower(if (estimated(i) || slow) Confidence.LOW else Confidence.MEDIUM, dirConf)
        // Why: the weakest part. Seen clubheads are still MEDIUM: measured on the flat picture.
        fun cWhy(vararg pts: Pair<Int, String>): String {
            if (slow) return String.format(java.util.Locale.US, "Low frame rate (%.0f fps): the club moves far between frames.", fps)
            pts.firstOrNull { estimated(it.first) }?.let { return "${it.second}, the clubhead was hidden, so the tracker filled in its spot." }
            if (dirConf != Confidence.HIGH) return dirWhy
            return "Measured on the flat picture, so a camera a little off the target line moves it."
        }
        if (up != null) out += Measurement(
            "clubPlaneBack", "Clubhead vs plane line, going back", off(club(up)!!), "% torso", c(up),
            "When the hands are just above hip height on the backswing (hands a third of the way from hips to lead shoulder). Negative = under the line (inside), positive = above (outside)." + slowNote,
            cWhy(up to "Going back"),
        )
        if (dn != null) out += Measurement(
            "clubPlaneDown", "Clubhead vs plane line, coming down", off(club(dn)!!), "% torso", c(dn),
            "When the hands are just above hip height on the downswing (hands a third of the way from hips to lead shoulder). Negative = under the line (inside), positive = above (outside)." + slowNote,
            cWhy(dn to "Coming down"),
        )
        if (up != null && dn != null) out += Measurement(
            "overTheTop", "Over the top", off(club(dn)!!) - off(club(up)!!), "% torso", lower(c(up), c(dn)),
            "Coming down minus going back, both with the hands a third of the way from hips to lead shoulder. Positive = the club came down above (outside) the way it went back." + slowNote,
            cWhy(up to "Going back", dn to "Coming down"),
        )
        // Club path: sideways speed across the plane line just before impact, against the
        // clubhead speed 20 to 40 ms before impact (when it moves across the picture).
        fun at(us: Long) = (from..to).minByOrNull { abs(t[it] - us) }!!
        val i0 = at(t[e.impact] - 8_500); val i1 = e.impact
        val j0 = at(t[e.impact] - 40_000); val j1 = at(t[e.impact] - 20_000)
        val pi0 = club(i0); val pi1 = club(i1); val pj0 = club(j0); val pj1 = club(j1)
        if (!slow && pi0 != null && pi1 != null && pj0 != null && pj1 != null && i1 > i0 && j1 > j0) {
            val side = ((pi1.x - pi0.x) * nx + (pi1.y - pi0.y) * ny) / ((t[i1] - t[i0]) / 1e6)
            val speed = dist(pj1, pj0) / ((t[j1] - t[j0]) / 1e6)
            if (speed > 0) out += Measurement(
                "clubPath", "Club path at impact", Math.toDegrees(atan2(side, speed)), "deg", Confidence.LOW,
                "Positive = in to out, negative = out to in. Assumes the camera points straight down the target line: " +
                    "a camera turned 5 degrees moves this by about 5. Needs a frame rate of 120 fps or more.",
                "Assumes the camera points straight down the target line; a camera turned 5 degrees moves it by about 5.",
            )
        }
        return out
    }

    private val HANDS = intArrayOf(15, 16, 19, 20)
    private fun lower(c1: Confidence, c2: Confidence) = if (c1.ordinal >= c2.ordinal) c1 else c2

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
