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
 * light smoothing, fixed limb lengths, both hands on the grip, hips moved as
 * in the video, feet planted at address with real proportions (trail heel
 * lifts as in the video), knees re-solved to reach them, height sets scale. Joints the cleanup had to move a lot are faded.
 * Not done yet: joint limits, known club length (needs the club, step 4).
 */
object Cleanup3D {

    /**
     * [pitch]: how far the camera points down (radians), found from the feet at address. Frames
     * are turned by it so the floor is level; anything else in camera axes (the club) must be
     * levelled the same way with [level].
     */
    class Result(val frames: List<Body3D?>, val scale: Float, val estimatedHeightM: Float, val pitch: Float = 0f) {
        /** Same frames as PoseFrames (2D kept from the originals), so existing views can draw them. */
        fun asPoses(orig: List<PoseFrame?>): List<PoseFrame?> = frames.mapIndexed { i, b ->
            val o = orig[i]
            if (b == null || o == null) null else PoseFrame(o.x, o.y, b.conf, b.x, b.y, b.z)
        }
    }

    // Tree of fixed-length bones: child to parent. Built in this order.
    private val ARMS = setOf(13 to 11, 15 to 13, 14 to 12, 16 to 14)
    private val LIMBS = listOf(
        13 to 11, 15 to 13, 17 to 15, 19 to 15, 21 to 15,
        14 to 12, 16 to 14, 18 to 16, 20 to 16, 22 to 16,
        25 to 23, 27 to 25, 29 to 27, 31 to 27,
        26 to 24, 28 to 26, 30 to 28, 32 to 28,
    )

