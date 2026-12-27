package io.github.mcmahobt.golfswing.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.view.Surface
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/**
 * Films continuously at [option]'s speed and keeps only the last
 * [bufferUs] of encoded video in memory. [save] writes a window of it to a
 * file. Video only (high-speed mode does not take audio).
 */
class RollingRecorder(private val context: Context, private val option: SpeedOption, private val bufferUs: Long = 7_000_000L) {

    private class Sample(val data: ByteArray, val ptsUs: Long, val key: Boolean)

    private val camThread = HandlerThread("camera").apply { start() }
    private val camHandler = Handler(camThread.looper)
    private val encThread = HandlerThread("encoder").apply { start() }
    private val encHandler = Handler(encThread.looper)
    private val executor = Executor { camHandler.post(it) }

    private val ring = ArrayDeque<Sample>()
    private var codec: MediaCodec? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    @Volatile private var outFormat: MediaFormat? = null

    @Volatile var latestPtsUs = -1L
        private set
    @Volatile var framesEncoded = 0L
        private set
    /** True if frame times use the boot clock (elapsedRealtime), false for System.nanoTime. Known after the first frame. */
    @Volatile var bootClock: Boolean? = null
        private set
    val sensorOrientation: Int

    init {
        val cm = context.getSystemService(CameraManager::class.java)
        sensorOrientation = cm.getCameraCharacteristics(option.cameraId).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    }

    /** Current time on the same clock as frame times, in microseconds. */
    fun nowUs(): Long = if (bootClock == false) System.nanoTime() / 1000 else SystemClock.elapsedRealtimeNanos() / 1000

    @SuppressLint("MissingPermission")
    suspend fun start(preview: Surface) {
        val enc = createEncoder()
        codec = enc
        val input = enc.createInputSurface()
        enc.start()
        val cm = context.getSystemService(CameraManager::class.java)
        val dev = open(cm, option.cameraId).also { device = it }
        val surfaces = listOf(preview, input)
        val s = createSession(dev, surfaces).also { session = it }
        val req = dev.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            surfaces.forEach { addTarget(it) }
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(option.fps, option.fps))
            // First phone test came out badly blurred: switch on video autofocus explicitly.
            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        }.build()
        if (s is CameraConstrainedHighSpeedCaptureSession) {
            s.setRepeatingBurst(s.createHighSpeedRequestList(req), null, camHandler)
        } else {
            s.setRepeatingRequest(req, null, camHandler)
        }
    }

    fun stop() {
        runCatching { session?.stopRepeating() }
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        session = null; device = null; codec = null
        synchronized(ring) { ring.clear() }
        camThread.quitSafely()
        encThread.quitSafely()
    }

    /**
     * Writes frames from [fromUs] to [toUs] (frame clock) to [out]. Starts at
     * the keyframe before [fromUs], so it can begin up to 1 s early.
     * Returns the number of frames written.
     */
    fun save(fromUs: Long, toUs: Long, out: File): Int {
        val format = outFormat ?: error("Encoder not ready")
        val samples = synchronized(ring) { ring.filter { it.ptsUs <= toUs } }
        var startIdx = samples.indexOfLast { it.key && it.ptsUs <= fromUs }
        if (startIdx < 0) startIdx = samples.indexOfFirst { it.key }
        require(startIdx >= 0) { "No keyframe in buffer" }
        val base = samples[startIdx].ptsUs
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var count = 0
        try {
            muxer.setOrientationHint(sensorOrientation)
            val track = muxer.addTrack(format)
            muxer.start()
            val info = MediaCodec.BufferInfo()
            for (i in startIdx until samples.size) {
                val smp = samples[i]
                info.set(0, smp.data.size, smp.ptsUs - base, if (smp.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(track, ByteBuffer.wrap(smp.data), info)
                count++
            }
            muxer.stop()
        } finally {
            muxer.release()
        }
        return count
    }

    private fun createEncoder(): MediaCodec {
        fun format(withRate: Boolean) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, option.size.width, option.size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, if (option.fps >= 120) 60_000_000 else 20_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, option.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (withRate) {
                setInteger(MediaFormat.KEY_OPERATING_RATE, option.fps)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
            }
        }
        val callback = object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {}
            override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                try {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val buf = codec.getOutputBuffer(index) ?: return
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size).also { buf.get(it) }
                        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        if (bootClock == null) pickClock(info.presentationTimeUs)
                        synchronized(ring) {
                            ring.addLast(Sample(bytes, info.presentationTimeUs, key))
                            while (ring.size > 1 && info.presentationTimeUs - ring.first().ptsUs > bufferUs) ring.removeFirst()
                        }
                        latestPtsUs = info.presentationTimeUs
                        framesEncoded++
                    }
                } finally {
                    runCatching { codec.releaseOutputBuffer(index, false) }
                }
            }
            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) { Log.e(TAG, "Encoder error", e) }
            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) { outFormat = format }
        }
        for (withRate in listOf(true, false)) {
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                c.setCallback(callback, encHandler)
                c.configure(format(withRate), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                Log.i(TAG, "Encoder ${c.name} configured, operating rate set: $withRate")
                return c
            } catch (e: Exception) {
                Log.w(TAG, "Encoder config failed (operating rate $withRate)", e)
                c.release()
            }
        }
        error("No encoder accepts ${option.label}")
    }

    /** Frame times come from the camera; find out which phone clock they match. */
    private fun pickClock(ptsUs: Long) {
        val boot = SystemClock.elapsedRealtimeNanos() / 1000
        val mono = System.nanoTime() / 1000
        bootClock = abs(ptsUs - boot) <= abs(ptsUs - mono)
        Log.i(TAG, "Frame clock: pts=$ptsUs boot=$boot mono=$mono -> ${if (bootClock == true) "boot" else "monotonic"}")
    }

    @SuppressLint("MissingPermission")
    private suspend fun open(cm: CameraManager, id: String): CameraDevice = suspendCancellableCoroutine { cont ->
        cm.openCamera(id, executor, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) = cont.resume(camera)
            override fun onDisconnected(camera: CameraDevice) {
                camera.close()
                if (cont.isActive) cont.resumeWithException(IllegalStateException("Camera disconnected"))
            }
            override fun onError(camera: CameraDevice, error: Int) {
                camera.close()
                if (cont.isActive) cont.resumeWithException(IllegalStateException("Camera error $error"))
            }
        })
    }

    private suspend fun createSession(dev: CameraDevice, surfaces: List<Surface>): CameraCaptureSession =
        suspendCancellableCoroutine { cont ->
            dev.createCaptureSession(
                SessionConfiguration(
                    if (option.highSpeed) SessionConfiguration.SESSION_HIGH_SPEED else SessionConfiguration.SESSION_REGULAR,
                    surfaces.map { OutputConfiguration(it) },
                    executor,
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) = cont.resume(session)
                        override fun onConfigureFailed(session: CameraCaptureSession) {
                            cont.resumeWithException(IllegalStateException("Camera refused this mode"))
                        }
                    },
                ),
            )
        }

    companion object { const val TAG = "SwingTiming" }
}
