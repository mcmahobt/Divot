package io.github.mcmahobt.golfswing.club

import io.github.mcmahobt.golfswing.pose.PoseFrame
import kotlin.math.hypot

/**
 * Sanity check of a swing's clubhead track before it is shown. A point is impossible when the
 * clubhead is farther from the hands than the club can reach (more than 1.6 x the hands-to-clubhead
 * length at address; perspective makes up to about 1.35 normal) or jumps more than 0.8 of that
 * length from one frame to the next. A few such points (the fast club near impact) are only left
 * out of the drawing; many, or a long run of them, mean the track followed something else (a
 * person walking through the picture, 2027-01-01) and the whole track is called wrong.
 * Tuned on 22 swings: the bad one had 38 impossible points with runs up to 13 frames; good ones
 * had 0 to 7, in runs of 4 or less.
 */
object ClubCheck {
    const val FAR = 1.6
    const val JUMP = 0.8
    const val MAX_BAD = 10
    const val MAX_RUN = 6

    class Result(val bad: BooleanArray, val wrong: Boolean, val badCount: Int, val longestRun: Int)

    /** [track] and [poses] share indices; [address] is the hands' address frame within them. */
    fun check(track: Array<TrackedClub?>, poses: List<PoseFrame?>, aspect: Float, address: Int): Result {
        val n = track.size
        val bad = BooleanArray(n)
        fun hands(i: Int): Pair<Double, Double>? = poses.getOrNull(i)?.let { f ->
            ((f.x[15] + f.x[16]) / 2.0 * aspect) to ((f.y[15] + f.y[16]) / 2.0)
        }
        fun reach(i: Int): Double? {
            val c = track[i] ?: return null; val h = hands(i) ?: return null
            return hypot(c.x * aspect - h.first, c.y - h.second)
        }
        // Hands-to-clubhead length while the golfer is set up (up to 40 frames before address).
        val ref = (maxOf(0, address - 40)..address.coerceAtMost(n - 1)).mapNotNull { reach(it) }.sorted()
        if (ref.size < 5) return Result(bad, false, 0, 0)
        val l0 = ref[ref.size / 2]
        if (l0 <= 1e-4) return Result(bad, false, 0, 0)
        var prev: TrackedClub? = null
        for (i in 0 until n) {
            val c = track[i]
            if (c == null) { prev = null; continue }
            val r = reach(i)
            if (r != null && r > FAR * l0) bad[i] = true
            val p = prev
            if (p != null && hypot((c.x - p.x) * aspect.toDouble(), (c.y - p.y).toDouble()) > JUMP * l0) bad[i] = true
            prev = c
        }
        var count = 0; var run = 0; var longest = 0
        for (b in bad) {
            if (b) { count++; run++; if (run > longest) longest = run } else run = 0
        }
        return Result(bad, count >= MAX_BAD || longest >= MAX_RUN, count, longest)
    }
}
