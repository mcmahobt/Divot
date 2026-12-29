package io.github.mcmahobt.golfswing.club

import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.swing.SwingEvents
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Places the clubhead in 3D, as an offset from the hands in the pose model's
 * world metres (x right, y down, z away from the camera).
 *
 * The video gives the clubhead's left/right and up/down offset from the hands.
 * Body joints set the picture's scale each frame. The shaft length (hands to
 * clubhead) is the 2D length at the settled address, where a down-the-line
 * camera sees the shaft side-on. The depth is then whatever makes up that
 * length. Its sign (toward or away from the camera) is not in the picture, so
 * it comes from how a swing moves seen down the line: toward the camera on the
 * takeaway, away at the top, toward coming down, away after impact, toward at
 * the finish. The sign only changes where the shaft is side-on (depth near 0).
 * A guess built on that pattern, not measured. Checked by eye on 5 swings of
 * one 7-iron clip (2026-12-28).
 */
object ClubDepth {
    private val BODY = intArrayOf(11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28)
    private val HANDS = intArrayOf(15, 16, 19, 20)
    private const val DEPTH_SIGMA_US = 15_000.0

    /** Offset per frame (x, y, z, estimated 1/0), null where unknown. Frames match [poses]. */
    fun offsets(
        poses: List<PoseFrame?>,
        track: Array<TrackedClub?>,
        timesUs: LongArray,
        events: SwingEvents?,
        startIndex: Int,
        imageW: Int,
        imageH: Int,
    ): Array<FloatArray?> {
        val n = poses.size
        val dx = DoubleArray(n); val dy = DoubleArray(n); val ok = BooleanArray(n)
        for (k in 0 until n) {
            val p = poses[k] ?: continue
            val c = track.getOrNull(k) ?: continue
            val s = scale(p, imageW, imageH) ?: continue
            val hu = HANDS.sumOf { p.x[it].toDouble() } / HANDS.size * imageW
            val hv = HANDS.sumOf { p.y[it].toDouble() } / HANDS.size * imageH
            dx[k] = (c.x * imageW - hu) / s; dy[k] = (c.y * imageH - hv) / s; ok[k] = true
        }
        val l2 = DoubleArray(n) { hypot(dx[it], dy[it]) }
        val addr = events?.let { (it.address - startIndex) } ?: -1
        val pre = (0 until n).filter { ok[it] && it < addr }.map { l2[it] }.sorted()
        val all = (0 until n).filter { ok[it] }.map { l2[it] }.sorted()
        if (all.isEmpty()) return arrayOfNulls(n)
        val len = if (pre.size >= 5) pre[pre.size / 2] else all[(all.size * 9 / 10).coerceAtMost(all.size - 1)]
        val az = DoubleArray(n) { if (ok[it]) sqrt((len * len - l2[it] * l2[it]).coerceAtLeast(0.0)) else 0.0 }

        // Sign by dynamic programming: staying is free, flipping costs the depth at that frame.
        val ev = events?.let {
            longArrayOf(timesUs[(it.address - startIndex).coerceIn(0, n - 1)], timesUs[(it.top - startIndex).coerceIn(0, n - 1)],
                timesUs[(it.impact - startIndex).coerceIn(0, n - 1)], timesUs[(it.finish - startIndex).coerceIn(0, n - 1)])
        }
        val idx = (0 until n).filter { ok[it] }
        val cost = Array(idx.size) { DoubleArray(2) }
        val back = Array(idx.size) { IntArray(2) }
        val signs = intArrayOf(-1, 1)
        for ((m, k) in idx.withIndex()) {
            val p = if (ev == null) 0 else prior(timesUs[k], ev)
            val un = DoubleArray(2) { q -> if (p != 0 && p != signs[q]) az[k] else 0.0 }
            if (m == 0) { cost[0][0] = un[0]; cost[0][1] = un[1]; continue }
            for (q in 0..1) {
                val stay = cost[m - 1][q]
                val flip = cost[m - 1][1 - q] + 3 * (az[k] + az[idx[m - 1]])
                back[m][q] = if (stay <= flip) q else 1 - q
                cost[m][q] = minOf(stay, flip) + un[q]
            }
        }
        val zs = DoubleArray(n)
        var q = if (cost.last()[0] <= cost.last()[1]) 0 else 1
        for (m in idx.indices.reversed()) {
            zs[idx[m]] = signs[q] * az[idx[m]]
            q = back[m][q]
        }
        // Depth from the shaft's picture length jumps where the shaft is nearly side-on (a few
        // pixels change it by 20 to 30 cm, and the sign flips there): Gaussian +-[DEPTH_SIGMA_US].
        val out = arrayOfNulls<FloatArray>(n)
        for (k in idx) {
            var sw = 0.0; var sz = 0.0
            for (j in idx) {
                val u = (timesUs[j] - timesUs[k]) / DEPTH_SIGMA_US
                if (abs(u) > 3) continue
                val w = kotlin.math.exp(-0.5 * u * u); sw += w; sz += w * zs[j]
            }
            out[k] = floatArrayOf(dx[k].toFloat(), dy[k].toFloat(), (sz / sw).toFloat(), if (track[k]!!.estimated) 1f else 0f)
        }
        return out
    }

