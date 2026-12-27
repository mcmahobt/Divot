package io.github.mcmahobt.golfswing.pose

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** One frame of 3D body, metres, y down. conf is 0..1 (how much to trust each joint). */
class Body3D(val x: FloatArray, val y: FloatArray, val z: FloatArray, val conf: FloatArray) {
    companion object {
        fun raw(p: PoseFrame) = Body3D(p.worldX.copyOf(), p.worldY.copyOf(), p.worldZ.copyOf(), p.visibility.copyOf())
    }
}

/** The user's body, entered on the phone. Never leaves it. */
data class BodyProfile(val heightM: Float, val weightKg: Float, val female: Boolean) {
    val bmi get() = weightKg / (heightM * heightM)
}

/**
 * Brief step 3 cleanup of MediaPipe's world landmarks for one swing:
 * light smoothing, fixed limb lengths, both hands on the grip, planted feet,
 * height sets scale. Joints the cleanup had to move a lot are faded.
 * Not done yet: joint limits, known club length (needs the club, step 4).
 */
object Cleanup3D {

    class Result(val frames: List<Body3D?>, val scale: Float, val estimatedHeightM: Float) {
        /** Same frames as PoseFrames (2D kept from the originals), so existing views can draw them. */
        fun asPoses(orig: List<PoseFrame?>): List<PoseFrame?> = frames.mapIndexed { i, b ->
            val o = orig[i]
            if (b == null || o == null) null else PoseFrame(o.x, o.y, b.conf, b.x, b.y, b.z)
        }
    }

    // Tree of fixed-length bones: child to parent. Built in this order.
    private val LIMBS = listOf(
        13 to 11, 15 to 13, 17 to 15, 19 to 15, 21 to 15,
        14 to 12, 16 to 14, 18 to 16, 20 to 16, 22 to 16,
        25 to 23, 27 to 25, 29 to 27, 31 to 27,
        26 to 24, 28 to 26, 30 to 28, 32 to 28,
    )

    fun clean(poses: List<PoseFrame?>, timesUs: LongArray, addressIdx: Int, profile: BodyProfile?): Result {
        val n = poses.size
        val raw = poses.map { it?.let(Body3D::raw) }
        if (raw.all { it == null }) return Result(raw, 1f, 0f)
        val sm = smooth(raw, timesUs)

        // Fixed lengths: median of each bone over the swing, trusting only visible frames.
        fun med(a: Int, b: Int): Float {
            val v = sm.mapNotNull { f ->
                if (f == null || minOf(f.conf[a], f.conf[b]) < 0.5f) null else dist(f, a, b)
            }.sorted()
            return if (v.isEmpty()) sm.firstNotNullOf { it }.let { dist(it, a, b) } else v[v.size / 2]
        }
        val limbLen = LIMBS.associateWith { (c, p) -> med(c, p) }
        val hipHalf = med(23, 24) / 2
        val shHalf = med(11, 12) / 2
        val torso = medianOf(sm) { f -> norm(sub(mid(f, 11, 12), mid(f, 23, 24))) }
        val neck = medianOf(sm) { f -> norm(sub(pt(f, 0), mid(f, 11, 12))) }

        // Standing height from segments (rough: ankle to nose plus allowances for heel and crown, a guess).
        val shin = (med(27, 25) + med(28, 26)) / 2
        val thigh = (med(25, 23) + med(26, 24)) / 2
        val estH = shin + thigh + torso + neck + 0.19f
        val scale = if (profile != null && estH > 0.5f) profile.heightM / estH else 1f

        val out = ArrayList<Body3D?>(n)
        var anchor: FloatArray? = null
        for (i in 0 until n) {
            val s = sm[i]
            if (s == null) { out += null; continue }
            val b = rebuild(s, limbLen, hipHalf, shHalf, torso, neck)
            grip(b, limbLen)
            // Planted feet: keep the feet where they were at address; the body moves over them.
            val feet = footMid(b)
            if (anchor == null && i >= addressIdx) anchor = feet
            val a = anchor ?: feet
            for (j in b.x.indices) {
                b.x[j] = (b.x[j] - feet[0] + a[0]) * scale
                b.y[j] = (b.y[j] - feet[1] + a[1]) * scale
                b.z[j] = (b.z[j] - feet[2] + a[2]) * scale
            }
            // Fade joints the cleanup moved far from what the model said.
            val r = raw[i]!!
            for (j in b.conf.indices) {
                val dx = b.x[j] / scale - (r.x[j] - feet[0] + a[0])
                val dy = b.y[j] / scale - (r.y[j] - feet[1] + a[1])
                val dz = b.z[j] / scale - (r.z[j] - feet[2] + a[2])
                val moved = sqrt(dx * dx + dy * dy + dz * dz)
                b.conf[j] = r.conf[j] * if (moved > 0.08f) 0.4f else 1f
            }
            out += b
        }
        return Result(out, scale, estH * scale)
    }

