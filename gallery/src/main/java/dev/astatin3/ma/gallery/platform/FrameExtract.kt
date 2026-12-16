package dev.astatin3.ma.gallery.platform

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Frame reads for the motion/burst scrubber.
 *
 * Every retriever call runs on [Dispatchers.IO]; a failed read (no such clip,
 * missing keyframe, revoked access) is null/empty rather than an exception, so
 * the scrubber degrades to its placeholders.
 */
object FrameExtract {
    /**
     * Clip duration in ms, or null when it cannot be read.
     *
     * A MediaStore file URI does not always report its duration through the
     * context-based `setDataSource`, so the file descriptor is read directly
     * and the MediaStore duration column is the last resort.
     */
    suspend fun durationMs(
        context: Context,
        uri: Uri,
    ): Long? =
        withContext(Dispatchers.IO) {
            val fromRetriever =
                withRetriever(context, uri) { retriever ->
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()
                        ?.takeIf { it > 0 }
                }
            fromRetriever ?: mediaStoreDuration(context, uri)
        }

    private fun mediaStoreDuration(
        context: Context,
        uri: Uri,
    ): Long? =
        runCatching {
            context.contentResolver
                .query(uri, arrayOf(MediaStore.Video.VideoColumns.DURATION), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getLong(0).takeIf { it > 0 } else null
                }
        }.getOrNull()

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
     * One frame at [positionMs], scaled down to fit [maxEdge] on its longest
     * side: the key-frame slider's preview, which decodes on every drag tick.
     * Unlike [frameAt] it never decodes the full frame when the retriever can
     * scale it.
     */
    suspend fun scaledFrameAt(
        context: Context,
        uri: Uri,
        positionMs: Long,
        maxEdge: Int,
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            if (maxEdge <= 0) return@withContext null
            val micros = positionMs.coerceAtLeast(0L) * MICROS_PER_MILLI
            withRetriever(context, uri) { retriever ->
                val scaled =
                    retriever.getScaledFrameAtTime(
                        micros,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                        maxEdge,
                        maxEdge,
                    )
                if (scaled != null) return@withRetriever scaled
                val frame =
                    retriever.getFrameAtTime(
                        micros,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                    ) ?: return@withRetriever null
                val longest = maxOf(frame.width, frame.height)
                if (longest <= maxEdge) return@withRetriever frame
                val scale = maxEdge.toFloat() / longest
                val out =
                    Bitmap.createScaledBitmap(
                        frame,
                        (frame.width * scale).toInt().coerceAtLeast(1),
                        (frame.height * scale).toInt().coerceAtLeast(1),
                        true,
                    )
                if (out !== frame) frame.recycle()
                out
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
            val last = (count - 1).coerceAtLeast(1)
            val gate = Semaphore(THUMB_PARALLELISM)
            coroutineScope {
                (0 until count)
                    .map { index ->
                        async {
                            gate.withPermit {
                                val timeMs = durationMs * index / last
                                withRetriever(context, uri) { retriever ->
                                    thumbAt(retriever, timeMs)
                                }
                            }
                        }
                    }.awaitAll()
                    .filterNotNull()
            }
        }

    /**
     * One downscaled filmstrip frame. Some devices' retrievers return null from
     * `getScaledFrameAtTime` for a short clip's key frame, so fall back to a
     * full frame shrunk here.
     */
    private fun thumbAt(
        retriever: MediaMetadataRetriever,
        timeMs: Long,
    ): Bitmap? {
        val scaled =
            retriever.getScaledFrameAtTime(
                timeMs * MICROS_PER_MILLI,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                THUMB_WIDTH,
                THUMB_HEIGHT,
            )
        if (scaled != null) return scaled
        val frame =
            retriever.getFrameAtTime(
                timeMs * MICROS_PER_MILLI,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: return null
        val longest = maxOf(frame.width, frame.height)
        if (longest <= THUMB_WIDTH) return frame
        val scale = THUMB_WIDTH.toFloat() / longest
        val out =
            Bitmap.createScaledBitmap(
                frame,
                (frame.width * scale).toInt().coerceAtLeast(1),
                (frame.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        if (out !== frame) frame.recycle()
        return out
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

    /** Retrievers decoding the filmstrip at once; each holds a full frame. */
    private const val THUMB_PARALLELISM = 3

    private const val THUMB_WIDTH = 160
    private const val THUMB_HEIGHT = 160
    private const val MICROS_PER_MILLI = 1000L
}
