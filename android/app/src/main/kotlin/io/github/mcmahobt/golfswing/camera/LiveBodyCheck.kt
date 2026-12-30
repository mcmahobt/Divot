package io.github.mcmahobt.golfswing.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.pose.PoseModel
import io.github.mcmahobt.golfswing.pose.PoseTracker
import kotlin.coroutines.resume
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.math.hypot

/**
 * About 10 times a second, copies the preview, finds the body and records
 * hand height (torso lengths above the hips). Used to confirm that a loud
 * sound came with a swing: hands high shortly before, hands low at impact.
 */
class LiveBodyCheck(
    private val context: Context,
    private val view: SurfaceView,
    private val sensorOrientation: Int,
    private val nowUs: () -> Long,
) {
    private class Point(val tUs: Long, val height: Float)

    private val thread = HandlerThread("body").apply { start() }
    private val handler = Handler(thread.looper)
    private val history = ArrayDeque<Point>()
    @Volatile private var running = false
    private var tracker: PoseTracker? = null
    private var rotate: Boolean? = null

    @Volatile var lastHeight = Float.NaN
        private set
    @Volatile var bodySeen = false
        private set

    fun start() {
        running = true
        handler.post { tracker = PoseTracker(context, PoseModel.FULL); tick() }
    }

    fun stop() {
        running = false
        handler.post { tracker?.close(); tracker = null }
        thread.quitSafely()
        copyThread.quitSafely()
    }

    /** true = swing seen, false = body seen but no swing, null = not enough body data. */
    fun confirms(impactUs: Long): Boolean? {
        val pts = synchronized(history) { history.filter { it.tUs in (impactUs - 2_500_000)..(impactUs + 400_000) } }
        val seen = pts.filter { !it.height.isNaN() }
        if (seen.size < 5) { note("Body check: body seen in only ${seen.size} of ${pts.size} copies around the sound"); return null }
        val high = seen.filter { it.tUs < impactUs }.maxOfOrNull { it.height } ?: return false
        val low = seen.filter { it.tUs in (impactUs - 300_000)..(impactUs + 400_000) }.minOfOrNull { it.height } ?: return null
        note(String.format(java.util.Locale.US, "Body check: hands high %.2f before, low %.2f near impact, %d samples", high, low, seen.size))
        return high >= 0.7f && low <= 0.5f
    }

    private fun tick() {
        if (!running) return
        val started = System.nanoTime()
        val t = nowUs()
        val h = runCatching { measure() }.onFailure { Log.w(TAG, "Body check frame failed", it) }.getOrNull()
        lastHeight = h ?: Float.NaN
        if (h != null) bodySeen = true
        synchronized(history) {
            history.addLast(Point(t, h ?: Float.NaN))
            while (history.isNotEmpty() && t - history.first().tUs > 10_000_000) history.removeFirst()
        }
        ticks++
        if (h != null) found++
        if (ticks % 30 == 0) {
            note(
                "Body check last 30 frames: copied $copied, body found $found, upright=${rotate}, " +
                    "brightness ${"%.0f".format(brightness)}, hands ${"%.2f".format(lastHeight)}",
            )
            copied = 0; found = 0
        }
        val spentMs = (System.nanoTime() - started) / 1_000_000
        handler.postDelayed({ tick() }, maxOf(0L, 100L - spentMs))
    }

    private fun measure(): Float? {
        if (!view.holder.surface.isValid) return null
        val raw = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        val ok = runBlocking {
            suspendCancellableCoroutine { cont ->
                PixelCopy.request(view, raw, { cont.resume(it == PixelCopy.SUCCESS) }, handler2)
            }
        }
        if (!ok) { raw.recycle(); return null }
        copied++
        brightness = averageBrightness(raw)
        val turned = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(sensorOrientation.toFloat()) }, true)
        val tracker = tracker ?: return null
        val ms = System.nanoTime() / 1_000_000
        // The copy may or may not already be upright; try the turned one first, remember what works.
        val pose = when (rotate) {
            true -> tracker.detect(turned, ms)
            false -> tracker.detect(raw, ms)
            null -> tracker.detect(turned, ms)?.also { rotate = true } ?: tracker.detect(raw, ms + 1)?.also { rotate = false }
        }
        val img = if (rotate == false) raw else turned
        val h = pose?.let { handHeight(it, img.width.toFloat(), img.height.toFloat()) }
        raw.recycle(); if (turned !== raw) turned.recycle()
        return h
    }

    private fun handHeight(p: PoseFrame, w: Float, h: Float): Float? {
        val shX = (p.x[11] + p.x[12]) / 2 * w; val shY = (p.y[11] + p.y[12]) / 2 * h
        val hipX = (p.x[23] + p.x[24]) / 2 * w; val hipY = (p.y[23] + p.y[24]) / 2 * h
        val torso = hypot(shX - hipX, shY - hipY)
        if (torso < 1f) return null
        // Wrists weighted by visibility, as in the swing finder (one is often hidden at the top).
        return (hipY - io.github.mcmahobt.golfswing.swing.SwingFinder.handsY(p) * h) / torso
    }

    private var ticks = 0
    private var copied = 0
    private var found = 0
    private var brightness = 0.0

    /** Mean of R, G and B over a sparse grid, 0..255. */
    private fun averageBrightness(b: Bitmap): Double {
        var sum = 0L; var n = 0
        for (y in 0 until b.height step 9) for (x in 0 until b.width step 9) {
            val c = b.getPixel(x, y)
            sum += ((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255); n += 3
        }
        return if (n > 0) sum.toDouble() / n else 0.0
    }

    // PixelCopy needs a thread other than the one waiting for it.
    private val copyThread = HandlerThread("copy").apply { start() }
    private val handler2 = Handler(copyThread.looper)

    companion object {
        const val TAG = "SwingTiming"

        /**
         * Logs [line] and keeps it in files/handsfree_log.txt (last ~200 KB), so a session on the
         * course can be checked later even after the phone restarts and logcat is gone.
         */
        @Volatile var logFile: java.io.File? = null
        fun note(line: String) {
            Log.i(TAG, line)
            val f = logFile ?: return
            runCatching {
                synchronized(this) {
                    if (f.length() > 200_000) f.writeText(f.readLines().takeLast(800).joinToString("\n", postfix = "\n"))
                    f.appendText(java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS ", java.util.Locale.US).format(java.util.Date()) + line + "\n")
                }
            }
        }
    }
}
