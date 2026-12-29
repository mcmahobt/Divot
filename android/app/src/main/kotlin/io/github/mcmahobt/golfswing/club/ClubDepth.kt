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
        val out = arrayOfNulls<FloatArray>(n)
        var q = if (cost.last()[0] <= cost.last()[1]) 0 else 1
        for (m in idx.indices.reversed()) {
            val k = idx[m]
            out[k] = floatArrayOf(dx[k].toFloat(), dy[k].toFloat(), (signs[q] * az[k]).toFloat(), if (track[k]!!.estimated) 1f else 0f)
            q = back[m][q]
        }
        return out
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
