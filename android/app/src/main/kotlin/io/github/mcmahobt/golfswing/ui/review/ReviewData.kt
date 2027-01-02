package io.github.mcmahobt.golfswing.ui.review

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mcmahobt.golfswing.club.ClubDepth
import io.github.mcmahobt.golfswing.club.ClubTrack
import io.github.mcmahobt.golfswing.club.TrackedClub
import io.github.mcmahobt.golfswing.pose.PoseFrame
import io.github.mcmahobt.golfswing.swing.Measurement
import io.github.mcmahobt.golfswing.storage.SwingStore
import io.github.mcmahobt.golfswing.swing.Swing
import io.github.mcmahobt.golfswing.video.VideoInfo
import java.io.File
import java.util.Locale

/**
 * Everything the review screen draws for one swing, worked out once per swing.
 * Indices are within the swing's window ([from]..[to] of the clip).
 */
internal class ReviewData(
    val from: Int,
    val to: Int,
    /** Real (filmed) time per frame, microseconds. */
    val realUs: LongArray,
    /** Time in the file per frame, microseconds (for seeking the player). */
    val fileUs: LongArray,
    /** Body as tracked; x, y are 0..1 of the upright picture. */
    val poses: List<PoseFrame?>,
    /** Clubhead on the picture (0..1), smoothed and gap-filled. */
    val track: Array<TrackedClub?>,
    /** Picture width / height, upright. */
    val aspect: Float,
    /** Clubhead starts back (tempo start), clubhead top, impact, finish, hands address. */
    val iStart: Int,
    val iTop: Int,
    val iImpact: Int,
    val iFinish: Int,
    /** Last frame of the drawn trace. */
    val iEnd: Int,
    /** Frame rate too low for a full club path: draw it as an estimate. */
    val slow: Boolean,
    /** Shaft angle at address from the measurements, if measured. */
    val planeDeg: Double?,
    /** Clubhead points that failed the sanity check (left out of the drawing), and whether the whole track is wrong. */
    val clubCheck: io.github.mcmahobt.golfswing.club.ClubCheck.Result,
) {
    /** The track looked wrong: no trace is drawn and the film says so. */
    val clubWrong get() = clubCheck.wrong
    val n get() = realUs.size
    /** The trace as drawn: [track] with every hole bridged by a smooth curve, so it never breaks. */
    val line: Array<TrackedClub?> by lazy {
        if (clubWrong) arrayOfNulls(track.size)
        else io.github.mcmahobt.golfswing.club.ClubTrack.bridged(
            Array(track.size) { if (clubCheck.bad[it]) null else track[it] }, aspect, iImpact, realUs, poses.map { it?.club },
        )
    }
    private val tStart = realUs[iStart]
    private val tTop = realUs[iTop]
    private val tFinish = realUs[iFinish]

    /** Trace colour: green when the club starts back, orange at the top, red at the finish. */
    fun phaseColor(k: Int): Color {
        val t = realUs[k.coerceIn(0, n - 1)]
        return if (t <= tTop) lerp(Pal.green, Pal.orange, ((t - tStart).toFloat() / (tTop - tStart).coerceAtLeast(1)).coerceIn(0f, 1f))
        else lerp(Pal.orange, Pal.red, ((t - tTop).toFloat() / (tFinish - tTop).coerceAtLeast(1)).coerceIn(0f, 1f))
    }

    /** Seconds from [a] to [b], real time. */
    fun secs(a: Int, b: Int) = (realUs[b.coerceIn(0, n - 1)] - realUs[a.coerceIn(0, n - 1)]) / 1e6

    /** Window frame nearest to file time [us] (the player's clock). */
    fun indexAtFile(us: Long): Int = nearest(fileUs, us)

    fun indexAtReal(us: Long): Int = nearest(realUs, us)

    companion object {
        private fun nearest(a: LongArray, us: Long): Int {
            var k = a.binarySearch(us)
            if (k >= 0) return k
            k = -k - 1
            if (k <= 0) return 0
            if (k >= a.size) return a.size - 1
            return if (us - a[k - 1] <= a[k] - us) k - 1 else k
        }

        /** Builds the review for swing [s]; runs the clubhead tracker, so call it off the main thread. */
        fun build(info: VideoInfo, poses: Array<PoseFrame?>, s: Swing, list: List<Measurement>?): ReviewData? {
            val e = s.events ?: return null
            // The saved clip keeps about 1 s either side; the review shows the part tracked at full
            // rate (from just before the clubhead starts back to just after the finish).
            val first = (s.start..s.end).firstOrNull { poses.getOrNull(it) != null }
            val last = (s.start..s.end).lastOrNull { poses.getOrNull(it) != null }
            val from = if (first != null && last != null && last > first && first <= e.address) first else s.start
            val to = if (first != null && last != null && last > first && last >= e.finish) last else s.end
            if (to <= from) return null
            val t0 = System.nanoTime()
            val raw = (from..to).map { poses.getOrNull(it) }
            val real = info.realTimesUs.copyOfRange(from, to + 1)
            val file = info.frameTimesUs.copyOfRange(from, to + 1)
            val (w, h) = if (info.rotationDegrees % 180 != 0) info.height to info.width else info.width to info.height
            val aspect = w.toFloat() / h
            val iHandsImpact = (e.impact - from).coerceIn(0, raw.size - 1)
            val iFinish = (e.finish - from).coerceIn(0, raw.size - 1)
            val iAddress = (e.address - from).coerceIn(0, raw.size - 1)
            val track = ClubTrack.track(raw.map { it?.club }, real, aspect, real[iHandsImpact])
            // Impact where the clubhead reaches the ball (as the measurements take it).
            val iBall = ClubDepth.stillBefore(track, real, iAddress, aspect)
            val iImpact = if (iBall >= 0) ClubTrack.impactAtBall(track, real, iHandsImpact, track[iBall], aspect) else iHandsImpact
            // Tempo moments as the measurements timed them (from the clubhead); else the hands.
            val back = list?.firstOrNull { it.key == "backswingS" }?.value
            val down = list?.firstOrNull { it.key == "downswingS" }?.value
            val iTop = if (down != null) nearest(real, real[iImpact] - (down * 1e6).toLong()) else (e.top - from).coerceIn(0, raw.size - 1)
            val iStart = if (back != null && down != null) nearest(real, real[iImpact] - ((back + down) * 1e6).toLong())
            else ClubDepth.stillBefore(track, real, iAddress, aspect).takeIf { it >= 0 } ?: iAddress
            var iEnd = nearest(real, real[iFinish] + 300_000L)
            while (iEnd > iStart && track[iEnd] == null) iEnd--
            val slow = ClubTrack.fps(info.realTimesUs, from, to) < ClubTrack.MIN_FULL_FPS
            val check = io.github.mcmahobt.golfswing.club.ClubCheck.check(track, raw, aspect, iAddress)
            if (check.badCount > 0) Log.i("SwingTiming", "Club check: ${check.badCount} impossible points, longest run ${check.longestRun}, wrong=${check.wrong}")

            Log.i(
                "SwingTiming",
                String.format(Locale.US, "Review data: %d frames in %.0f ms (start %d, top %d, impact %d)", raw.size, (System.nanoTime() - t0) / 1e6, iStart, iTop, iImpact),
            )
            return ReviewData(
                from, to, real, file, raw, track, aspect, iStart, iTop, iImpact, iFinish, iEnd, slow,
                list?.firstOrNull { it.key == "clubPlaneAngle" }?.value, check,
            )
        }
    }
}