    /** One Euro filter forward and backward, time-based so it suits 30 and 240 fps. */
    private fun smooth(raw: List<Body3D?>, t: LongArray): List<Body3D?> {
        val n = raw.size
        val fwd = Array(n) { raw[it]?.let { b -> Body3D(b.x.copyOf(), b.y.copyOf(), b.z.copyOf(), b.conf.copyOf()) } }
        val bwd = Array(n) { raw[it]?.let { b -> Body3D(b.x.copyOf(), b.y.copyOf(), b.z.copyOf(), b.conf.copyOf()) } }
        for (dir in listOf(1, -1)) {
            val arr = if (dir == 1) fwd else bwd
            val order = if (dir == 1) 0 until n else (n - 1 downTo 0)
            val prev = FloatArray(33 * 3); val dPrev = FloatArray(33 * 3)
            var prevT = -1L; var started = false
            for (i in order) {
                val f = arr[i] ?: continue
                val dt = if (started) abs(t[i] - prevT) / 1e6f else 0f
                for (j in 0 until 33) for (c in 0 until 3) {
                    val k = j * 3 + c
                    val v = when (c) { 0 -> f.x[j]; 1 -> f.y[j]; else -> f.z[j] }
                    val out = if (!started || dt <= 0f) v.also { dPrev[k] = 0f } else {
                        val dx = (v - prev[k]) / dt
                        val ad = alpha(1f, dt)
                        val dHat = ad * dx + (1 - ad) * dPrev[k]
                        dPrev[k] = dHat
                        val cutoff = MIN_CUTOFF + BETA * abs(dHat)
                        val a = alpha(cutoff, dt)
                        a * v + (1 - a) * prev[k]
                    }
                    prev[k] = out
                    when (c) { 0 -> f.x[j] = out; 1 -> f.y[j] = out; else -> f.z[j] = out }
                }
                prevT = t[i]; started = true
            }
        }
        return List(n) { i ->
            val a = fwd[i] ?: return@List null
            val b = bwd[i]!!
            Body3D(
                FloatArray(33) { (a.x[it] + b.x[it]) / 2 }, FloatArray(33) { (a.y[it] + b.y[it]) / 2 },
                FloatArray(33) { (a.z[it] + b.z[it]) / 2 }, raw[i]!!.conf.copyOf(),
            )
        }
    }

