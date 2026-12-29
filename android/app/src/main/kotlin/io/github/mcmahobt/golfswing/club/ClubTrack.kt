package io.github.mcmahobt.golfswing.club

/** Smoothed clubhead. x, y 0..1 of the upright picture. [estimated] = no detection used here (gap filled). */
class TrackedClub(val x: Float, val y: Float, val estimated: Boolean)

/**
 * Smooths the clubhead path of one swing and fills short gaps (club hidden or
 * missed). Kalman filter with constant acceleration in each direction, then a
 * backward (RTS) pass, so every frame uses detections before and after it.
 * Detections far from the prediction are ignored; three such in a row restart
 * the track there, with no smoothing or filling across the restart (that
 * once threw filled points off the picture). Gaps longer than [MAX_GAP_US]
 * stay empty.
 *
 * Tuned on the 7-iron range clip (2026-12-27) against the labels: typical miss
 * 6.9 px raw to about 4 px smoothed, near impact 11 to 9 px, a 12-frame gap
 * filled to about 6 px (1080x1920 picture). One clip only: a first setting.
 */
object ClubTrack {
    /** Detection noise in px (picture scaled to 1920 tall), divided by heatmap strength. */
    private const val MEAS_PX = 6.0
    /** Process noise (jerk), px^2/s^5. Larger near impact, where the club turns fastest. */
    private const val Q = 1e13
    private const val IMPACT_BOOST = 300.0
    private const val IMPACT_WINDOW_US = 80_000L
    private const val GATE = 16.0
    const val MAX_GAP_US = 70_000L
    /**
     * Below this real frame rate the clubhead moves too far between frames
     * (at 60 fps about 60 cm near impact), so the club path is shown and
     * saved as an estimate and club path at impact is not measured.
     */
    const val MIN_FULL_FPS = 100.0

    /** Real frames per second from real timestamps (median gap). */
    fun fps(timesUs: LongArray, from: Int = 0, to: Int = timesUs.size - 1): Double {
        if (to <= from) return 0.0
        val gaps = (from + 1..to).map { timesUs[it] - timesUs[it - 1] }.filter { it > 0 }.sorted()
        return if (gaps.isEmpty()) 0.0 else 1e6 / gaps[gaps.size / 2]
    }
    private const val REF_H = 1920.0

