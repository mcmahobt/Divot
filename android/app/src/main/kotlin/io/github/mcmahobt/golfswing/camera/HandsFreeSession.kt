package io.github.mcmahobt.golfswing.camera

import android.content.Context
import android.util.Log
import android.view.SurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One clip saved by the hands-free recorder. */
data class Capture(val file: File, val label: String, val confirmed: Boolean?)

/**
 * Brief step 2: rolling 240 fps buffer, impact sound trigger, confirmed by
 * body motion. Saves about 3.5 s before impact and 1.5 s after.
 */
class HandsFreeSession(private val context: Context, private val scope: CoroutineScope, val option: SpeedOption) {

    var status by mutableStateOf("Starting...")
        private set
    var captures by mutableStateOf<List<Capture>>(emptyList())
        private set
    /** Testing aid: keep clips even when the body check does not see a swing. */
    var keepUnconfirmed by mutableStateOf(false)

    private var recorder: RollingRecorder? = null
    private var listener: ImpactListener? = null
    private var body: LiveBodyCheck? = null
    @Volatile private var saving = false

    val level get() = listener?.level ?: 0f
    val handHeight get() = body?.lastHeight ?: Float.NaN
    val framesEncoded get() = recorder?.framesEncoded ?: 0L

    suspend fun start(preview: android.view.Surface, view: SurfaceView) {
        val rec = RollingRecorder(context, option).also { recorder = it }
        rec.start(preview)
        // Wait for the first frames, so we know which clock the camera uses.
        var waited = 0
        while (rec.bootClock == null && waited < 3000 && !stopped) { delay(50); waited += 50 }
        if (stopped) { rec.stop(); return }  // Stop was tapped while starting.
        val boot = rec.bootClock ?: error("The camera sent no frames")
        body = LiveBodyCheck(context, view, rec.sensorOrientation, rec::nowUs).also { it.start() }
        listener = ImpactListener(context, boot) { t, peak, ratio -> scope.launch { onImpact(t, peak, ratio) } }.also { it.start() }
        status = "Listening. Swing when ready."
        LiveBodyCheck.logFile = java.io.File(context.getExternalFilesDir(null), "handsfree_log.txt")
        LiveBodyCheck.note("Hands-free started: ${option.label}, clock=${if (boot) "boot" else "monotonic"}")
    }

    @Volatile private var stopped = false

    fun stop() {
        stopped = true
        listener?.stop(); listener = null
        body?.stop(); body = null
        recorder?.stop(); recorder = null
    }

    private suspend fun onImpact(tUs: Long, peak: Float, ratio: Float) {
        val rec = recorder ?: return
        if (saving) return
        saving = true
        try {
            status = "Heard a hit. Saving..."
            val lagMs = (rec.nowUs() - tUs) / 1000
            LiveBodyCheck.note(String.format(Locale.US, "Impact sound: peak %.2f, %.1fx, heard %d ms late", peak, ratio, lagMs))
            // Wait for the follow-through to be filmed.
            var waited = 0
            while (rec.latestPtsUs < tUs + AFTER_US && waited < 4000) { delay(50); waited += 50 }
            val confirmed = body?.confirms(tUs)
            // Brief: save only when body motion confirms the swing.
            if (confirmed != true && !keepUnconfirmed) {
                val why = if (confirmed == false) "saw no swing" else "could not see the body"
                LiveBodyCheck.note("Impact ignored: $why")
                status = "Heard a sound but $why. Ignored."
                return
            }
            val dir = File(context.getExternalFilesDir(null), "captured").apply { mkdirs() }
            val stamp = SimpleDateFormat("HHmmss", Locale.US).format(Date())
            val out = File(dir, "swing_$stamp.mp4")
            val frames = withContext(Dispatchers.IO) { rec.save(tUs - BEFORE_US, tUs + AFTER_US, out) }
            val note = when (confirmed) { true -> "swing seen"; false -> "no swing seen"; null -> "body not checked" }
            captures = captures + Capture(out, "${SimpleDateFormat("h:mm:ss", Locale.US).format(Date())} ($note)", confirmed)
            LiveBodyCheck.note("Captured ${out.name}: $frames frames, ${out.length() / 1024} KB, $note")
            status = "Saved swing ${captures.size} ($note). Listening."
        } catch (e: Exception) {
            Log.e(TAG, "Capture failed", e)
            status = "Save failed: ${e.message}. Listening."
        } finally {
            saving = false
        }
    }

    companion object {
        const val TAG = "SwingTiming"
        const val BEFORE_US = 3_500_000L
        const val AFTER_US = 1_500_000L
    }
}
