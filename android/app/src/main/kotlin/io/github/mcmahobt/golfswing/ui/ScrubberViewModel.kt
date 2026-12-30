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
import io.github.mcmahobt.golfswing.club.ClubLabel
import io.github.mcmahobt.golfswing.club.ClubLabels
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.pose.PoseModel
import io.github.mcmahobt.golfswing.pose.ScanProgress
import io.github.mcmahobt.golfswing.pose.ScanRun
import io.github.mcmahobt.golfswing.storage.SavedSummary
import io.github.mcmahobt.golfswing.pose.TrackResult
import io.github.mcmahobt.golfswing.storage.Club
import io.github.mcmahobt.golfswing.storage.ReferenceInfo
import io.github.mcmahobt.golfswing.storage.SwingStore
import io.github.mcmahobt.golfswing.swing.ReferenceRanges
import io.github.mcmahobt.golfswing.swing.ReferenceSet
import io.github.mcmahobt.golfswing.swing.Measurement
import io.github.mcmahobt.golfswing.swing.Measurements
import io.github.mcmahobt.golfswing.swing.Swing
import java.io.File
import io.github.mcmahobt.golfswing.swing.SwingEvents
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
    data class Running(
        val model: PoseModel,
        val done: Int,
        val total: Int,
        val scan: ScanProgress? = null,
        /** SystemClock.elapsedRealtime() when tracking started. */
        val startedMs: Long = 0L,
    ) : TrackingState
    data class Done(val result: TrackResult) : TrackingState
    data class Failed(val message: String) : TrackingState
}

enum class FrameView(val label: String) { VIDEO("Video"), THREE_D("3D"), NUMBERS("Numbers") }

/** Which screen of the main flow is showing. */
enum class Page {
    /** Import and Record, saved swings. */
    HOME,
    /** The opened clip: its check, then finding swings. */
    CLIP,
    /** The swings found in the clip. */
    FOUND,
    /** One swing's review. */
    REVIEW,
    /** The older frame-by-frame screen: marking, Mark swing here, raw 3D. */
    TOOLS,
}

sealed interface Decision {
    data object Preparing : Decision
    data object Undecided : Decision
    data class Saved(val club: Club, val reference: ReferenceInfo? = null) : Decision
    data object Discarded : Decision
    data class Failed(val message: String) : Decision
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
    var view by mutableStateOf(FrameView.VIDEO)
    var page by mutableStateOf(Page.HOME)
    /** Saved swings in brief, newest first, for the home screen. */
    var saved by mutableStateOf<List<SavedSummary>>(emptyList())
        private set

    private var trackJob: Job? = null
    /** Counts tracking runs, so progress from a cancelled one is ignored. */
    @Volatile private var trackRun = 0
    private var source: FrameSource? = null
    private var loadJob: Job? = null
    private var frameJob: Job? = null

    // One decoder thread. Requests that are cancelled before they start are skipped,
    // so dragging the slider only decodes the frames it can keep up with.
    private val decodeDispatcher = Dispatchers.IO.limitedParallelism(1)

    fun open(uri: Uri) {
        loadJob?.cancel()
        frameJob?.cancel()
        trackRun++
        trackJob?.cancel()
        tracking = TrackingState.Idle
        swings = emptyList()
        selectedSwing = -1
        decisions = emptyMap()
        measurements = emptyMap()
        marks = emptyMap()
        pendingDirs.clear()
        savedDirs.clear()
        labelStore = null
        labels = emptyMap()
        labelHistory.clear()
        labelling = false
        shownIndex = -1
        SwingStore.clearPending(getApplication())
        state = ScreenState.Loading
        frame = null
        page = Page.CLIP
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
        val s = SwingFinder.manual(frameIndex, info.realTimesUs)
        swings = (swings + s).sortedBy { it.start }
        selectedSwing = swings.indexOf(s)
        Log.i(TAG, String.format(Locale.US, "Swing marked by hand at %.2f s", info.realTimesUs[frameIndex] / 1e6))
        prepare(info, listOf(s), 0L)
    }

