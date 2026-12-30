package io.github.mcmahobt.golfswing.video

import android.content.ContentResolver
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns

/** Reads a video's real frame timestamps and basic facts without decoding any frames. */
object VideoProbe {

    fun probe(context: Context, uri: Uri): VideoInfo {
        val start = SystemClock.elapsedRealtime()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: throw IllegalArgumentException("No video track in this file")

            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)

            // One sample per frame. Samples come in decode order, so sort into display order.
            val times = ArrayList<Long>(4096)
            val syncs = ArrayList<Long>(256)
            while (true) {
                val t = extractor.sampleTime
                if (t < 0) break
                times.add(t)
                if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) syncs.add(t)
                if (!extractor.advance()) break
            }
            times.sort()
            syncs.sort()
            if (times.isEmpty()) throw IllegalArgumentException("Video track has no frames")

            var rotation = format.numberOrNull(MediaFormat.KEY_ROTATION)?.toInt() ?: 0
            var captureFps: Float? = null
            var durationUs = format.numberOrNull(MediaFormat.KEY_DURATION)?.toLong() ?: 0L
            var dateTag: String? = null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull()?.let { rotation = it }
                captureFps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                    ?.toFloatOrNull()
                dateTag = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                if (durationUs <= 0) {
                    durationUs = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L) * 1000
                }
            } finally {
                retriever.release()
            }

            val name = displayName(context, uri)
            return VideoInfo(
                uri = uri,
                name = name,
                mime = format.getString(MediaFormat.KEY_MIME) ?: "video/unknown",
                width = format.numberOrNull(MediaFormat.KEY_WIDTH)?.toInt() ?: 0,
                height = format.numberOrNull(MediaFormat.KEY_HEIGHT)?.toInt() ?: 0,
                rotationDegrees = rotation,
                durationUs = durationUs,
                containerFps = format.numberOrNull(MediaFormat.KEY_FRAME_RATE)?.toFloat(),
                captureFps = captureFps,
                frameTimesUs = times.toLongArray(),
                syncTimesUs = syncs.toLongArray(),
                probeMillis = SystemClock.elapsedRealtime() - start,
                sizeBytes = sizeOf(context, uri),
                takenAtMs = takenAt(dateTag, name),
            )
        } finally {
            extractor.release()
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c ->
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                    }
            }.getOrNull()
            if (name != null) return name
        }
        return uri.lastPathSegment ?: "video"
    }

    private fun sizeOf(context: Context, uri: Uri): Long? = runCatching {
        if (uri.scheme == ContentResolver.SCHEME_FILE) uri.path?.let { java.io.File(it).length() }?.takeIf { it > 0 }
        else context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.SIZE)
            if (i >= 0 && c.moveToFirst() && !c.isNull(i)) c.getLong(i) else null
        }
    }.getOrNull()

    /**
     * Filming time: the file's date tag (UTC, like 20261227T213917.000Z) if it is set and not
     * the 1904/1970 placeholder, else a Samsung-style name (20261227_153917.mp4, local time).
     */
    private fun takenAt(tag: String?, name: String): Long? {
        tag?.let { t ->
            for (f in listOf("yyyyMMdd'T'HHmmss.SSS'Z'", "yyyyMMdd'T'HHmmss'Z'", "yyyyMMdd'T'HHmmss")) {
                val fmt = java.text.SimpleDateFormat(f, java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                val ms = runCatching { fmt.parse(t)?.time }.getOrNull()
                if (ms != null && ms > 946_684_800_000L) return ms  // after 2000
            }
        }
        val m = Regex("""(20\d{6})_(\d{6})""").find(name) ?: return null
        return runCatching {
            java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US).parse(m.groupValues[1] + m.groupValues[2])?.time
        }.getOrNull()
    }

    /** MediaFormat stores some numbers as int on one phone and float or long on another. */
    private fun MediaFormat.numberOrNull(key: String): Number? {
        if (!containsKey(key)) return null
        return runCatching { getInteger(key) }.getOrNull()
            ?: runCatching { getLong(key) }.getOrNull()
            ?: runCatching { getFloat(key) }.getOrNull()
    }
}
