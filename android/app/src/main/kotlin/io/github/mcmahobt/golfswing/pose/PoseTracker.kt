package io.github.mcmahobt.golfswing.pose

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import java.io.Closeable

enum class PoseModel(val label: String, val asset: String) {
    FULL("Full", "pose_landmarker_full.task"),
    HEAVY("Heavy", "pose_landmarker_heavy.task"),
}

/**
 * One frame's body pose: MediaPipe's 33 landmarks.
 * x, y are 0..1 across the image. visibility is 0..1 (how sure the model is).
 * world* are metres, centred on the hips, kept for the 3D view later.
 */
class PoseFrame(
    val x: FloatArray,
    val y: FloatArray,
    val visibility: FloatArray,
    val worldX: FloatArray,
    val worldY: FloatArray,
    val worldZ: FloatArray,
) {
    /** Clubhead, filled in by ClubDetector on fully tracked frames. */
    var club: io.github.mcmahobt.golfswing.club.ClubPoint? = null
}

/**
 * Runs MediaPipe Pose Landmarker over frames in time order (VIDEO mode).
 * Uses the GPU when [useGpu] is set and the GPU starts, else the CPU.
 */
class PoseTracker(context: Context, model: PoseModel, useGpu: Boolean = USE_GPU) : Closeable {
    /** "GPU" or "CPU": which one is actually running. */
    val delegate: String
    private val landmarker: PoseLandmarker

    init {
        fun create(d: Delegate) = PoseLandmarker.createFromOptions(
            context,
            PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(model.asset).setDelegate(d).build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumPoses(1)
                .build(),
        )
        val t0 = SystemClock.elapsedRealtime()
        var gpuError: Throwable? = null
        val gpu = if (useGpu) runCatching { create(Delegate.GPU) }.onFailure { gpuError = it }.getOrNull() else null
        landmarker = gpu ?: create(Delegate.CPU)
        delegate = if (gpu != null) "GPU" else "CPU"
        if (!loggedOnce) {
            loggedOnce = true
            Log.i("SwingTiming", "Pose model ${model.label} on $delegate, started in ${SystemClock.elapsedRealtime() - t0} ms" +
                (gpuError?.let { " (GPU failed: ${it.message})" } ?: ""))
        }
    }

    /** Timestamp of the last frame given to [detect], ms. */
    var lastTs = -1L
        private set

    /** [timestampMs] must increase on every call. */
    fun detect(bitmap: Bitmap, timestampMs: Long): PoseFrame? {
        lastTs = timestampMs
        val result = landmarker.detectForVideo(BitmapImageBuilder(bitmap).build(), timestampMs)
        val lms = result.landmarks().firstOrNull() ?: return null
        val world = result.worldLandmarks().firstOrNull()
        val n = lms.size
        return PoseFrame(
            x = FloatArray(n) { lms[it].x() },
            y = FloatArray(n) { lms[it].y() },
            visibility = FloatArray(n) { lms[it].visibility().orElse(0f) },
            worldX = FloatArray(n) { world?.getOrNull(it)?.x() ?: 0f },
            worldY = FloatArray(n) { world?.getOrNull(it)?.y() ?: 0f },
            worldZ = FloatArray(n) { world?.getOrNull(it)?.z() ?: 0f },
        )
    }

    override fun close() = landmarker.close()

    companion object {
        /** Try the GPU first. First test, 2026-12-27. */
        const val USE_GPU = true
        @Volatile private var loggedOnce = false

        /** Body connections to draw (MediaPipe landmark numbers). Face left out. */
        val BONES = listOf(
            11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16,
            11 to 23, 12 to 24, 23 to 24,
            23 to 25, 25 to 27, 24 to 26, 26 to 28,
            27 to 29, 29 to 31, 27 to 31, 28 to 30, 30 to 32, 28 to 32,
            15 to 17, 15 to 19, 17 to 19, 16 to 18, 16 to 20, 18 to 20,
        )
    }
}
