package dev.astatin3.ma.gallery.platform

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.LruCache
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Frame reads for the motion/burst scrubber.
 *
 * Every retriever call runs on [Dispatchers.IO]; a failed read (no such clip,
 * missing keyframe, revoked access) is null/empty rather than an exception, so
 * the scrubber degrades to its placeholders.
 *
 * A retriever parses the clip's container on `setDataSource`, which costs far
 * more than a seek-and-decode of one frame. Scrubbing decodes frames of the same
 * clip in a burst, so the open retriever is kept per clip ([RETRIEVER_CACHE_ENTRIES]
 * of them, released on eviction) and the scaled preview frames it produced are
 * kept in [frames], keyed by clip, time bucket and size. A drag back over the
 * clip then costs no decode at all, and a fresh position costs one seek instead
 * of a container parse.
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
                withSlot(context, uri) { retriever ->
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
            withSlot(context, uri) { retriever ->
                retriever.getFrameAtTime(
                    positionMs.coerceAtLeast(0L) * MICROS_PER_MILLI,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                )
            }
        }

    /**
     * One frame at [positionMs], scaled down to fit [maxEdge] on its longest
     * side: a preview, not the frame a save writes. Unlike [frameAt] it never
     * decodes the full frame when the retriever can scale it, and frames closer
     * than [PREVIEW_QUANTUM_MS] share one decode from [frames]. The returned
     * bitmap is owned by the cache: never recycle it.
     */
    suspend fun scaledFrameAt(
        context: Context,
        uri: Uri,
        positionMs: Long,
        maxEdge: Int,
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            if (maxEdge <= 0) return@withContext null
            val timeMs = quantizePreviewMs(positionMs)
            val key = FrameKey(uri, timeMs, maxEdge)
            frames.get(key)?.let { return@withContext it }
            val startedAt = SystemClock.elapsedRealtime()
            val frame =
                withSlot(context, uri) { retriever ->
                    decodeScaled(retriever, timeMs, maxEdge)
                }
            if (frame != null) {
                frames.put(key, frame)
                Log.debug(
                    TAG,
                    "preview ${uri.lastPathSegment} @${timeMs}ms edge=$maxEdge " +
                        "in ${SystemClock.elapsedRealtime() - startedAt}ms",
                )
            }
            frame
        }

    private fun decodeScaled(
        retriever: MediaMetadataRetriever,
        timeMs: Long,
        maxEdge: Int,
    ): Bitmap? {
        val micros = timeMs * MICROS_PER_MILLI
        val scaled =
            retriever.getScaledFrameAtTime(
                micros,
                MediaMetadataRetriever.OPTION_CLOSEST,
                maxEdge,
                maxEdge,
            )
        if (scaled != null) return scaled
        val frame =
            retriever.getFrameAtTime(
                micros,
                MediaMetadataRetriever.OPTION_CLOSEST,
            ) ?: return null
        val longest = maxOf(frame.width, frame.height)
        if (longest <= maxEdge) return frame
        val scale = maxEdge.toFloat() / longest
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

    /**
     * [count] evenly spaced thumbnails across `0..durationMs`, downscaled for
     * the filmstrip. They are read in ascending time order from one retriever:
     * each seek starts where the previous decode ended, and the container is
     * parsed once instead of once per tile.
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
            withSlot(context, uri) { retriever ->
                (0 until count).mapNotNull { index ->
                    thumbAt(retriever, durationMs * index / last)
                }
            } ?: emptyList()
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

    /**
     * [count] evenly spaced preview frames across `0..durationMs`, decoded into
     * [frames] in parallel ([SAMPLE_WORKERS] retrievers at once) so a scrubber
     * can repaint from [cachedSample] while the thumb moves. [onSample] reports
     * each frame as it lands, so the scrubber works before the strip is complete.
     *
     * Each worker opens its own retriever and owns a contiguous slice of the
     * timeline: the shared slot serialises decodes, and contiguous slices keep
     * each worker's seeks moving forward while the first frame of every slice
     * covers the whole clip early.
     */
    suspend fun prefetchSamples(
        context: Context,
        uri: Uri,
        durationMs: Long,
        maxEdge: Int,
        count: Int,
        onSample: (Long) -> Unit,
    ) {
        withContext(Dispatchers.IO) {
            if (durationMs <= 0L || maxEdge <= 0 || count <= 0) return@withContext
            val last = (count - 1).coerceAtLeast(1)
            val times = (0 until count).map { quantizePreviewMs(durationMs * it / last) }.distinct()
            val workers = minOf(SAMPLE_WORKERS, times.size)
            val chunkSize = (times.size + workers - 1) / workers
            coroutineScope {
                times
                    .chunked(chunkSize)
                    .map { chunk ->
                        async {
                            val retriever = MediaMetadataRetriever()
                            try {
                                val descriptor =
                                    context.contentResolver.openAssetFileDescriptor(uri, "r")
                                        ?: return@async
                                descriptor.use {
                                    retriever.setDataSource(
                                        it.fileDescriptor,
                                        it.startOffset,
                                        it.length,
                                    )
                                }
                                chunk.forEach { timeMs ->
                                    val key = FrameKey(uri, timeMs, maxEdge)
                                    val stored =
                                        frames.get(key) ?: decodeScaled(retriever, timeMs, maxEdge)
                                    if (stored != null) {
                                        frames.put(key, stored)
                                        onSample(timeMs)
                                    }
                                }
                            } catch (_: RuntimeException) {
                                // A clip the retriever cannot open leaves the
                                // caller on whatever preview it already shows.
                            } finally {
                                retriever.release()
                            }
                        }
                    }.awaitAll()
            }
        }
    }

    /**
     * The cached preview frame at the sample time nearest [positionMs], or null
     * before [prefetchSamples] has stored any. A plain cache read, so a drag can
     * call it on every tick.
     */
    fun cachedSample(
        uri: Uri,
        positionMs: Long,
        maxEdge: Int,
        sampleTimes: LongArray,
    ): Bitmap? {
        var nearest: Long? = null
        for (time in sampleTimes) {
            if (nearest == null || abs(time - positionMs) < abs(nearest - positionMs)) nearest = time
        }
        return nearest?.let { frames.get(FrameKey(uri, it, maxEdge)) }
    }

    private fun quantizePreviewMs(positionMs: Long): Long {
        val clamped = positionMs.coerceAtLeast(0L)
        return (clamped / PREVIEW_QUANTUM_MS) * PREVIEW_QUANTUM_MS
    }

    /**
     * Runs [block] against a retriever for [uri] and gives it back. The slot is
     * held for the duration so an eviction cannot release a retriever in use.
     */
    private suspend fun <T> withSlot(
        context: Context,
        uri: Uri,
        block: (MediaMetadataRetriever) -> T?,
    ): T? {
        val slot = acquire(context, uri) ?: return null
        return try {
            slot.mutex.withLock { runCatching { block(slot.retriever) }.getOrNull() }
        } finally {
            release(slot)
        }
    }

    private fun acquire(
        context: Context,
        uri: Uri,
    ): RetrieverSlot? =
        synchronized(retrievers) {
            retrievers.get(uri)?.let { cached ->
                synchronized(cached) { cached.users++ }
                return cached
            }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
            } catch (_: RuntimeException) {
                retriever.release()
                return null
            }
            RetrieverSlot(retriever).also { slot ->
                synchronized(slot) { slot.users = 1 }
                retrievers.put(uri, slot)
            }
        }

    private fun release(slot: RetrieverSlot) {
        synchronized(slot) {
            slot.users--
            if (slot.users == 0 && slot.retired) slot.retriever.release()
        }
    }

    /**
     * One open retriever plus its users. `MediaMetadataRetriever` is not
     * thread-safe, so [mutex] serialises its use; [users] and [retired] keep an
     * evicted retriever alive until its last user gives it back.
     */
    private class RetrieverSlot(
        val retriever: MediaMetadataRetriever,
    ) {
        val mutex = Mutex()
        var users = 0
        var retired = false
    }

    private data class FrameKey(
        val uri: Uri,
        val timeMs: Long,
        val maxEdge: Int,
    )

    private val retrievers =
        object : LruCache<Uri, RetrieverSlot>(RETRIEVER_CACHE_ENTRIES) {
            override fun entryRemoved(
                evicted: Boolean,
                key: Uri,
                oldValue: RetrieverSlot,
                newValue: RetrieverSlot?,
            ) {
                synchronized(oldValue) {
                    oldValue.retired = true
                    if (oldValue.users == 0) oldValue.retriever.release()
                }
            }
        }

    /** Preview frames only: a full-resolution frame must never land here. */
    private val frames =
        object : LruCache<FrameKey, Bitmap>(FRAME_CACHE_BYTES) {
            override fun sizeOf(
                key: FrameKey,
                value: Bitmap,
            ): Int = value.byteCount
        }

    private const val TAG = "FrameExtract"

    /** Positions closer than this share one preview decode (half a 30 fps frame). */
    private const val PREVIEW_QUANTUM_MS = 16L

    /** Preview frame cache: an editor frame plus a scrubber's sample strip. */
    private const val FRAME_CACHE_BYTES = 32 * 1024 * 1024

    /** Retrievers a sample prefetch decodes with at once. */
    private const val SAMPLE_WORKERS = 3

    /** Open retrievers kept at once; the last two clips scrubbed. */
    private const val RETRIEVER_CACHE_ENTRIES = 2

    private const val THUMB_WIDTH = 160
    private const val THUMB_HEIGHT = 160
    private const val MICROS_PER_MILLI = 1000L
}
