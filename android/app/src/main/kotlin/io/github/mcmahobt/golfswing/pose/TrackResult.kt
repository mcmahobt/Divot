package io.github.mcmahobt.golfswing.pose

/** Result of tracking a clip (see ScanRun), with timings to compare models. */
class TrackResult(
    val model: PoseModel,
    val poses: Array<PoseFrame?>,
    val decodeMs: Long,
    val poseMs: Long,
    val totalMs: Long,
    /** Frame ranges that were tracked at full rate. Null = all. */
    val windows: List<IntRange>? = null,
    /** Time the clubhead model was busy, ms (it runs alongside body tracking). */
    val clubMs: Long = 0,
) {
    val framesWithBody: Int get() = poses.count { it != null }
    /** Pose time per tracked frame (all passes) over frames that kept a body. */
    val poseMsPerFrame: Double get() = if (framesWithBody == 0) 0.0 else poseMs.toDouble() / framesWithBody
}