/**
 * Where the review's film comes from: the swing's own trimmed copy (video only, small, kept even
 * if the original is deleted), which starts at [offsetUs] of the original's file time; the opened
 * clip only while that copy is not written yet. [trimmed] says which.
 */
internal data class FilmSource(val uri: Uri, val offsetUs: Long, val trimmed: Boolean) {
    /** Player position (ms) for a time in the original file (us). */
    fun ms(fileUs: Long): Long = ((fileUs - offsetUs).coerceAtLeast(0L) + 500) / 1000

    /** Original file time (us) for a player position (ms). */
    fun fileUs(ms: Long): Long = ms * 1000 + offsetUs

    companion object {
        fun pick(context: Context, original: Uri, swingDir: File?): FilmSource {
            val clip = swingDir?.let { File(it, "clip.mp4") }
            val start = swingDir?.let { SwingStore.clipStartUs(it) }
            if (clip != null && clip.length() > 0 && start != null) {
                Log.i("SwingTiming", "Film: the swing's trimmed copy ${clip.parentFile?.name}, starts at $start us")
                return FilmSource(Uri.fromFile(clip), start, true)
            }
            if (!canRead(context, original)) Log.w("SwingTiming", "Film: original cannot be read and there is no trimmed copy")
            return FilmSource(original, 0L, false)
        }

        private fun canRead(context: Context, uri: Uri): Boolean = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }
}

