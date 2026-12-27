package io.github.mcmahobt.golfswing.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.media.MediaRecorder
import android.util.Size

/** A recording mode another app can ask the camera for. */
data class SpeedOption(
    val cameraId: String,
    val size: Size,
    val fps: Int,
    /** True if it needs Android's "constrained high speed" session (how apps reach 120/240). */
    val highSpeed: Boolean,
) {
    val label get() = "${fps} fps, ${size.width}x${size.height}" + if (highSpeed) " (high-speed mode)" else ""
}

/**
 * Asks Android what each camera offers to third-party apps. Samsung's own
 * camera app can do more than this; this is what our app can reach.
 */
object CameraProbe {

    class Result(val report: String, val options: List<SpeedOption>) {
        /** Best for golf: back camera, highest fps, then 1080p over 720p. */
        val best: SpeedOption?
            get() = options.sortedWith(
                compareByDescending<SpeedOption> { it.fps }
                    .thenByDescending { it.size.width * it.size.height.coerceAtMost(1080) }
                    .thenBy { if (it.size.height <= 1080) 0 else 1 },
            ).firstOrNull()
    }

    fun probe(context: Context): Result {
        val cm = context.getSystemService(CameraManager::class.java)
        val sb = StringBuilder()
        val options = mutableListOf<SpeedOption>()
        for (id in cm.cameraIdList) {
            val c = cm.getCameraCharacteristics(id)
            val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraMetadata.LENS_FACING_BACK -> "back"
                CameraMetadata.LENS_FACING_FRONT -> "front"
                else -> "external"
            }
            val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "legacy"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "limited"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "full"
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "level 3"
                else -> "other"
            }
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
            val hsCap = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO in caps
            val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString { "%.1f".format(it) }
            val physical = c.physicalCameraIds
            sb.append("Camera $id: $facing, $level, focal $focal mm")
            if (physical.isNotEmpty()) sb.append(", made of cameras ${physical.joinToString()}")
            sb.append('\n')

            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
            val ae = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.joinToString { "[${it.lower},${it.upper}]" }
            sb.append("  Normal frame-rate ranges: $ae\n")

            // Normal video: the fastest fps each common size allows.
            for (s in listOf(Size(1920, 1080), Size(1280, 720), Size(3840, 2160))) {
                val sizes = map.getOutputSizes(MediaRecorder::class.java)
                if (sizes == null || s !in sizes) continue
                val minNs = map.getOutputMinFrameDuration(MediaRecorder::class.java, s)
                val maxFps = if (minNs > 0) (1e9 / minNs).toInt() else 0
                sb.append("  Normal video ${s.width}x${s.height}: up to $maxFps fps\n")
                if (facing == "back" && maxFps >= 60) options += SpeedOption(id, s, minOf(maxFps, 60), highSpeed = false)
            }

            if (hsCap) {
                val hsSizes = map.highSpeedVideoSizes
                for (s in hsSizes) {
                    val ranges = map.getHighSpeedVideoFpsRangesFor(s)
                    sb.append("  High-speed ${s.width}x${s.height}: ${ranges.joinToString { "[${it.lower},${it.upper}]" }}\n")
                    if (facing == "back") {
                        ranges.filter { it.lower == it.upper }.forEach { options += SpeedOption(id, s, it.upper, highSpeed = true) }
                    }
                }
                if (hsSizes.isEmpty()) sb.append("  High-speed: capability listed but no sizes\n")
            } else {
                sb.append("  High-speed (120/240 fps) mode: not offered to apps\n")
            }
        }
        return Result(sb.toString(), options.distinct())
    }
}
