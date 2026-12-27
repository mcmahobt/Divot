package io.github.mcmahobt.golfswing.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri

/**
 * Decodes frames of a video (only the keyframes, or every frame in a range) with one long-lived hardware decoder,
 * as small upright bitmaps. Much faster than MediaMetadataRetriever, which starts
 * a new decoder for every getFrameAtTime call. Keyframes decode on their own, so
 * feeding only them is valid.
 */
class KeyframeReader(
    private val context: Context,
    private val uri: Uri,
    private val rotationDegrees: Int,
    /** Take every [step]th pixel of the coded picture (2 turns 1080p into 540p). */
    private val step: Int = 2,
) {
    /** Time spent converting pictures, waiting on the decoder, and reading the file (ms). */
    var convertMs = 0L; private set
    var feedMs = 0L; private set
    var decoderName = ""; private set
    private var yBuf = ByteArray(0)
    private var uBuf = ByteArray(0)
    private var vBuf = ByteArray(0)

    /** Calls [onFrame] with each keyframe's file time and picture, in order. The bitmap is reused. */
    fun read(times: LongArray, onFrame: (fileTimeUs: Long, bmp: Bitmap) -> Unit) {
        var next = 0
        decode(
            feed = { ex ->
                if (next >= times.size) false
                else { ex.seekTo(times[next++], MediaExtractor.SEEK_TO_CLOSEST_SYNC); true }
            },
            want = { true },
            onFrame = onFrame,
        )
    }

    /**
     * Calls [onFrame] for every frame with file time in [fromUs]..[toUs], in order.
     * Decodes from the keyframe before [fromUs]; earlier frames are decoded but not converted.
     */
    fun readRange(
        fromUs: Long,
        toUs: Long,
        keep: (Long) -> Boolean = { true },
        onFrame: (fileTimeUs: Long, bmp: Bitmap) -> Unit,
    ) {
        var first = true
        decode(
            feed = { ex ->
                if (first) { ex.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); first = false; true }
                else ex.advance() && ex.sampleTime in 0..toUs
            },
            want = { it in fromUs..toUs && keep(it) },
            onFrame = onFrame,
        )
    }

    private fun decode(
        feed: (MediaExtractor) -> Boolean,
        want: (Long) -> Boolean,
        onFrame: (fileTimeUs: Long, bmp: Bitmap) -> Unit,
    ) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).first {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            decoderName = c.name
            c.configure(format, null, null, 0)
            c.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var bmp: Bitmap? = null
            var pixels = IntArray(0)
            while (true) {
                if (!inputDone) {
                    val inIdx = c.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val tf = android.os.SystemClock.elapsedRealtime()
                        val size = if (feed(ex)) ex.readSampleData(c.getInputBuffer(inIdx)!!, 0) else -1
                        feedMs += android.os.SystemClock.elapsedRealtime() - tf
                        if (size < 0) {
                            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                        }
                    }
                }
                val outIdx = c.dequeueOutputBuffer(info, 10_000)
                if (outIdx >= 0) {
                    if (info.size > 0 && want(info.presentationTimeUs)) {
                        val img = c.getOutputImage(outIdx)
                        if (img != null) {
                            val cw = img.cropRect.width()
                            val ch = img.cropRect.height()
                            val sw = cw / step
                            val sh = ch / step
                            val upright = rotationDegrees % 180 != 0
                            val ow = if (upright) sh else sw
                            val oh = if (upright) sw else sh
                            if (bmp == null || bmp.width != ow || bmp.height != oh) {
                                bmp = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
                                pixels = IntArray(ow * oh)
                            }
                            val tc = android.os.SystemClock.elapsedRealtime()
                            yuvToRgb(img, sw, sh, ow, oh, pixels)
                            bmp.setPixels(pixels, 0, ow, 0, 0, ow, oh)
                            convertMs += android.os.SystemClock.elapsedRealtime() - tc
                            img.close()
                            onFrame(info.presentationTimeUs, bmp)
                        }
                    }
                    c.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            ex.release()
        }
    }

    private fun yuvToRgb(img: android.media.Image, sw: Int, sh: Int, ow: Int, oh: Int, out: IntArray) {
        val crop = img.cropRect
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        yBuf = copyPlane(yP.buffer, yBuf); uBuf = copyPlane(uP.buffer, uBuf); vBuf = copyPlane(vP.buffer, vBuf)
        val yB = yBuf; val uB = uBuf; val vB = vBuf
        val yRow = yP.rowStride; val yPix = yP.pixelStride
        val uRow = uP.rowStride; val uPix = uP.pixelStride
        val vRow = vP.rowStride; val vPix = vP.pixelStride
        val rot = ((rotationDegrees % 360) + 360) % 360
        for (j in 0 until sh) {
            val sy = crop.top + j * step
            for (i in 0 until sw) {
                val sx = crop.left + i * step
                val y = (yB[sy * yRow + sx * yPix].toInt() and 0xff) - 16
                val cx = sx / 2; val cy = sy / 2
                val u = (uB[cy * uRow + cx * uPix].toInt() and 0xff) - 128
                val v = (vB[cy * vRow + cx * vPix].toInt() and 0xff) - 128
                val yy = 1192 * maxOf(y, 0)
                val r = ((yy + 1634 * v) shr 10).coerceIn(0, 255)
                val g = ((yy - 833 * v - 400 * u) shr 10).coerceIn(0, 255)
                val b = ((yy + 2066 * u) shr 10).coerceIn(0, 255)
                // Place the pixel in the upright picture.
                val o = when (rot) {
                    90 -> i * ow + (sh - 1 - j)
                    180 -> (sh - 1 - j) * ow + (sw - 1 - i)
                    270 -> (sw - 1 - i) * ow + j
                    else -> j * ow + i
                }
                out[o] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun copyPlane(b: java.nio.ByteBuffer, old: ByteArray): ByteArray {
        val d = b.duplicate().apply { rewind() }
        val arr = if (old.size >= d.remaining()) old else ByteArray(d.remaining())
        d.get(arr, 0, d.remaining())
        return arr
    }
}
