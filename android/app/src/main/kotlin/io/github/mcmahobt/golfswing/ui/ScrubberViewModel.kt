package io.github.mcmahobt.golfswing.ui

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.pose.PoseModel
import io.github.mcmahobt.golfswing.pose.TrackResult
import io.github.mcmahobt.golfswing.pose.TrackRun
import io.github.mcmahobt.golfswing.swing.Swing
import io.github.mcmahobt.golfswing.swing.SwingFinder
import io.github.mcmahobt.golfswing.video.FrameSource
import java.util.Locale
import io.github.mcmahobt.golfswing.video.VideoInfo
import io.github.mcmahobt.golfswing.video.VideoProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface TrackingState {
    data object Idle : TrackingState
    data class Running(val model: PoseModel, val done: Int, val total: Int) : TrackingState
    data class Done(val result: TrackResult) : TrackingState
    data class Failed(val message: String) : TrackingState
}

sealed interface ScreenState {
    data object Empty : ScreenState
    data object Loading : ScreenState
    data class Loaded(val info: VideoInfo) : ScreenState
    data class Error(val message: String) : ScreenState
}

class ScrubberViewModel(app: Application) : AndroidViewModel(app) {

    var state by mutableStateOf<ScreenState>(ScreenState.Empty)
        private set
    var frameIndex by mutableIntStateOf(0)
        private set
    var frame by mutableStateOf<ImageBitmap?>(null)
        private set
    var frameDecodeMs by mutableLongStateOf(0L)
        private set

    var poseModel by mutableStateOf(PoseModel.FULL)
    var tracking by mutableStateOf<TrackingState>(TrackingState.Idle)
        private set
    var showSkeleton by mutableStateOf(true)

    private var trackJob: Job? = null
    private var source: FrameSource? = null
    private var loadJob: Job? = null
    private var frameJob: Job? = null

    // One decoder thread. Requests that are cancelled before they start are skipped,
    // so dragging the slider only decodes the frames it can keep up with.
    private val decodeDispatcher = Dispatchers.IO.limitedParallelism(1)

    fun open(uri: Uri) {
        loadJob?.cancel()
        frameJob?.cancel()
        trackJob?.cancel()
        tracking = TrackingState.Idle
        swings = emptyList()
        selectedSwing = -1
        state = ScreenState.Loading
        frame = null
        loadJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { VideoProbe.probe(getApplication(), uri) }
            }
            result.onSuccess { info ->
                withContext(decodeDispatcher) {
                    source?.close()
                    source = FrameSource(getApplication(), uri)
                }
                Log.i(TAG, "Imported video\n" + info.timingReport())
                frameIndex = 0
                state = ScreenState.Loaded(info)
                showFrame(info, 0)
            }.onFailure { e ->
                Log.e(TAG, "Could not open $uri", e)
                state = ScreenState.Error(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun seekTo(index: Int) {
        val info = (state as? ScreenState.Loaded)?.info ?: return
        val i = index.coerceIn(0, info.frameCount - 1)
        if (i == frameIndex && frame != null) return
        frameIndex = i
        showFrame(info, i)
    }

    fun step(delta: Int) = seekTo(frameIndex + delta)

    var swings by mutableStateOf<List<Swing>>(emptyList())
        private set
    var selectedSwing by mutableIntStateOf(-1)
        private set

    fun selectSwing(index: Int) {
        val s = swings.getOrNull(index) ?: return
        selectedSwing = index
        seekTo(s.events?.address ?: ((s.start + s.end) / 2))
    }

    /** Manual fallback from the brief: a swing centred on the frame on screen. */
    fun markSwingHere() {
        val info = (state as? ScreenState.Loaded)?.info ?: return
        val s = SwingFinder.manual(frameIndex, info.frameTimesUs)
        swings = (swings + s).sortedBy { it.start }
        selectedSwing = swings.indexOf(s)
        Log.i(TAG, String.format(Locale.US, "Swing marked by hand at %.2f s", info.frameTimesUs[frameIndex] / 1e6))
    }

    private fun frameSize(info: VideoInfo): Pair<Float, Float> =
        if (info.rotationDegrees % 180 != 0) info.height.toFloat() to info.width.toFloat()
        else info.width.toFloat() to info.height.toFloat()

    /** Pose for the frame on screen, if tracking has finished. */
    val currentPose: PoseFrame?
        get() = (tracking as? TrackingState.Done)?.result?.poses?.getOrNull(frameIndex)

    fun trackBody() {
        val info = (state as? ScreenState.Loaded)?.info ?: return
        val model = poseModel
        trackJob?.cancel()
        tracking = TrackingState.Running(model, 0, info.frameCount)
        trackJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    TrackRun.run(getApplication(), info, model) { done, total ->
                        tracking = TrackingState.Running(model, done, total)
                    }
                }
            }
            result.onSuccess { r ->
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "Tracked model=%s frames=%d body=%d decodeMs=%d poseMs=%d (%.1f/frame) totalMs=%d",
                        r.model, r.poses.size, r.framesWithBody, r.decodeMs, r.poseMs, r.poseMsPerFrame, r.totalMs,
                    ),
                )
                tracking = TrackingState.Done(r)
                val (w, h) = frameSize(info)
                Log.i(TAG, "Hand height (torso lengths) " + SwingFinder.debugTrace(r.poses, info.frameTimesUs, w, h))
                val found = SwingFinder.find(r.poses, info.frameTimesUs, w, h)
                found.forEach { s ->
                    val e = s.events!!
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US, "Swing found: address %.2f s, top %.2f, impact %.2f, finish %.2f, confidence %.2f",
                            info.frameTimesUs[e.address] / 1e6, info.frameTimesUs[e.top] / 1e6,
                            info.frameTimesUs[e.impact] / 1e6, info.frameTimesUs[e.finish] / 1e6, s.confidence,
                        ),
                    )
                }
                if (found.isEmpty()) Log.i(TAG, "No swings found")
                swings = found
                selectedSwing = if (found.isNotEmpty()) 0 else -1
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) return@onFailure
                Log.e(TAG, "Tracking failed", e)
                tracking = TrackingState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun showFrame(info: VideoInfo, index: Int) {
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val bmp = withContext(decodeDispatcher) { source?.frameAt(info.frameTimesUs[index]) }
            if (bmp != null) {
                frame = bmp.asImageBitmap()
                frameDecodeMs = SystemClock.elapsedRealtime() - t0
            }
        }
    }

    override fun onCleared() {
        source?.close()
    }

    companion object {
        const val TAG = "SwingTiming"
    }
}