    // ---- Save / Discard ----

    var club by mutableStateOf(Club.IRON)
    var decisions by mutableStateOf<Map<Swing, Decision>>(emptyMap())
        private set
    var savedCount by mutableIntStateOf(SwingStore.savedCount(app))
        private set
    var measurements by mutableStateOf<Map<Swing, List<Measurement>>>(emptyMap())
    /** Where each swing's numbers were measured on the picture, for drawing the findings. */
    var marks by mutableStateOf<Map<Swing, io.github.mcmahobt.golfswing.swing.MeasureMarks>>(emptyMap())
        private set
    /** Ranges from the user's own reference swings (strong players filmed with consent). */
    var referenceSet by mutableStateOf<ReferenceSet?>(null)
        private set
    /** Last reference golfer entered, to fill the form for their next swing. */
    var lastReference by mutableStateOf<ReferenceInfo?>(null)
    private val pendingDirs = HashMap<Swing, File>()
    private val savedDirs = HashMap<Swing, File>()

    /** The swing's own folder (trimmed clip and data), while it is pending or after saving. */
    fun swingDir(s: Swing): File? = pendingDirs[s] ?: savedDirs[s]
    private var swingNumber = 0

    init {
        // A clip left without choosing counts as declined (brief item 6).
        SwingStore.clearPending(app)
        refreshReferences()
        refreshSaved()
    }

    fun refreshSaved() {
        viewModelScope.launch {
            saved = withContext(Dispatchers.IO) { runCatching { SwingStore.summaries(getApplication()) }.getOrDefault(emptyList()) }
        }
    }

    /** Writes the trimmed clip and tracking data to temporary storage for each swing. */
    private fun prepare(info: VideoInfo, list: List<Swing>, trackingMsEach: Long, then: (() -> Unit)? = null) {
        val poses = (tracking as? TrackingState.Done)?.result ?: return
        list.forEach { s -> decisions = decisions + (s to Decision.Preparing) }
        val (w, h) = frameSize(info)
        viewModelScope.launch {
            for (s in list) {
                val t0 = SystemClock.elapsedRealtime()
                val mm = s.events?.let { Measurements.measureWithMarks(poses.poses, info.realTimesUs, w, h, it) }
                val m = mm?.first.orEmpty()
                measurements = measurements + (s to m)
                mm?.second?.let { marks = marks + (s to it) }
                m.forEach {
                    Log.i(TAG, String.format(Locale.US, "Measure %s = %.2f %s (%s)", it.key, it.value, it.unit, it.confidence))
                }
                val dir = withContext(Dispatchers.IO) {
                    runCatching {
                        SwingStore.writePending(
                            getApplication(), info, s, ++swingNumber, poses.poses, poses.model, trackingMsEach, m,
                        )
                    }
                }
                val writeMs = SystemClock.elapsedRealtime() - t0
                dir.onSuccess { d ->
                    pendingDirs[s] = d
                    decisions = decisions + (s to Decision.Undecided)
                    Log.i(
                        TAG,
                        "Swing ready: ${d.name} clip=${File(d, "clip.mp4").length() / 1024} KB " +
                            "data=${File(d, "swing.json").length() / 1024} KB write=${writeMs} ms " +
                            "timePerSwing=${trackingMsEach + writeMs} ms",
                    )
                }.onFailure { e ->
                    Log.e(TAG, "Could not prepare swing", e)
                    decisions = decisions + (s to Decision.Failed(e.message ?: e.javaClass.simpleName))
                }
            }
            then?.invoke()
        }
    }

