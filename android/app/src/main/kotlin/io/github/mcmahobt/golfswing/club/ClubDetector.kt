package io.github.mcmahobt.golfswing.club

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import io.github.mcmahobt.golfswing.pose.PoseFrame
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Clubhead for one frame. x, y are 0..1 across the upright picture.
 * [visible] is the model's 0..1 belief that the clubhead can be seen;
 * [peak] is the heatmap strength at the chosen spot (0..1).
 */
class ClubPoint(val x: Float, val y: Float, val visible: Float, val peak: Float)

/**
 * Finds the clubhead with our own small model (club_v4.onnx, trained on the PC
 * from scratch; v2 2026-12-30 adds 3 other golfers' driver swings; v3 2027-01-01 adds 36 GolfDB pro iron swings; v4 adds pro frames near hip height both ways). It looks at a square crop centred on the hands,
 * CROP_TORSOS torso lengths wide, scaled to 192 x 192, and returns a 48 x 48
 * heatmap plus a visible/hidden score. Same crop as in training (makecrops.py).
 */
class ClubDetector(context: Context) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val crop = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(crop)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private val pixels = IntArray(S * S)
    /** Input buffers: one is being filled while others wait for or are in the model. */
    private val pool = java.util.concurrent.ArrayBlockingQueue<FloatBuffer>(POOL).apply {
        repeat(POOL) { add(FloatBuffer.allocate(3 * S * S)) }
    }

    init {
        val bytes = context.assets.open(ASSET).use { it.readBytes() }
        val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
        session = env.createSession(bytes, opts)
    }

    /** A crop ready for the model, with what is needed to map its answer back to the picture. */
    class Prepared internal constructor(internal val buf: FloatBuffer, internal val sc: Float, internal val hx: Float, internal val hy: Float, internal val w: Float, internal val h: Float)

    /** Null when the pose lacks hands or shoulders/hips to size the crop. */
    fun detect(bmp: Bitmap, pose: PoseFrame): ClubPoint? = prepare(bmp, pose)?.let { run(it) }

    /**
     * Cuts the crop out of [bmp] (which may be reused right after). Call from one thread.
     * Waits if all input buffers are still queued for the model. Null as for [detect].
     */
    fun prepare(bmp: Bitmap, pose: PoseFrame): Prepared? {
        if (pose.x.size < 25) return null
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val hx = (pose.x[15] + pose.x[16] + pose.x[19] + pose.x[20]) / 4 * w
        val hy = (pose.y[15] + pose.y[16] + pose.y[19] + pose.y[20]) / 4 * h
        val torso = hypot(
            (pose.x[11] + pose.x[12]) / 2 * w - (pose.x[23] + pose.x[24]) / 2 * w,
            (pose.y[11] + pose.y[12]) / 2 * h - (pose.y[23] + pose.y[24]) / 2 * h,
        )
        if (torso < 4f) return null
        val sc = S / (CROP_TORSOS * torso)
        // Same mapping as training: crop = (image - hands) * sc + S/2.
        matrix.setScale(sc, sc)
        matrix.postTranslate(S / 2f - hx * sc, S / 2f - hy * sc)
        crop.eraseColor(Color.BLACK)
        canvas.drawBitmap(bmp, matrix, paint)
        crop.getPixels(pixels, 0, S, 0, 0, S, S)
        val input = pool.take()
        input.clear()
        val plane = S * S
        for (i in 0 until plane) {
            val c = pixels[i]
            input.put(i, ((c shr 16) and 0xFF) / 255f - 0.5f)
            input.put(plane + i, ((c shr 8) and 0xFF) / 255f - 0.5f)
            input.put(2 * plane + i, (c and 0xFF) / 255f - 0.5f)
        }
        input.rewind()
        return Prepared(input, sc, hx, hy, w, h)
    }

    /** Runs the model on a prepared crop (any one thread at a time) and frees its buffer. */
    fun run(p: Prepared): ClubPoint {
        try {
            OnnxTensor.createTensor(env, p.buf, longArrayOf(1, 3, S.toLong(), S.toLong())).use { t ->
                session.run(mapOf("crop" to t)).use { out ->
                    @Suppress("UNCHECKED_CAST")
                    val heat = (out[0].value as Array<Array<FloatArray>>)[0]
                    val vis = sigmoid((out[1].value as FloatArray)[0])
                    var by = 0; var bx = 0; var best = Float.NEGATIVE_INFINITY
                    for (y in 0 until G) for (x in 0 until G) if (heat[y][x] > best) { best = heat[y][x]; by = y; bx = x }
                    // 3x3 weighted refinement around the peak (on 0..1 values).
                    var sw = 0f; var sx = 0f; var sy = 0f
                    for (y in maxOf(0, by - 1)..minOf(G - 1, by + 1)) for (x in maxOf(0, bx - 1)..minOf(G - 1, bx + 1)) {
                        val v = sigmoid(heat[y][x]); sw += v; sx += v * x; sy += v * y
                    }
                    val gx = if (sw > 0f) sx / sw else bx.toFloat()
                    val gy = if (sw > 0f) sy / sw else by.toFloat()
                    val cx = gx * R + (R - 1) / 2f
                    val cy = gy * R + (R - 1) / 2f
                    val ix = (cx - S / 2f) / p.sc + p.hx
                    val iy = (cy - S / 2f) / p.sc + p.hy
                    return ClubPoint(ix / p.w, iy / p.h, vis, sigmoid(best))
                }
            }
        } finally {
            pool.put(p.buf)
        }
    }

    override fun close() {
        session.close()
        crop.recycle()
    }

    companion object {
        const val ASSET = "club_v4.onnx"
        private const val S = 192
        private const val R = 4
        private const val G = S / R
        private const val CROP_TORSOS = 5.6f
        private const val POOL = 3
        private fun sigmoid(v: Float) = 1f / (1f + exp(-v))
    }
}
