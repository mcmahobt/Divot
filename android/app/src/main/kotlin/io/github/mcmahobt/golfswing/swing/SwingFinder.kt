package io.github.mcmahobt.golfswing.swing

import io.github.mcmahobt.golfswing.pose.PoseFrame
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/** Key moments of one swing, as frame indexes. */
data class SwingEvents(val address: Int, val top: Int, val impact: Int, val finish: Int)

/**
 * One swing found in a clip. [start] and [end] include about 1 s either side.
 * [events] is null for a manual mark until it can be analysed.
 */
data class Swing(
    val start: Int,
    val end: Int,
    val events: SwingEvents?,
    val manual: Boolean,
    /** 0..1, from how sure the pose model was about the wrists and torso. */
    val confidence: Float,
)

/**
 * Finds full swings from body pose alone, using hand height measured in torso
 * lengths above the hips (so it works at any zoom). Pattern from the brief:
 * settled address, hands high (top), fast drop (impact), hands high (finish).
 * Thresholds are first guesses, tuned on one clip so far. Putts and chips
 * need their own detector (hands never get high).
 */
object SwingFinder {
    // Hand height, in torso lengths above the hip line.
    private const val TOP_MIN = 0.8f
    private const val IMPACT_MAX = 0.35f
    private const val FINISH_MIN = 0.5f
    private const val ADDRESS_MAX = 0.4f
    private const val ADDRESS_BAND = 0.15f
    // Top to impact. Was 1.0: the user's irons drop about 1.45, but a course golfer's driver
    // dropped only 0.9 to 1.0 (shorter backswing; 2026-12-30).
    private const val MIN_DROP = 0.75f
    // Hands rising this far above the lowest point so far end the downswing (the follow-through).
    private const val RISE_AFTER_IMPACT = 0.3f
    // Downswing speed needed, torso lengths per second (a slow arm lowering is about 1).
    private const val MIN_DROP_SPEED = 3.5f
    private const val SETTLED_SPEED = 1.5f

    private const val SMOOTH_US = 40_000L
    private const val PEAK_US = 150_000L
    private const val DOWNSWING_MAX_US = 700_000L
    private const val FOLLOW_MAX_US = 1_200_000L
    private const val BACKSWING_MAX_US = 2_500_000L
    private const val SETTLE_US = 300_000L
    private const val MARGIN_US = 1_000_000L

    class Signal(val height: FloatArray, val speed: FloatArray, val trust: FloatArray)

    fun signal(poses: Array<PoseFrame?>, timesUs: LongArray, w: Float, h: Float): Signal {
        val n = poses.size
        val raw = FloatArray(n) { Float.NaN }
        val trust = FloatArray(n)
        for (i in 0 until n) {
            val p = poses[i] ?: continue
            if (p.x.size < 25) continue
            val shX = (p.x[11] + p.x[12]) / 2 * w
            val shY = (p.y[11] + p.y[12]) / 2 * h
            val hipX = (p.x[23] + p.x[24]) / 2 * w
            val hipY = (p.y[23] + p.y[24]) / 2 * h
            val torso = hypot(shX - hipX, shY - hipY)
            if (torso < 1f) continue
            raw[i] = (hipY - handsY(p) * h) / torso
            trust[i] = minOf(
                maxOf(p.visibility[15], p.visibility[16]),
                (p.visibility[11] + p.visibility[12] + p.visibility[23] + p.visibility[24]) / 4,
            )
        }
        fillGaps(raw)
        val smooth = FloatArray(n) { i ->
            var sum = 0f
            var count = 0
            var j = i
            while (j >= 0 && timesUs[i] - timesUs[j] <= SMOOTH_US) { sum += raw[j]; count++; j-- }
            j = i + 1
            while (j < n && timesUs[j] - timesUs[i] <= SMOOTH_US) { sum += raw[j]; count++; j++ }
            if (count > 0) sum / count else 0f
        }
        val speed = FloatArray(n) { i ->
            val a = maxOf(0, i - 1)
            val b = minOf(n - 1, i + 1)
            val dt = (timesUs[b] - timesUs[a]) / 1e6f
            if (dt > 0) (smooth[b] - smooth[a]) / dt else 0f
        }
        return Signal(smooth, speed, trust)
    }

    /**
     * Height of the hands in the picture (0..1): the two wrists weighted by how sure the model is
     * of each (squared). Down the line, one wrist is often hidden behind the head or body at the
     * top, and the model then puts it at the chest; a plain average read a driver's top as 0.65
     * torso lengths instead of about 1.0 (course clips, 2026-12-30).
     */
    fun handsY(p: PoseFrame): Float {
        val a = p.visibility[15].coerceIn(0.02f, 1f).let { it * it }
        val b = p.visibility[16].coerceIn(0.02f, 1f).let { it * it }
        return (p.y[15] * a + p.y[16] * b) / (a + b)
    }

    fun find(poses: Array<PoseFrame?>, timesUs: LongArray, w: Float, h: Float, why: MutableList<String>? = null): List<Swing> {
        val n = poses.size
        if (n < 5) return emptyList()
        val sig = signal(poses, timesUs, w, h)
        val s = sig.height
        val swings = mutableListOf<Swing>()
        var i = 0
        while (i < n) {
            if (s[i] >= TOP_MIN && isPeak(s, timesUs, i)) {
                val found = tryTop(sig, timesUs, i, why)
                if (found != null) {
                    swings += found
                    i = found.events!!.finish + 1
                    continue
                }
            }
            i++
        }
        return swings
    }