    /**
     * Last frame before the takeaway where the clubhead is still: it moved less than about 1.5 cm
     * (0.3% of the picture height) over the 100 ms before. That is where the ball is. The swing
     * finder's address is when the hands start back; the clubhead often starts 100 to 250 ms
     * earlier. Returns -1 if the clubhead is never still before [address].
     */
    fun stillBefore(track: Array<TrackedClub?>, timesUs: LongArray, address: Int, aspect: Float): Int {
        var k = address.coerceAtMost(track.size - 1)
        while (k >= 0) {
            val c = track[k]
            if (c != null && !c.estimated) {
                var moved = 0.0; var span = 0L; var j = k - 1
                while (j >= 0 && timesUs[k] - timesUs[j] <= 100_000L) {
                    val o = track[j]
                    if (o != null) { moved = maxOf(moved, hypot((o.x - c.x) * aspect.toDouble(), (o.y - c.y).toDouble())); span = timesUs[k] - timesUs[j] }
                    j--
                }
                if (span >= 80_000L && moved < 0.003) return k
            }
            k--
        }
        return -1
    }

    /**
     * Moves the clubhead around [impact] so that it reaches the ball, smoothly over about
     * +-[sigmaUs]. [want] is the offset from the hands (x, y, z) that puts it at the ball.
     * Depth is not seen down the line, and near impact a few pixels of error in the picture make
     * tens of centimetres of depth error (7-iron clip: 30 to 40 cm). Height and left/right are
     * also off by up to about 10 cm, because the 3D hands are rebuilt with fixed arm lengths
     * while the clubhead offset comes from the picture. So this is a guess that the club meets
     * the ball, not a measurement.
     */
    fun meetBall(off: Array<FloatArray?>, timesUs: LongArray, impact: Int, want: FloatArray, sigmaUs: Double = 50_000.0) {
        val at = off.getOrNull(impact) ?: return
        val d = FloatArray(3) { want[it] - at[it] }
        for (k in off.indices) {
            val o = off[k] ?: continue
            val u = (timesUs[k] - timesUs[impact]) / sigmaUs
            if (abs(u) < 4) {
                val g = kotlin.math.exp(-0.5 * u * u).toFloat()
                for (a in 0..2) o[a] += d[a] * g
            }
        }
    }

    /** What the 3D view draws for the club. [off] is in the body's units; [ball] is (x, y, z). */
    class ForView(val off: Array<FloatArray?>, val ball: FloatArray?, val start: Int)

    /**
     * Club for the 3D view of one swing: offsets scaled to the shown body ([scale]), the ball where
     * the clubhead sat still before the takeaway (or at [SwingEvents.address] if it never sat
     * still), and the clubhead brought to the ball at impact. Indices are relative to [body].
     * [pitch]: the camera's downward tilt the body was levelled by (Cleanup3D), 0 for the raw body.
     */
    fun forView(off: Array<FloatArray?>, track: Array<TrackedClub?>, timesUs: LongArray, address: Int, impact: Int,
                body: List<PoseFrame?>, scale: Float, aspect: Float, pitch: Float = 0f): ForView {
        val cp = kotlin.math.cos(pitch); val sp = kotlin.math.sin(pitch)
        val o = Array(off.size) { k ->
            off[k]?.let { floatArrayOf(it[0] * scale, (it[1] + it[2] * sp) / cp * scale, it[2] * scale, it[3]) }
        }
        fun hand(k: Int, c: (PoseFrame) -> FloatArray) = body.getOrNull(k)?.let { p -> HANDS.map { c(p)[it] }.average().toFloat() }
        val still = stillBefore(track, timesUs, address, aspect)
        val start = if (still >= 0 && o.getOrNull(still) != null) still else address
        val c0 = o.getOrNull(start)
        val hx = hand(start) { it.worldX }; val hy = hand(start) { it.worldY }; val hz = hand(start) { it.worldZ }
        val ball = if (c0 == null || hx == null || hy == null || hz == null) null else floatArrayOf(hx + c0[0], hy + c0[1], hz + c0[2])
        val ix = hand(impact) { it.worldX }; val iy = hand(impact) { it.worldY }; val iz = hand(impact) { it.worldZ }
        if (ball != null && ix != null && iy != null && iz != null) meetBall(o, timesUs, impact, floatArrayOf(ball[0] - ix, ball[1] - iy, ball[2] - iz))
        return ForView(o, ball, start)
    }

    /** Expected depth sign at time [t] (-1 toward camera, 1 away, 0 unsure). [ev] = address, top, impact, finish. */
    private fun prior(t: Long, ev: LongArray): Int {
        val (a, tp, i, f) = ev.toList()
        val bs = tp - a; val ds = i - tp; val ft = f - i
        return when {
            t > a && t < a + 0.45 * bs -> -1
            t > a + 0.9 * bs && t < tp + 0.25 * ds -> 1
            t > tp + 0.6 * ds && t < i - 0.1 * ds -> -1
            t > i + 0.08 * ft && t < i + 0.35 * ft -> 1
            t > i + 0.75 * ft && t < f -> -1
            else -> 0
        }
    }

    /** Picture pixels per world metre, from visible body joints (weak perspective). */
    private fun scale(p: PoseFrame, w: Int, h: Int): Double? {
        val j = BODY.filter { p.visibility[it] > 0.5f }
        if (j.size < 6) return null
        val mx = j.sumOf { p.worldX[it].toDouble() } / j.size; val my = j.sumOf { p.worldY[it].toDouble() } / j.size
        val mu = j.sumOf { p.x[it].toDouble() * w } / j.size; val mv = j.sumOf { p.y[it].toDouble() * h } / j.size
        var num = 0.0; var den = 0.0
        for (k in j) {
            val ax = p.worldX[k] - mx; val ay = p.worldY[k] - my
            num += ax * (p.x[k] * w - mu) + ay * (p.y[k] * h - mv); den += ax * ax + ay * ay
        }
        return if (den < 1e-9 || abs(num) < 1e-9) null else num / den
    }
}
