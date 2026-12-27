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
import android.media.MediaRecorder
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.view.Surface
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Records a short silent clip at [option]'s speed so we can check what the
 * file really contains. Test tool for step 2, not the final recorder.
 */
class TestRecorder(private val context: Context) {

    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }

    @SuppressLint("MissingPermission")
    suspend fun record(option: SpeedOption, preview: Surface, out: File, seconds: Int, onRecording: () -> Unit) {
        val cm = context.getSystemService(CameraManager::class.java)
        val sensor = cm.getCameraCharacteristics(option.cameraId).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val recorder = MediaRecorder(context).apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setVideoSize(option.size.width, option.size.height)
            // Real-time file at the full rate (no slow-motion stretching), so timestamps show the true speed.
            setVideoFrameRate(option.fps)
            setVideoEncodingBitRate(if (option.fps >= 120) 60_000_000 else 20_000_000)
            setOrientationHint(sensor) // phone held upright, back camera
            setOutputFile(out.path)
            prepare()
        }
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var started = false
        try {
            device = open(cm, option.cameraId)
            val surfaces = listOf(preview, recorder.surface)
            session = createSession(device, surfaces, option.highSpeed)
            val req = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                surfaces.forEach { addTarget(it) }
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(option.fps, option.fps))
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }.build()
            if (session is CameraConstrainedHighSpeedCaptureSession) {
                session.setRepeatingBurst(session.createHighSpeedRequestList(req), null, handler)
            } else {
                session.setRepeatingRequest(req, null, handler)
            }
            recorder.start()
            started = true
            onRecording()
            delay(seconds * 1000L)
        } finally {
            runCatching { session?.stopRepeating() }
            if (started) runCatching { recorder.stop() }
            recorder.release()
            runCatching { session?.close() }
            runCatching { device?.close() }
        }
    }

    fun close() = thread.quitSafely()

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

    private suspend fun createSession(device: CameraDevice, surfaces: List<Surface>, highSpeed: Boolean): CameraCaptureSession =
        suspendCancellableCoroutine { cont ->
            val config = SessionConfiguration(
                if (highSpeed) SessionConfiguration.SESSION_HIGH_SPEED else SessionConfiguration.SESSION_REGULAR,
                surfaces.map { OutputConfiguration(it) },
                executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) = cont.resume(session)
                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        cont.resumeWithException(IllegalStateException("Camera refused this mode"))
                    }
                },
            )
            device.createCaptureSession(config)
        }
}
