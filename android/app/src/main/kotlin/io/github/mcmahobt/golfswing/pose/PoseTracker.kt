package io.github.mcmahobt.golfswing.pose

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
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
)

/** Runs MediaPipe Pose Landmarker over frames in time order (VIDEO mode). */
class PoseTracker(context: Context, model: PoseModel) : Closeable {
    private val landmarker: PoseLandmarker = PoseLandmarker.createFromOptions(
        context,
        PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(model.asset).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumPoses(1)
            .build(),
    )

    /** [timestampMs] must increase on every call. */
    fun detect(bitmap: Bitmap, timestampMs: Long): PoseFrame? {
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
