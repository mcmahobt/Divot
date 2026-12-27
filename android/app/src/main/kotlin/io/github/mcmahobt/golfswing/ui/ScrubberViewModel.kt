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
import io.github.mcmahobt.golfswing.video.FrameSource
import io.github.mcmahobt.golfswing.video.VideoInfo
import io.github.mcmahobt.golfswing.video.VideoProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    private var source: FrameSource? = null
    private var loadJob: Job? = null
    private var frameJob: Job? = null

    // One decoder thread. Requests that are cancelled before they start are skipped,
    // so dragging the slider only decodes the frames it can keep up with.
    private val decodeDispatcher = Dispatchers.IO.limitedParallelism(1)

    fun open(uri: Uri) {
        loadJob?.cancel()
        frameJob?.cancel()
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
