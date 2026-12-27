package io.github.mcmahobt.golfswing.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.Closeable

/**
 * Decodes single frames for the scrubber, by exact timestamp.
 * Simple first version: each request decodes from the previous keyframe, so it is
 * not fast. Later pieces will decode the whole swing once, in order.
 */
class FrameSource(context: Context, uri: Uri) : Closeable {
    private val lock = Any()
    private var retriever: MediaMetadataRetriever? =
        MediaMetadataRetriever().apply { setDataSource(context, uri) }

    fun frameAt(timeUs: Long): Bitmap? = synchronized(lock) {
        val r = retriever ?: return null
        runCatching { r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST) }.getOrNull()
    }

    override fun close() = synchronized(lock) {
        retriever?.release()
        retriever = null
    }
}