    private fun tryTop(sig: Signal, t: LongArray, top: Int, why: MutableList<String>? = null): Swing? {
        val s = sig.height
        fun no(r: String): Swing? { why?.add(String.format(Locale.US, "top %.2f s (%.2f): %s", t[top] / 1e6, s[top], r)); return null }
        val n = s.size
        // Impact: the bottom of the first drop after the top (lowest hands until they clearly rise
        // again). Not simply the lowest within the window: a golfer who stops the follow-through
        // early and lets the club down can go lower later (5-iron swing, 2026-12-30).
        var impact = -1
        var j = top + 1
        while (j < n && t[j] - t[top] <= DOWNSWING_MAX_US) {
            if (impact >= 0 && s[impact] <= IMPACT_MAX && s[j] > s[impact] + RISE_AFTER_IMPACT) break
            if (impact < 0 || s[j] < s[impact]) impact = j
            j++
        }
        if (impact < 0) return no("no frames after the top")
        if (s[impact] > IMPACT_MAX) return no(String.format(Locale.US, "lowest hands after it %.2f, above %.2f", s[impact], IMPACT_MAX))
        if (s[top] - s[impact] < MIN_DROP) return no(String.format(Locale.US, "drop %.2f, under %.2f", s[top] - s[impact], MIN_DROP))
        val fastest = (top..impact).minOf { sig.speed[it] }
        if (-fastest < MIN_DROP_SPEED) return no(String.format(Locale.US, "fastest drop %.1f/s, under %.1f", -fastest, MIN_DROP_SPEED))

        // Finish: highest hands after impact.
        var finish = -1
        j = impact + 1
        while (j < n && t[j] - t[impact] <= FOLLOW_MAX_US) {
            if (finish < 0 || s[j] > s[finish]) finish = j
            j++
        }
        if (finish < 0 || s[finish] < FINISH_MIN) return no(String.format(Locale.US, "finish %.2f, under %.2f", if (finish < 0) Float.NaN else s[finish], FINISH_MIN))

        // Address: last low-hands frame before the top, ideally after a settled moment.
        var address = -1
        j = top - 1
        while (j >= 0 && t[top] - t[j] <= BACKSWING_MAX_US) {
            if (s[j] < ADDRESS_MAX) { address = j; break }
            j--
        }
        if (address < 0) return no(String.format(Locale.US, "no hands under %.2f in the %.1f s before", ADDRESS_MAX, BACKSWING_MAX_US / 1e6))
        // That frame is where the takeaway is already under way. Step back to the
        // last frame where the hands were still near their lowest (true address).
        var low = address
        j = address
        while (j >= 0 && t[top] - t[j] <= BACKSWING_MAX_US) {
            if (s[j] < s[low]) low = j
            j--
        }
        j = address
        while (j > low && s[j] > s[low] + ADDRESS_BAND) j--
        address = j
        var settled = false
        var k = address
        var moving = 0f
        var count = 0
        while (k >= 0 && t[address] - t[k] <= SETTLE_US) { moving += abs(sig.speed[k]); count++; k-- }
        if (count > 0 && moving / count < SETTLED_SPEED) settled = true

        val start = indexAt(t, t[address] - MARGIN_US)
        val end = indexAt(t, t[finish] + MARGIN_US)
        val keyTrust = listOf(address, top, impact, finish).map { sig.trust[it] }.average().toFloat()
        val confidence = keyTrust * if (settled) 1f else 0.8f
        return Swing(start, end, SwingEvents(address, top, impact, finish), manual = false, confidence = confidence)
    }

    /** A manual mark: about 1.5 s either side of [center]. */
    fun manual(center: Int, t: LongArray): Swing =
        Swing(indexAt(t, t[center] - 1_500_000L), indexAt(t, t[center] + 1_500_000L), null, manual = true, confidence = 1f)

    /** Hand height every ~100 ms, for logcat tuning. */
    fun debugTrace(poses: Array<PoseFrame?>, t: LongArray, w: Float, h: Float): String {
        val sig = signal(poses, t, w, h)
        val sb = StringBuilder()
        var next = 0L
        for (i in t.indices) {
            if (t[i] >= next) {
                sb.append(String.format(Locale.US, "%.1f:%.2f ", t[i] / 1e6, sig.height[i]))
                next = t[i] + 100_000L
            }
        }
        return sb.toString()
    }

    private fun isPeak(s: FloatArray, t: LongArray, i: Int): Boolean {
        var j = i - 1
        while (j >= 0 && t[i] - t[j] <= PEAK_US) { if (s[j] > s[i]) return false; j-- }
        j = i + 1
        while (j < s.size && t[j] - t[i] <= PEAK_US) { if (s[j] > s[i]) return false; j++ }
        return true
    }

    private fun indexAt(t: LongArray, us: Long): Int {
        val k = t.binarySearch(us)
        return (if (k >= 0) k else -k - 1).coerceIn(0, t.size - 1)
    }

    private fun fillGaps(v: FloatArray) {
        var last = -1
        for (i in v.indices) {
            if (v[i].isNaN()) continue
            if (last < 0) for (j in 0 until i) v[j] = v[i]
            else for (j in last + 1 until i) v[j] = v[last] + (v[i] - v[last]) * (j - last) / (i - last)
            last = i
        }
        if (last < 0) v.fill(0f) else for (j in last + 1 until v.size) v[j] = v[last]
    }
}
