package io.github.mcmahobt.golfswing.camera

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.util.Log
import kotlin.math.abs
import kotlin.math.max

/**
 * Listens for a sharp, loud click (club hitting ball) and reports when it
 * happened, on the boot or monotonic clock to match the camera's frame times.
 * Thresholds are first guesses; every loud sound is logged for tuning.
 */
class ImpactListener(
    private val context: Context,
    private val bootClock: Boolean,
    private val onImpact: (timeUs: Long, peak: Float, ratio: Float) -> Unit,
) {
    @Volatile var level = 0f       // recent peak, 0..1, for the on-screen meter
        private set
    @Volatile var source = ""
        private set

    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start() {
        running = true
        thread = Thread({ loop() }, "impact").apply { start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        val rate = 48_000
        val am = context.getSystemService(AudioManager::class.java)
        // UNPROCESSED skips noise suppression and auto gain, which flatten sharp clicks.
        val unprocessed = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val src = if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
        source = if (unprocessed) "unprocessed" else "voice recognition"
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(src, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, rate / 5))
        val block = ShortArray(rate / 100) // 10 ms
        val ts = AudioTimestamp()
        val timebase = if (bootClock) AudioTimestamp.TIMEBASE_BOOTTIME else AudioTimestamp.TIMEBASE_MONOTONIC
        var framesRead = 0L
        var background = 0.01f
        var lastTriggerFrame = -rate * 10L
        Log.i(TAG, "Impact listener on, source=$source")
        try {
            rec.startRecording()
            while (running) {
                val n = rec.read(block, 0, block.size)
                if (n <= 0) continue
                var peak = 0; var at = 0
                for (i in 0 until n) { val v = abs(block[i].toInt()); if (v > peak) { peak = v; at = i } }
                val p = peak / 32768f
                level = max(p, level * 0.9f)
                val ratio = p / background
                // Ignore the first 1.5 s: the microphone starts with a pop, and the background level is still unknown.
                val warmedUp = framesRead > rate * 3L / 2
                if (!warmedUp) background = max(background, p)
                if (warmedUp && p > 0.15f && ratio > 6f) {
                    val frame = framesRead + at
                    Log.i(TAG, String.format("Loud sound: peak %.2f, %.1fx background", p, ratio))
                    if (frame - lastTriggerFrame > rate * 3L && rec.getTimestamp(ts, timebase) == AudioRecord.SUCCESS) {
                        lastTriggerFrame = frame
                        val ns = ts.nanoTime + (frame - ts.framePosition) * 1_000_000_000L / rate
                        onImpact(ns / 1000, p, ratio)
                    }
                }
                // Background: slow average of block peaks, so one click does not raise it much.
                background = max(0.002f, background * 0.98f + p * 0.02f)
                framesRead += n
            }
        } catch (e: Exception) {
            Log.e(TAG, "Impact listener failed", e)
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }

    companion object { const val TAG = "SwingTiming" }
}