    /** Re-measures all saved reference swings into ranges (in the background). */
    fun refreshReferences() {
        viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val set = withContext(Dispatchers.Default) {
                runCatching { ReferenceRanges.build(SwingStore.savedRoot(getApplication())) }.getOrNull()
            }
            referenceSet = set
            Log.i(TAG, "Reference swings: ${set?.swings} swings, ${set?.golfers} golfers, built in ${SystemClock.elapsedRealtime() - t0} ms")
        }
    }

    fun saveSelected(reference: ReferenceInfo? = null) {
        val s = swings.getOrNull(selectedSwing) ?: return
        val dir = pendingDirs.remove(s) ?: return
        val chosen = club
        val filmed = (state as? ScreenState.Loaded)?.info?.takenAtMs
        if (reference != null) lastReference = reference
        viewModelScope.launch {
            val target = withContext(Dispatchers.IO) { runCatching { SwingStore.save(getApplication(), dir, chosen, reference, filmed) } }
            target.onSuccess { t ->
                savedDirs[s] = t
                decisions = decisions + (s to Decision.Saved(chosen, reference))
                savedCount = withContext(Dispatchers.IO) { SwingStore.savedCount(getApplication()) }
                refreshSaved()
                Log.i(TAG, "Swing saved: ${t.path} club=$chosen reference=${reference != null}")
                if (reference != null) refreshReferences()
                nextUndecided()
            }.onFailure { e ->
                pendingDirs[s] = dir
                Log.e(TAG, "Save failed", e)
            }
        }
    }

    fun discardSelected() {
        val s = swings.getOrNull(selectedSwing) ?: return
        discard(listOf(s))
    }

    fun discardAllRest() = discard(swings.filter { decisions[it] == Decision.Undecided })

    private fun discard(list: List<Swing>) {
        val dirs = list.mapNotNull { s -> pendingDirs.remove(s)?.let { s to it } }
        viewModelScope.launch {
            for ((s, d) in dirs) {
                val gone = withContext(Dispatchers.IO) { SwingStore.discard(d) }
                decisions = decisions + (s to if (gone) Decision.Discarded else Decision.Failed("Could not delete"))
                Log.i(TAG, "Swing discarded: ${d.name} deleted=$gone")
            }
            nextUndecided()
        }
    }

    private fun nextUndecided() {
        val i = swings.indexOfFirst { decisions[it] == Decision.Undecided }
        if (i >= 0) selectSwing(i)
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
        val run = ++trackRun
        val started = SystemClock.elapsedRealtime()
        tracking = TrackingState.Running(model, 0, info.frameCount, startedMs = started)
        trackJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    ScanRun.run(getApplication(), info, model) { p ->
                        // A late update from a cancelled run must not bring its progress back.
                        if (trackRun == run) tracking = TrackingState.Running(model, p.done, p.total, p, started)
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
                val found = findSwings(r, info, w, h)
                found.forEach { s ->
                    val e = s.events!!
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US, "Swing found: address %.2f s, top %.2f, impact %.2f, finish %.2f, confidence %.2f",
                            info.realTimesUs[e.address] / 1e6, info.realTimesUs[e.top] / 1e6,
                            info.realTimesUs[e.impact] / 1e6, info.realTimesUs[e.finish] / 1e6, s.confidence,
                        ),
                    )
                }
                if (found.isEmpty()) Log.i(TAG, "No swings found")
                swings = found
                selectedSwing = if (found.isNotEmpty()) 0 else -1
                // Time per swing: tracking is shared, so split it across the swings found.
                prepare(info, found, if (found.isEmpty()) 0L else r.totalMs / found.size) {
                    Log.i(TAG, "Find swings: ready to review ${SystemClock.elapsedRealtime() - started} ms after the start")
                    if (page == Page.CLIP) page = Page.FOUND
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) return@onFailure
                Log.e(TAG, "Tracking failed", e)
                tracking = TrackingState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Stops finding swings; the clip stays open at its check screen. */
    fun cancelTracking() {
        trackRun++
        trackJob?.cancel()
        trackJob = null
        tracking = TrackingState.Idle
    }

    /** Finds swings in the whole clip, or in each tracked window of a scanned long clip. */
    private fun findSwings(r: TrackResult, info: VideoInfo, w: Float, h: Float): List<Swing> {
        val windows = r.windows ?: listOf(0 until info.frameCount)
        return windows.flatMap { win ->
            val from = win.first
            val poses = r.poses.copyOfRange(from, win.last + 1)
            val times = info.realTimesUs.copyOfRange(from, win.last + 1)
            Log.i(TAG, "Hand height (torso lengths) " + SwingFinder.debugTrace(poses, times, w, h))
            SwingFinder.find(poses, times, w, h).map { s ->
                // Tracked windows are tight; keep about 1 s either side in the saved clip anyway.
                val e = s.events
                s.copy(
                    start = if (r.windows == null || e == null) s.start + from
                    else realIndexAt(info, info.realTimesUs[e.address + from] - 1_000_000L),
                    end = if (r.windows == null || e == null) s.end + from
                    else realIndexAt(info, info.realTimesUs[e.finish + from] + 1_000_000L),
                    events = s.events?.let {
                        SwingEvents(it.address + from, it.top + from, it.impact + from, it.finish + from)
                    },
                )
            }
        }
    }

    private fun realIndexAt(info: VideoInfo, us: Long): Int {
        val k = info.realTimesUs.binarySearch(us)
        return (if (k >= 0) k else -k - 1).coerceIn(0, info.frameCount - 1)
    }

    private fun showFrame(info: VideoInfo, index: Int) {
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val bmp = withContext(decodeDispatcher) { source?.frameAt(info.frameTimesUs[index]) }
            if (bmp != null) {
                frame = bmp.asImageBitmap()
                frameBitmap = bmp
                shownIndex = index
                frameDecodeMs = SystemClock.elapsedRealtime() - t0
            }
        }
    }

    // ---- Clubhead labelling (step 4) ----

    /** Index of the frame actually on screen (decoding can lag behind frameIndex). */
    var shownIndex by mutableIntStateOf(-1)
        private set
    private var frameBitmap: android.graphics.Bitmap? = null
    var labelling by mutableStateOf(false)
    var labelStep by mutableIntStateOf(1)
    var labels by mutableStateOf<Map<Int, ClubLabel>>(emptyMap())
        private set
    var labelTotal by mutableIntStateOf(0)
        private set
    private var labelStore: ClubLabels? = null
    private val labelHistory = ArrayList<Int>()

    fun startLabelling(on: Boolean) {
        labelling = on
        val info = (state as? ScreenState.Loaded)?.info ?: return
        if (on && labelStore == null) {
            viewModelScope.launch(Dispatchers.IO) {
                val s = ClubLabels(getApplication(), info)
                val l = s.load()
                val total = ClubLabels.totalCount(getApplication())
                withContext(Dispatchers.Main) { labelStore = s; labels = l; labelTotal = total }
            }
        }
    }

    /** x, y are 0..1 of the picture; null marks the clubhead as not visible in this frame. */
    fun label(x: Float?, y: Float?) {
        val info = (state as? ScreenState.Loaded)?.info ?: return
        val store = labelStore ?: return
        val i = shownIndex
        if (i != frameIndex || i < 0) return  // picture not caught up yet
        val pic = frameBitmap
        val l = ClubLabel(i, info.frameTimesUs[i], x, y)
        val isNew = i !in labels
        viewModelScope.launch(Dispatchers.IO) {
            val next = store.put(l, pic, labels)
            withContext(Dispatchers.Main) {
                labels = next
                if (isNew) labelTotal++
                labelHistory += i
                Log.i(TAG, "Club label frame $i: " + (if (x == null) "not visible" else "%.3f, %.3f".format(x, y)))
                seekTo(i + labelStep)
            }
        }
    }

    fun undoLabel() {
        val store = labelStore ?: return
        val i = labelHistory.removeLastOrNull() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val next = store.remove(i, labels)
            withContext(Dispatchers.Main) { labels = next; labelTotal--; seekTo(i) }
        }
    }

    override fun onCleared() {
        source?.close()
    }

    companion object {
        const val TAG = "SwingTiming"
    }
}