    private const val MIN_CUTOFF = 2.0f   // Hz, steadiness when still
    private const val BETA = 0.6f         // how fast the filter opens up with speed (guess)
    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2 * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }

    /** Rebuilds the skeleton outward from the hips with fixed bone lengths, keeping directions. */
    private fun rebuild(s: Body3D, len: Map<Pair<Int, Int>, Float>, hipHalf: Float, shHalf: Float, torso: Float, neck: Float): Body3D {
        val b = Body3D(s.x.copyOf(), s.y.copyOf(), s.z.copyOf(), s.conf.copyOf())
        val m = mid(s, 23, 24)
        set(b, 23, add(m, scaleTo(sub(pt(s, 23), m), hipHalf)))
        set(b, 24, add(m, scaleTo(sub(pt(s, 24), m), hipHalf)))
        val sh = add(m, scaleTo(sub(mid(s, 11, 12), m), torso))
        set(b, 11, add(sh, scaleTo(sub(pt(s, 11), mid(s, 11, 12)), shHalf)))
        set(b, 12, add(sh, scaleTo(sub(pt(s, 12), mid(s, 11, 12)), shHalf)))
        val nose = add(sh, scaleTo(sub(pt(s, 0), mid(s, 11, 12)), neck))
        val dHead = sub(nose, pt(s, 0))
        for (j in 0..10) set(b, j, add(pt(s, j), dHead))
        for ((c, p) in LIMBS) set(b, c, add(pt(b, p), scaleTo(sub(pt(s, c), pt(s, p)), len.getValue(c to p))))
        return b
    }

    /** Both hands on the grip: wrists at most 10 cm apart, elbows re-solved so arm lengths stay fixed. */
    private fun grip(b: Body3D, len: Map<Pair<Int, Int>, Float>) {
        val w1 = pt(b, 15); val w2 = pt(b, 16)
        val gap = norm(sub(w1, w2))
        val maxGap = 0.10f
        if (gap <= maxGap) return
        val c = mid(b, 15, 16)
        val half = scaleTo(sub(w1, c), maxGap / 2)
        val t1 = add(c, half); val t2 = sub(c, half)
        for ((wrist, target, elbow, shoulder) in listOf(Quad(15, t1, 13, 11), Quad(16, t2, 14, 12))) {
            val upper = len.getValue(elbow to shoulder); val fore = len.getValue(wrist to elbow)
            val sP = pt(b, shoulder)
            var toT = sub(target, sP)
            var d = norm(toT)
            if (d > upper + fore - 1e-3f) { toT = scaleTo(toT, upper + fore - 1e-3f); d = upper + fore - 1e-3f }
            val tgt = add(sP, toT)
            // Elbow on the circle that keeps both lengths, nearest to where it was.
            val a = (upper * upper - fore * fore + d * d) / (2 * d)
            val h = sqrt(maxOf(0f, upper * upper - a * a))
            val axis = scaleTo(toT, 1f)
            val base = add(sP, scale(axis, a))
            val hint = sub(pt(b, elbow), base)
            val perp = sub(hint, scale(axis, dot(hint, axis)))
            val dir = if (norm(perp) > 1e-5f) scaleTo(perp, 1f) else anyPerp(axis)
            val shift = sub(tgt, pt(b, wrist))
            set(b, elbow, add(base, scale(dir, h)))
            set(b, wrist, tgt)
            // Hand points follow the wrist.
            val hand = if (wrist == 15) listOf(17, 19, 21) else listOf(18, 20, 22)
            for (j in hand) set(b, j, add(pt(b, j), shift))
        }
    }

    private data class Quad(val wrist: Int, val target: FloatArray, val elbow: Int, val shoulder: Int)

    private fun footMid(b: Body3D): FloatArray {
        val ids = intArrayOf(27, 28, 29, 30)
        return floatArrayOf(ids.map { b.x[it] }.average().toFloat(), ids.map { b.y[it] }.average().toFloat(), ids.map { b.z[it] }.average().toFloat())
    }

    private fun medianOf(list: List<Body3D?>, f: (Body3D) -> Float): Float {
        val v = list.filterNotNull().map(f).sorted()
        return if (v.isEmpty()) 0f else v[v.size / 2]
    }

    private fun pt(b: Body3D, i: Int) = floatArrayOf(b.x[i], b.y[i], b.z[i])
    private fun set(b: Body3D, i: Int, p: FloatArray) { b.x[i] = p[0]; b.y[i] = p[1]; b.z[i] = p[2] }
    private fun mid(b: Body3D, i: Int, j: Int) = floatArrayOf((b.x[i] + b.x[j]) / 2, (b.y[i] + b.y[j]) / 2, (b.z[i] + b.z[j]) / 2)
    private fun dist(b: Body3D, i: Int, j: Int) = norm(sub(pt(b, i), pt(b, j)))
    private fun sub(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    private fun add(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] + b[0], a[1] + b[1], a[2] + b[2])
    private fun scale(a: FloatArray, s: Float) = floatArrayOf(a[0] * s, a[1] * s, a[2] * s)
    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun norm(a: FloatArray) = sqrt(dot(a, a))
    private fun scaleTo(a: FloatArray, l: Float): FloatArray { val n = norm(a); return if (n < 1e-6f) floatArrayOf(0f, l, 0f) else scale(a, l / n) }
    private fun anyPerp(a: FloatArray): FloatArray {
        val o = if (abs(a[0]) < 0.9f) floatArrayOf(1f, 0f, 0f) else floatArrayOf(0f, 1f, 0f)
        return scaleTo(sub(o, scale(a, dot(o, a))), 1f)
    }
}