    /**
     * [points] and [timesUs] (real time) cover the frames to smooth, in order.
     * [aspect] = picture width / height. Returns one entry per frame, null where
     * there is no track.
     */
    fun track(points: List<ClubPoint?>, timesUs: LongArray, aspect: Float, impactUs: Long?): Array<TrackedClub?> {
        val n = points.size
        val sx = REF_H * aspect
        val zx = DoubleArray(n); val zy = DoubleArray(n); val r2 = DoubleArray(n); val ok = BooleanArray(n)
        for (k in 0 until n) {
            val p = points[k] ?: continue
            if (p.visible < 0.5f) continue
            ok[k] = true; zx[k] = p.x * sx; zy[k] = p.y * REF_H
            val r = MEAS_PX / p.peak.toDouble().coerceIn(0.25, 1.0); r2[k] = r * r
        }
        // States: [pos, vel, acc] for x and y. Both axes share one covariance (same model and noise).
        val xs = Array(n) { DoubleArray(3) }; val ys = Array(n) { DoubleArray(3) }; val ps = Array(n) { DoubleArray(9) }
        val xp = Array(n) { DoubleArray(3) }; val yp = Array(n) { DoubleArray(3) }; val pp = Array(n) { DoubleArray(9) }
        val fs = arrayOfNulls<DoubleArray>(n)
        val used = BooleanArray(n)
        val restart = BooleanArray(n)
        var started = false
        var rej = 0
        for (k in 0 until n) {
            if (!started) {
                if (ok[k]) {
                    init(xs[k], ys[k], ps[k], zx[k], zy[k], r2[k]); copy(xs[k], xp[k]); copy(ys[k], yp[k]); copy(ps[k], pp[k])
                    used[k] = true; started = true
                }
                continue
            }
            val dt = (timesUs[k] - timesUs[k - 1]) / 1e6
            val f = fMat(dt); fs[k] = f
            val boost = if (impactUs != null && kotlin.math.abs(timesUs[k] - impactUs) < IMPACT_WINDOW_US) IMPACT_BOOST else 1.0
            mulVec(f, xs[k - 1], xp[k]); mulVec(f, ys[k - 1], yp[k])
            val pk = add(mul(mul(f, ps[k - 1]), tr(f)), qMat(dt, Q * boost))
            copy(pk, pp[k])
            var px = xp[k].copyOf(); var py = yp[k].copyOf(); var pc = pk
            if (ok[k]) {
                var s = pc[0] + r2[k]
                var vx = zx[k] - px[0]; var vy = zy[k] - py[0]
                var d = (vx * vx + vy * vy) / s
                if (d >= GATE) {
                    rej++
                    if (rej >= 3) { // lost it: restart here
                        init(px, py, pc, zx[k], zy[k], r2[k]); copy(px, xp[k]); copy(py, yp[k]); copy(pc, pp[k])
                        s = pc[0] + r2[k]; vx = 0.0; vy = 0.0; d = 0.0
                        // Do not smooth back across a restart: the old track was lost.
                        fs[k] = null; restart[k] = true
                    }
                }
                if (d < GATE) {
                    rej = 0
                    val g = doubleArrayOf(pc[0] / s, pc[3] / s, pc[6] / s)
                    px = DoubleArray(3) { px[it] + g[it] * vx }
                    py = DoubleArray(3) { py[it] + g[it] * vy }
                    pc = DoubleArray(9) { i -> pc[i] - g[i / 3] * pc[i % 3] }
                    used[k] = true
                }
            }
            copy(px, xs[k]); copy(py, ys[k]); copy(pc, ps[k])
        }
        // Backward pass.
        val ox = Array(n) { xs[it].copyOf() }; val oy = Array(n) { ys[it].copyOf() }
        for (k in n - 2 downTo 0) {
            val f = fs[k + 1] ?: continue
            val c = mul(mul(ps[k], tr(f)), inv(pp[k + 1]))
            val dx = DoubleArray(3) { ox[k + 1][it] - xp[k + 1][it] }
            val dy = DoubleArray(3) { oy[k + 1][it] - yp[k + 1][it] }
            for (i in 0 until 3) {
                ox[k][i] = xs[k][i] + c[i * 3] * dx[0] + c[i * 3 + 1] * dx[1] + c[i * 3 + 2] * dx[2]
                oy[k][i] = ys[k][i] + c[i * 3] * dy[0] + c[i * 3 + 1] * dy[1] + c[i * 3 + 2] * dy[2]
            }
        }
        // Keep frames between detections that are close enough in time.
        val keep = BooleanArray(n)
        val idx = (0 until n).filter { used[it] }
        if (idx.isNotEmpty()) {
            for (k in idx.first()..idx.last()) keep[k] = true
            for (j in 1 until idx.size) {
                val a = idx[j - 1]; val b = idx[j]
                if (timesUs[b] - timesUs[a] > MAX_GAP_US || restart[b]) for (k in a + 1 until b) keep[k] = false
            }
        }
        return Array(n) { k ->
            if (!keep[k]) null else TrackedClub((ox[k][0] / sx).toFloat(), (oy[k][0] / REF_H).toFloat(), !used[k])
        }
    }

    private fun init(x: DoubleArray, y: DoubleArray, p: DoubleArray, zx: Double, zy: Double, r2: Double) {
        x[0] = zx; x[1] = 0.0; x[2] = 0.0; y[0] = zy; y[1] = 0.0; y[2] = 0.0
        p.fill(0.0); p[0] = r2; p[4] = 1e6; p[8] = 1e9
    }

    private fun fMat(dt: Double) = doubleArrayOf(1.0, dt, dt * dt / 2, 0.0, 1.0, dt, 0.0, 0.0, 1.0)
    private fun qMat(dt: Double, q: Double): DoubleArray {
        val g = doubleArrayOf(dt * dt * dt / 6, dt * dt / 2, dt)
        return DoubleArray(9) { g[it / 3] * g[it % 3] * q }
    }
    private fun copy(a: DoubleArray, b: DoubleArray) = a.copyInto(b)
    private fun mulVec(m: DoubleArray, v: DoubleArray, out: DoubleArray) {
        for (i in 0 until 3) out[i] = m[i * 3] * v[0] + m[i * 3 + 1] * v[1] + m[i * 3 + 2] * v[2]
    }
    private fun mul(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i ->
        val r = i / 3; val c = i % 3
        a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
    }
    private fun add(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { a[it] + b[it] }
    private fun tr(a: DoubleArray) = DoubleArray(9) { a[(it % 3) * 3 + it / 3] }
    private fun inv(m: DoubleArray): DoubleArray {
        val (a, b, c, d, e, f, g, h, i) = m.toList()
        val A = e * i - f * h; val B = -(d * i - f * g); val C = d * h - e * g
        val det = a * A + b * B + c * C
        return doubleArrayOf(
            A / det, -(b * i - c * h) / det, (b * f - c * e) / det,
            B / det, (a * i - c * g) / det, -(a * f - c * d) / det,
            C / det, -(a * h - b * g) / det, (a * e - b * d) / det,
        )
    }
    private operator fun <T> List<T>.component6() = this[5]
    private operator fun <T> List<T>.component7() = this[6]
    private operator fun <T> List<T>.component8() = this[7]
    private operator fun <T> List<T>.component9() = this[8]
}
