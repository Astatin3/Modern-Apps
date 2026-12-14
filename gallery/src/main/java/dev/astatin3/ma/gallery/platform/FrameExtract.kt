package dev.astatin3.ma.gallery.platform

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Frame reads for the motion/burst scrubber.
 *
 * Every retriever call runs on [Dispatchers.IO]; a failed read (no such clip,
 * missing keyframe, revoked access) is null/empty rather than an exception, so
 * the scrubber degrades to its placeholders.
 */
object FrameExtract {
    /** Clip duration in ms, or null when the retriever cannot read it. */
    suspend fun durationMs(
        context: Context,
        uri: Uri,
    ): Long? =
        withContext(Dispatchers.IO) {
            withRetriever(context, uri) { retriever ->
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.takeIf { it > 0 }
            }
        }

    /** One frame at [positionMs], or null when extraction fails. */
    suspend fun frameAt(
        context: Context,
        uri: Uri,
        positionMs: Long,
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            withRetriever(context, uri) { retriever ->
                retriever.getFrameAtTime(
                    positionMs.coerceAtLeast(0L) * MICROS_PER_MILLI,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                )
            }
        }

    /**
     * [count] evenly spaced thumbnails across `0..durationMs`, downscaled for
     * the filmstrip.
     */
    suspend fun thumbnails(
        context: Context,
        uri: Uri,
        durationMs: Long,
        count: Int,
    ): List<Bitmap> =
        withContext(Dispatchers.IO) {
            if (durationMs <= 0 || count <= 0) return@withContext emptyList()
            withRetriever(context, uri) { retriever ->
                val last = (count - 1).coerceAtLeast(1)
                (0 until count).mapNotNull { index ->
                    val timeMs = durationMs * index / last
                    retriever.getScaledFrameAtTime(
                        timeMs * MICROS_PER_MILLI,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        THUMB_WIDTH,
                        THUMB_HEIGHT,
                    )
                }
            }.orEmpty()
        }

    private inline fun <T> withRetriever(
        context: Context,
        uri: Uri,
        block: (MediaMetadataRetriever) -> T,
    ): T? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            block(retriever)
        } catch (_: RuntimeException) {
            null
        } finally {
            retriever.release()
        }
    }

    private const val THUMB_WIDTH = 160
    private const val THUMB_HEIGHT = 160
    private const val MICROS_PER_MILLI = 1000L
}