    fun clean(poses: List<PoseFrame?>, timesUs: LongArray, addressIdx: Int, profile: BodyProfile?, imageW: Int, imageH: Int): Result {
        val n = poses.size
        val model = poses.map { it?.let(Body3D::raw) }
        if (model.all { it == null }) return Result(model, 1f, 0f)
        val addrT0 = timesUs[addressIdx.coerceIn(0, n - 1)]
        // Body from the video: every joint where the picture shows it, depth worked out per bone.
        val ppm0 = (poses.indices).mapNotNull { poses[it]?.let { p -> pixelsPerMetre(p, imageW, imageH) } }.sorted()
        val raw = if (ppm0.isEmpty()) model else {
            val s0 = ppm0[ppm0.size / 2]
            val boneLen = VIDEO_BONES.associateWith { (pa, ch) ->
                model.mapNotNull { m -> m?.let { norm(sub(ptV(it, ch), ptV(it, pa))) } }.sorted().let { it[it.size / 2] }
            }
            poses.mapIndexed { i, p -> if (p == null) null else fromVideo(p, model[i]!!, boneLen, s0, imageW, imageH) }
        }
        // Camera tilt: both feet stand on one level floor at address, so the lead foot (farther
        // along the target line) must not sit higher than the trail foot. On the range clips the
        // picture puts it about 10 cm higher: the camera looks down about 17 degrees (the mat's
        // edges meet at the same height in the picture). Turn everything to a level floor.
        val pitch = if (ppm0.isEmpty()) 0f else run {
            val est = (0 until n).filter { raw[it] != null && addrT0 - timesUs[it] in 0L..300_000L }.map { i ->
                val b = raw[i]!!
                val dy = (b.y[29] + b.y[31] - b.y[30] - b.y[32]) / 2
                val dz = (b.z[29] + b.z[31] - b.z[30] - b.z[32]) / 2
                if (abs(dz) < 0.1f) Float.NaN else kotlin.math.asin((-dy / dz).coerceIn(-0.9f, 0.9f))
            }.filter { !it.isNaN() }.sorted()
            if (est.isEmpty()) 0f else est[est.size / 2].coerceIn(-0.45f, 0.45f)
        }
        if (pitch != 0f) raw.forEach { b -> if (b != null) level(b.x, b.y, b.z, pitch) }
        // Stance centred under the hips on the level floor (in camera axes the feet of an upright
        // body sit deeper than its hips when the camera looks down). Knees move half as much.
        if (ppm0.isNotEmpty()) raw.forEach { b ->
            if (b != null) {
                val dz = -(b.z[27] + b.z[28]) / 2
                for (j in 27..32) b.z[j] += dz
                b.z[25] += dz / 2; b.z[26] += dz / 2
            }
        }
        val sm = smooth(raw, timesUs)

        // Fixed lengths: median of each bone over the swing, trusting only visible frames.
        fun med(a: Int, b: Int): Float {
            val v = sm.mapNotNull { f ->
                if (f == null || minOf(f.conf[a], f.conf[b]) < 0.5f) null else dist(f, a, b)
            }.sorted()
            return if (v.isEmpty()) sm.firstNotNullOf { it }.let { dist(it, a, b) } else v[v.size / 2]
        }
        // Arms: the picture can only shorten a bone, and the model's arm lengths are short (at
        // address, where the arms hang across the picture, it shows them 10 to 30% longer than the
        // model's median, which lifted the hands and clubhead about 5 to 8 cm). So arms use the
        // longest length the video shows (90th percentile, to skip noise).
        fun longest(a: Int, b: Int): Float {
            val v = sm.mapNotNull { f ->
                if (f == null || minOf(f.conf[a], f.conf[b]) < 0.5f) null else dist(f, a, b)
            }.sorted()
            return if (v.isEmpty()) med(a, b) else v[(v.size * 9 / 10).coerceAtMost(v.size - 1)]
        }
        val limbLen = LIMBS.associateWith { (c, p) -> if (c to p in ARMS) longest(c, p) else med(c, p) }
        val hipHalf = med(23, 24) / 2
        val shHalf = med(11, 12) / 2
        val torso = medianOf(sm) { f -> norm(sub(mid(f, 11, 12), mid(f, 23, 24))) }
        val neck = medianOf(sm) { f -> norm(sub(pt(f, 0), mid(f, 11, 12))) }

        // Standing height from segments (rough: ankle to nose plus allowances for heel and crown, a guess).
        val shin = (med(27, 25) + med(28, 26)) / 2
        val thigh = (med(25, 23) + med(26, 24)) / 2
        val estH = shin + thigh + torso + neck + 0.19f
        val scale = if (profile != null && estH > 0.5f) profile.heightM / estH else 1f

        // Hips: the model puts them at the origin every frame, so their movement comes from the
        // video instead: left/right and up/down of the hips in the picture, in metres via the
        // body's picture scale. Toward/away from the camera is not visible down the line: kept still.
        val ppm = (0 until n).mapNotNull { poses[it]?.let { p -> pixelsPerMetre(p, imageW, imageH) } }.sorted()
        val sMed = if (ppm.isEmpty()) 0.0 else ppm[ppm.size / 2]
        val addrT = timesUs[addressIdx.coerceIn(0, n - 1)]
        val win = (0 until n).filter { sm[it] != null && poses[it] != null && addrT - timesUs[it] in 0L..200_000L }
            .ifEmpty { (0 until n).filter { sm[it] != null && poses[it] != null }.take(1) }
        fun hipPx(i: Int): DoubleArray? = poses[i]?.let { p ->
            doubleArrayOf((p.x[23] + p.x[24]) / 2.0 * imageW, (p.y[23] + p.y[24]) / 2.0 * imageH)
        }
        val hip0 = win.mapNotNull { hipPx(it) }.let { l -> doubleArrayOf(l.map { it[0] }.sorted()[l.size / 2], l.map { it[1] }.sorted()[l.size / 2]) }
        val shiftRaw = Array(n) { i ->
            val h = hipPx(i)
            if (h == null || sMed <= 0) floatArrayOf(0f, 0f, 0f)
            else floatArrayOf(((h[0] - hip0[0]) / sMed).toFloat(), ((h[1] - hip0[1]) / sMed).toFloat(), 0f).also { v ->
                // Picture height: level it like the body.
                v[1] = v[1] / kotlin.math.cos(pitch)
            }
        }
        val shift = smoothTime(shiftRaw, timesUs, 20_000L)

        // Feet: planted where they were at address, with real proportions (Drillis and Contini
        // segment ratios: foot length 0.152 x height, ankle height 0.039 x height).
        val footLen = 0.152f * estH
        val ankleH = 0.039f * estH
        val ballLen = 0.73f * footLen // heel to ball of the foot, where the heel pivots
        // Bodies rebuilt with fixed bone lengths, hands on the grip, hips moved as in the video.
        val bs = Array(n) { i ->
            sm[i]?.let { sf ->
                rebuild(sf, limbLen, hipHalf, shHalf, torso, neck).also { b ->
                    grip(b, limbLen)
                    val d = shift[i]
                    for (j in b.x.indices) { b.x[j] += d[0]; b.y[j] += d[1]; b.z[j] += d[2] }
                }
            }
        }
        fun medPt(j: Int) = floatArrayOf(
            win.map { bs[it]!!.x[j] }.sorted()[win.size / 2], win.map { bs[it]!!.y[j] }.sorted()[win.size / 2],
            win.map { bs[it]!!.z[j] }.sorted()[win.size / 2],
        )
        // Knee bend per frame as the video shows it (hip, knee, ankle in the picture: down the
        // line the knees bend toward the ball, across the picture), +-25 ms average, 90 to 175 deg.
        // Each leg's hip-to-ankle distance follows from it and the fixed bone lengths.
        val legIdx = listOf(Triple(23, 25, 27), Triple(24, 26, 28))
        val kneeRaw = Array(n) { i ->
            val p = poses[i]
            FloatArray(3) { k ->
                if (p == null || k == 2) 0f else {
                    val (h, kn, a) = legIdx[k]
                    val ux = (p.x[h] - p.x[kn]) * imageW; val uy = (p.y[h] - p.y[kn]) * imageH
                    val vx = (p.x[a] - p.x[kn]) * imageW; val vy = (p.y[a] - p.y[kn]) * imageH
                    val c = (ux * vx + uy * vy) / (kotlin.math.hypot(ux, uy) * kotlin.math.hypot(vx, vy)).coerceAtLeast(1e-6f)
                    Math.toDegrees(kotlin.math.acos(c.coerceIn(-1f, 1f)).toDouble()).toFloat()
                }
            }
        }
        val kneeDeg = smoothTime(kneeRaw, timesUs, 25_000L)
        fun videoSpan(i: Int, k: Int): Float {
            val (h, kn, a) = legIdx[k]
            val t = limbLen.getValue(kn to h); val sh = limbLen.getValue(a to kn)
            val th = Math.toRadians(kneeDeg[i][k].coerceIn(90f, 175f).toDouble())
            return sqrt(t * t + sh * sh - 2 * t * sh * kotlin.math.cos(th).toFloat())
        }
        // Floor height: chosen so that at address the legs bend as much as the video shows.
        val floorY = run {
            val legs = listOf(23 to 27, 24 to 28)
            val want = legs.indices.map { k -> win.map { videoSpan(it, k) }.sorted()[win.size / 2] }
            // The leg nearer the camera (trail, down the line) is seen better: it counts 3 times.
            val wt = if (medPt(27)[2] < medPt(28)[2]) listOf(3.0, 1.0) else listOf(1.0, 3.0)
            fun err(fy: Float) = legs.indices.sumOf { k ->
                val (h, a) = legs[k]
                val hp = medPt(h); val ap = medPt(a)
                wt[k] * (norm(sub(floatArrayOf(ap[0], fy - ankleH, ap[2]), hp)) - want[k]).toDouble()
            }
            var lo = (medPt(23)[1] + medPt(24)[1]) / 2; var hi = lo + 2f
            repeat(40) { val m = (lo + hi) / 2; if (err(m) < 0) lo = m else hi = m }
            (lo + hi) / 2
        }
        class Foot(val ankle: Int, val heel: Int, val toe: Int, val knee: Int, val hip: Int) {
            val dir = scaleTo(sub(medPt(toe), medPt(heel)).let { floatArrayOf(it[0], 0f, it[2]) }, 1f)
            // Ankle on the floor where it was at address: toward/away from the ball as in the
            // video, along the target line as the stance says. The hips and knees fit to it.
            val ankleP = medPt(ankle).let { a0 -> floatArrayOf(a0[0], floorY - ankleH, a0[2]) }
            val a0 = ankleP
            val heelP = sub(floatArrayOf(a0[0], floorY, a0[2]), scale(dir, 0.2f * footLen))
            val toeP = add(heelP, scale(dir, footLen))
            val thigh = limbLen.getValue(knee to hip)
            val shin = limbLen.getValue(ankle to knee)
            /** Hip-to-ankle distance at a 175 degree knee (nearly straight). */
            val maxSpan = sqrt(thigh * thigh + shin * shin - 2 * thigh * shin * kotlin.math.cos(Math.toRadians(175.0)).toFloat())
        }
        val feet = listOf(Foot(27, 29, 31, 25, 23), Foot(28, 30, 32, 26, 24))
        // Trail foot = the one nearer the camera (down the line). Its heel may lift after the
        // top, by as much as the heel rises above the toe in the picture (dead band 1.5 cm).
        val trail = feet.minByOrNull { it.heelP[2] }!!
        fun liftPx(i: Int): Double? = poses[i]?.let { p -> (p.y[trail.toe] - p.y[trail.heel]).toDouble() * imageH }
        val lift0 = win.mapNotNull { liftPx(it) }.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
        val liftRaw = Array(n) { i ->
            val l = liftPx(i)
            val m = if (l == null || sMed <= 0) 0f else ((l - lift0) / sMed).toFloat()
            floatArrayOf(m, 0f, 0f)
        }
        val lift = smoothTime(liftRaw, timesUs, 40_000L).map { (it[0] - 0.015f).coerceIn(0f, 0.85f * ballLen) }

        // Hips: shifted a little so both legs reach their planted ankles with about the knee bend
        // the model gives (straightest 175 deg). Left/right and up/down stay close to the video;
        // toward/away from the camera is not visible down the line, so the legs decide it.
        val spans = Array(n) { i -> if (bs[i] == null) FloatArray(2) else FloatArray(2) { k -> minOf(videoSpan(i, k), feet[k].maxSpan) } }
        val pelvisRaw = Array(n) { i ->
            val b = bs[i] ?: return@Array floatArrayOf(0f, 0f, 0f)
            val lam = floatArrayOf(1f, 1f, 0.3f)
            val dlt = floatArrayOf(0f, 0f, 0f)
            repeat(6) {
                val m = Array(3) { FloatArray(3) }; val g = FloatArray(3)
                for (c in 0 until 3) { m[c][c] += lam[c]; g[c] += lam[c] * dlt[c] }
                for (k in feet.indices) {
                    val f = feet[k]
                    val w = if (f === trail) 3f else 1f
                    val v = sub(add(pt(b, f.hip), dlt), f.ankleP)
                    val len = norm(v).coerceAtLeast(1e-4f)
                    val r = len - spans[i][k]
                    val jac = scale(v, 1f / len)
                    for (x in 0 until 3) { g[x] += w * jac[x] * r; for (y in 0 until 3) m[x][y] += w * jac[x] * jac[y] }
                }
                val step = solve3(m, g)
                for (c in 0 until 3) dlt[c] -= step[c]
            }
            dlt
        }
        val pelvis = smoothTime(pelvisRaw, timesUs, 25_000L)

        val out = ArrayList<Body3D?>(n)
        var unreachable = 0
        for (i in 0 until n) {
            val s = sm[i]
            if (s == null) { out += null; continue }
            val b = bs[i]!!
            val d = shift[i]
            val pd = pelvis[i]
            for (j in b.x.indices) { b.x[j] += pd[0]; b.y[j] += pd[1]; b.z[j] += pd[2] }
            // Safety: lower the hips if a leg still cannot reach its planted ankle.
            var drop = 0f
            for (f in feet) {
                val h = pt(b, f.hip)
                val reach = f.thigh + f.shin - 2e-3f
                val dx = f.ankleP[0] - h[0]; val dz = f.ankleP[2] - h[2]
                val horiz = dx * dx + dz * dz
                if (horiz < reach * reach) {
                    val needY = f.ankleP[1] - sqrt(reach * reach - horiz) // highest hip y (y down) that still reaches
                    if (h[1] < needY) drop = maxOf(drop, needY - h[1])
                }
            }
            if (drop != 0f) for (j in b.y.indices) b.y[j] += drop
            // Each hip up or down (up to 8 cm) so its leg has the knee bend the video shows. The far
            // hip is hidden behind the body down the line, so its height in the picture is the least
            // sure; this tilts the pelvis instead. The upper body moves by the average.
            val trailLift = if (timesUs[i] > addrT) lift[i] else 0f
            val hipDy = FloatArray(2) { k ->
                val f = feet[k]
                val h = pt(b, f.hip)
                val a = if (f === trail) floatArrayOf(f.ankleP[0], f.ankleP[1] - trailLift * 0.4f, f.ankleP[2]) else f.ankleP
                val horiz = (a[0] - h[0]) * (a[0] - h[0]) + (a[2] - h[2]) * (a[2] - h[2])
                val sp = spans[i][k]
                if (sp * sp <= horiz) 0f else (a[1] - sqrt(sp * sp - horiz) - h[1]).coerceIn(-0.08f, 0.08f)
            }
            val mean = (hipDy[0] + hipDy[1]) / 2
            for (j in b.y.indices) b.y[j] += mean
            for (k in feet.indices) b.y[feet[k].hip] += hipDy[k] - mean
            for (f in feet) {
                var heel = f.heelP; var ankle = f.ankleP
                if (f === trail && timesUs[i] > addrT) {
                    // Rotate heel and ankle about the ball of the foot, by the lift seen in the video.
                    val ball = add(f.heelP, scale(f.dir, ballLen))
                    fun rot(p: FloatArray, a: Float): FloatArray {
                        val r = sub(p, ball)
                        val along = dot(r, f.dir); val up = -r[1]
                        // Points behind the ball (along < 0) rise as the heel lifts.
                        val na = along * kotlin.math.cos(a) + up * kotlin.math.sin(a)
                        val nu = -along * kotlin.math.sin(a) + up * kotlin.math.cos(a)
                        val side = sub(r, add(scale(f.dir, along), floatArrayOf(0f, r[1], 0f)))
                        return add(add(ball, add(scale(f.dir, na), side)), floatArrayOf(0f, -nu, 0f))
                    }
                    val l = lift[i]
                    val maxL = 0.85f * ballLen
                    if (l > 0f) {
                        val a = kotlin.math.asin((l.coerceAtMost(maxL) / ballLen).toDouble()).toFloat()
                        heel = rot(heel, a); ankle = rot(ankle, a)
                    }
                }
                if (!twoBone(b, f.hip, f.knee, f.ankle, ankle, f.thigh, f.shin)) unreachable++
                set(b, f.heel, heel); set(b, f.toe, f.toeP)
            }
            // Fade joints the cleanup moved far from what the model said (feet are planted on purpose).
            val r = raw[i]!!
            for (j in b.conf.indices) {
                val moved = norm(floatArrayOf(b.x[j] - r.x[j] - d[0] - pd[0], b.y[j] - r.y[j] - d[1] - pd[1] - drop, b.z[j] - r.z[j] - d[2] - pd[2]))
                b.conf[j] = if (j in 25..32) maxOf(r.conf[j], 0.8f) else r.conf[j] * if (moved > 0.08f) 0.4f else 1f
            }
            for (j in b.x.indices) { b.x[j] *= scale; b.y[j] *= scale; b.z[j] *= scale }
            out += b
        }
        if (unreachable > 0) android.util.Log.i("SwingTiming", "3D cleanup: leg could not reach the planted foot on $unreachable leg-frames")
        return Result(out, scale, estH * scale, pitch)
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

    /**
     * Two-bone reach: puts [end] at [target] (or as near as the bones allow) from [root],
     * with [mid] on the side it was on. Returns false when the target was out of reach.
     */
    private fun twoBone(b: Body3D, root: Int, mid: Int, end: Int, target: FloatArray, l1: Float, l2: Float): Boolean {
        val r = pt(b, root)
        var toT = sub(target, r)
        var d = norm(toT)
        val reach = d <= l1 + l2 - 1e-3f
        if (!reach) { toT = scaleTo(toT, l1 + l2 - 1e-3f); d = l1 + l2 - 1e-3f }
        if (d < 1e-4f) return reach
        val a = (l1 * l1 - l2 * l2 + d * d) / (2 * d)
        val h = sqrt(maxOf(0f, l1 * l1 - a * a))
        val axis = scaleTo(toT, 1f)
        val base = add(r, scale(axis, a))
        val hint = sub(pt(b, mid), base)
        val perp = sub(hint, scale(axis, dot(hint, axis)))
        val dir = if (norm(perp) > 1e-5f) scaleTo(perp, 1f) else anyPerp(axis)
        set(b, mid, add(base, scale(dir, h)))
        set(b, end, add(r, toT))
        return reach
    }

    /** Solves the 3x3 system m x = g (Cramer's rule). */
    private fun solve3(m: Array<FloatArray>, g: FloatArray): FloatArray {
        fun det(a: Array<FloatArray>) = a[0][0] * (a[1][1] * a[2][2] - a[1][2] * a[2][1]) -
            a[0][1] * (a[1][0] * a[2][2] - a[1][2] * a[2][0]) + a[0][2] * (a[1][0] * a[2][1] - a[1][1] * a[2][0])
        val d = det(m)
        if (abs(d) < 1e-9f) return FloatArray(3)
        return FloatArray(3) { c -> det(Array(3) { r -> FloatArray(3) { k -> if (k == c) g[r] else m[r][k] } }) / d }
    }

    /** Centred moving average over +-[halfUs] of real time. */
    private fun smoothTime(v: Array<FloatArray>, t: LongArray, halfUs: Long): List<FloatArray> {
        val n = v.size
        return List(n) { i ->
            var lo = i; while (lo > 0 && t[i] - t[lo - 1] <= halfUs) lo--
            var hi = i; while (hi < n - 1 && t[hi + 1] - t[i] <= halfUs) hi++
            val c = (hi - lo + 1).toFloat()
            floatArrayOf((lo..hi).sumOf { v[it][0].toDouble() }.toFloat() / c, (lo..hi).sumOf { v[it][1].toDouble() }.toFloat() / c,
                (lo..hi).sumOf { v[it][2].toDouble() }.toFloat() / c)
        }
    }

    // Bones for building from the video, parent to child. 33 = hip middle (root), 34 = shoulder middle.
    private val VIDEO_BONES = listOf(
        33 to 23, 33 to 24, 33 to 34, 34 to 11, 34 to 12, 34 to 0,
        11 to 13, 13 to 15, 15 to 17, 15 to 19, 15 to 21, 12 to 14, 14 to 16, 16 to 18, 16 to 20, 16 to 22,
        23 to 25, 25 to 27, 27 to 29, 27 to 31, 24 to 26, 26 to 28, 28 to 30, 28 to 32,
    )

    /** Point of a body including the two virtual middles (33 hips, 34 shoulders). */
    private fun ptV(b: Body3D, i: Int) = when (i) { 33 -> mid(b, 23, 24); 34 -> mid(b, 11, 12); else -> pt(b, i) }

    /**
     * One frame built from the video. Left/right and up/down of every joint come from the
     * picture (perspective: focal length guessed as 0.8 x the long side; distance from the
     * body's picture scale). Depth per bone: where the bone points along the view, from its
     * length (the picture shows only part of it); where it lies across the picture, the
     * pose model's depth, limited to what the length allows. Legs keep the model's depth
     * (stance); knees sit between hip and ankle in depth, so their bend is the bend the
     * video shows. Head points follow the nose.
     */
    private fun fromVideo(p: PoseFrame, m: Body3D, len: Map<Pair<Int, Int>, Float>, s0: Double, w: Int, h: Int): Body3D {
        val fpx = 0.8 * maxOf(w, h)
        val dist = fpx / s0
        val cx = w / 2.0; val cy = h / 2.0
        fun u(i: Int) = when (i) { 33 -> (p.x[23] + p.x[24]) / 2.0 * w; 34 -> (p.x[11] + p.x[12]) / 2.0 * w; else -> p.x[i] * w.toDouble() }
        fun v(i: Int) = when (i) { 33 -> (p.y[23] + p.y[24]) / 2.0 * h; 34 -> (p.y[11] + p.y[12]) / 2.0 * h; else -> p.y[i] * h.toDouble() }
        val z = DoubleArray(35); val have = BooleanArray(35); have[33] = true
        fun xm(i: Int, zz: Double) = (u(i) - cx) * (dist + zz) / fpx
        fun ym(i: Int, zz: Double) = (v(i) - cy) * (dist + zz) / fpx
        repeat(3) {
            for ((pa, ch) in VIDEO_BONES) {
                if (pa in 23..28) continue // legs below
                val zc = if (have[ch]) z[ch] else z[pa]
                val dx = xm(ch, zc) - xm(pa, z[pa]); val dy = ym(ch, zc) - ym(pa, z[pa])
                val l = sqrt(dx * dx + dy * dy)
                val bl = len.getValue(pa to ch).toDouble()
                val cap = sqrt(maxOf(0.0, bl * bl - l * l))
                val dm = (ptV(m, ch)[2] - ptV(m, pa)[2]).toDouble()
                val tay = if (dm >= 0) cap else -cap
                val wgt = ((0.9 - l / maxOf(bl, 1e-6)) / 0.3).coerceIn(0.0, 1.0)
                z[ch] = z[pa] + wgt * tay + (1 - wgt) * dm.coerceIn(-cap, cap)
                have[ch] = true
            }
        }
        // Legs lie almost flat to the camera, so their length says nothing about depth. The model's
        // gap between the ankles is kept (stance: it gives 30 to 46 cm, about shoulder width), but
        // centred under the hips: the model slants both legs about 30 cm toward the target.
        // The knee sits between hip and ankle, the foot follows the ankle.
        val ankMid = (m.z[27] + m.z[28]) / 2.0
        for ((hp, kn, an) in listOf(Triple(23, 25, 27), Triple(24, 26, 28))) {
            z[an] = z[33] + (m.z[an] - ankMid)
            val a = kotlin.math.hypot(u(kn) - u(hp), v(kn) - v(hp)); val b = kotlin.math.hypot(u(an) - u(kn), v(an) - v(kn))
            z[kn] = z[hp] + (z[an] - z[hp]) * a / maxOf(a + b, 1e-6)
            for (f in if (an == 27) intArrayOf(29, 31) else intArrayOf(30, 32)) z[f] = z[an] + (m.z[f] - m.z[an])
        }
        val out = Body3D(FloatArray(33), FloatArray(33), FloatArray(33), p.visibility.copyOf())
        val rx = xm(33, 0.0); val ry = ym(33, 0.0)
        for (i in 0 until 33) {
            if (i in 1..10) continue
            out.x[i] = (xm(i, z[i]) - rx).toFloat(); out.y[i] = (ym(i, z[i]) - ry).toFloat(); out.z[i] = z[i].toFloat()
        }
        for (i in 1..10) { // eyes, ears, mouth: picture position, the model's depth offset from the nose
            val zz = z[0] + (m.z[i] - m.z[0])
            out.x[i] = (xm(i, zz) - rx).toFloat(); out.y[i] = (ym(i, zz) - ry).toFloat(); out.z[i] = zz.toFloat()
        }
        return out
    }

    /**
     * Levels points for a camera looking down by [pitch] radians. Heights come from the picture,
     * where a point farther along the target line looks higher; depths come from the pose model
     * and bone lengths, which already behave as if level (turning them too tipped the spine about
     * 20 degrees toward the target on the range clips). So only heights change.
     */
    fun level(x: FloatArray, y: FloatArray, z: FloatArray, pitch: Float) {
        val c = kotlin.math.cos(pitch); val s = kotlin.math.sin(pitch)
        for (j in y.indices) y[j] = (y[j] + z[j] * s) / c
    }

    /** Picture pixels per model metre (weak perspective fit on visible body joints). */
    fun pixelsPerMetre(p: PoseFrame, w: Int, h: Int): Double? {
        val j = intArrayOf(11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28).filter { p.visibility[it] > 0.5f }
        if (j.size < 6) return null
        val mx = j.sumOf { p.worldX[it].toDouble() } / j.size; val my = j.sumOf { p.worldY[it].toDouble() } / j.size
        val mu = j.sumOf { p.x[it].toDouble() * w } / j.size; val mv = j.sumOf { p.y[it].toDouble() * h } / j.size
        var num = 0.0; var den = 0.0
        for (k in j) {
            val ax = p.worldX[k] - mx; val ay = p.worldY[k] - my
            num += ax * (p.x[k] * w - mu) + ay * (p.y[k] * h - mv); den += ax * ax + ay * ay
        }
        return if (den < 1e-9 || num <= 0) null else num / den
    }

    private data class Quad(val wrist: Int, val target: FloatArray, val elbow: Int, val shoulder: Int)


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