/**
 * Plays the clip for review (Android's MediaPlayer, no sound). Seeks land on exact frames; a new
 * seek waits for the last one to finish, so dragging the timeline does not queue up seeks.
 */
internal class SwingPlayer(context: Context, uri: Uri) {
    private val mp = MediaPlayer()
    var ready by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    /** The film could not be opened or stopped with an error. */
    var failed by mutableStateOf(false)
        private set
    /** Android's media service crashed: this player is dead, a new one may work. */
    var serverDied = false
        private set
    private var seeking = false
    private var pending: Long? = null
    private var lastMs = 0L
    private var released = false

    init {
        mp.setOnPreparedListener {
            ready = true
            seekMs(pending ?: lastMs)
        }
        mp.setOnSeekCompleteListener {
            seeking = false
            pending?.let { p -> pending = null; seekMs(p) }
        }
        mp.setOnErrorListener { _, what, extra ->
            Log.e("SwingTiming", "Player error $what/$extra")
            if (what == MediaPlayer.MEDIA_ERROR_SERVER_DIED) serverDied = true
            failed = true
            playing = false
            true
        }
        runCatching {
            mp.setDataSource(context, uri)
            mp.setVolume(0f, 0f)
            mp.prepareAsync()
        }.onFailure { failed = true; Log.e("SwingTiming", "Player could not open the clip", it) }
    }

    private var surface: Surface? = null

    fun setSurface(s: Surface?) {
        if (released) return
        surface = s
        runCatching { mp.setSurface(s) }
        // A paused player shows nothing on a new surface until it seeks again.
        if (s != null && ready && !playing) { seeking = false; seekMs(lastMs) }
    }

    /** A view going away lets go of its surface, unless a newer view already took over. */
    fun dropSurface(s: Surface?) {
        if (s != null && s === surface) setSurface(null)
    }

    fun seekMs(ms: Long) {
        if (released) return
        lastMs = ms
        if (!ready || seeking) { pending = ms; return }
        seeking = true
        runCatching { mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST) }.onFailure { seeking = false }
    }

    /** [fileSpeed] is in file time: Samsung slow motion is stored 8x slowed already. */
    fun play(fileSpeed: Float) {
        if (!ready || released) return
        val want = fileSpeed.coerceIn(0.1f, 8f)
        val ok = runCatching { mp.playbackParams = mp.playbackParams.setSpeed(want) }.isSuccess ||
            runCatching { mp.playbackParams = mp.playbackParams.setSpeed(minOf(want, 4f)) }.isSuccess
        if (!ok) Log.w("SwingTiming", "Player speed $want not accepted")
        if (!mp.isPlaying) runCatching { mp.start() }
        playing = true
    }

    fun pause() {
        if (ready && !released) runCatching { if (mp.isPlaying) mp.pause() }
        playing = false
    }

    val positionMs: Long get() = if (ready && !released) runCatching { mp.currentPosition.toLong() }.getOrDefault(lastMs) else lastMs

    fun release() {
        released = true
        playing = false
        runCatching { mp.release() }
    }
}

/** The video picture, drawn by [player] into a TextureView (so it can be clipped and moved). */
@Composable
internal fun PlayerSurface(player: SwingPlayer, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    var surface: Surface? = null
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        surface = Surface(st)
                        player.setSurface(surface)
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        player.dropSurface(surface)
                        surface?.release()
                        surface = null
                        return true
                    }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        },
        modifier = modifier,
    )
}
