package com.vayunmathur.library.image.decoders

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.Size
import com.vayunmathur.library.media.VideoPosterTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

private const val MICROSECONDS_PER_MILLISECOND = 1000L

/**
 * Longest edge a frame may have when the request carries no size.
 *
 * A thumbnail request that never derived a size used to return the full frame —
 * 4K on this device's camera, ~35 MB of ARGB in one tile.
 */
internal const val MAX_FRAME_DIMENSION = 2048

private const val NO_UPSCALE_SCALE = 1f
private const val MIN_FRAME_DIMENSION = 1
private const val NO_ROTATION_DEGREES = 0

private const val FIRST_FRAME_MILLIS = 0L
private const val POSTER_JPEG_QUALITY = 85
private const val POSTER_MAX_ENCODE_ATTEMPTS = 4
private const val POSTER_MIN_DIMENSION = 64
private const val POSTER_DOWNSCALE = 0.75f
private const val BACKFILL_FAILURE_MEMORY = 512

/** Extracts video frames as bitmaps for thumbnail requests. */
object VideoFrameDecoder {

    suspend fun decode(
        request: ImageRequest,
        context: Context?,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val millis = request.videoFrameMillis ?: return@withContext null
        val ctx = context ?: request.context ?: return@withContext null
        val data = request.data ?: return@withContext null

        // The embedded poster is the item's own first frame: already rotated,
        // already scaled down to a thumbnail, and readable without a retriever
        // pass or a cache entry. Only the first frame is stored, so a request
        // for another cover time goes straight to the retriever.
        val embedded = if (millis == FIRST_FRAME_MILLIS) readEmbeddedPoster(ctx, data) else null
        if (embedded != null) {
            decodeEmbeddedPoster(embedded, request.size)?.let { return@withContext it }
        }

        // A stored poster is already rotated and scaled exactly as this request
        // asks, so a hit skips MediaMetadataRetriever entirely. Transformations
        // are applied by ImageLoader after this decoder returns, which is why
        // the cached frame is the pre-transformation one.
        val posterKey = videoPosterCacheKey(request)
        val cached = VideoPosterCache.get(ctx, posterKey)
        if (cached != null) return@withContext cached

        val decoded = runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                bindDataSource(retriever, data, ctx) ?: return@runCatching null
                extractFrame(retriever, millis, request.size)
            } finally {
                runCatching { retriever.release() }
            }
        }.getOrNull() ?: return@withContext null
        VideoPosterCache.put(ctx, posterKey, decoded)
        // A file that carried no poster gets one now, so the next read (and any
        // reader that knows the box) skips the retriever. Only the decoded
        // first frame is a valid default poster; a picked cover stays out of
        // the file.
        if (embedded == null && millis == FIRST_FRAME_MILLIS) {
            backfillEmbeddedPoster(ctx, data, decoded)
        }
        decoded
    }

    private fun bindDataSource(
        retriever: MediaMetadataRetriever,
        data: Any,
        ctx: Context,
    ): Unit? =
        when (data) {
            is Uri -> bindUriSource(retriever, data, ctx)
            is String -> bindStringSource(retriever, data, ctx)
            is File -> {
                retriever.setDataSource(data.absolutePath)
            }
            else -> null
        }

    private fun bindUriSource(
        retriever: MediaMetadataRetriever,
        data: Uri,
        ctx: Context,
    ) {
        val direct = runCatching { retriever.setDataSource(ctx, data) }
        if (direct.isSuccess) return
        // A SAF document URI is not a media URI the resolver hands the
        // retriever; its descriptor is a seekable local file, which is.
        val descriptor = runCatching { ctx.contentResolver.openFileDescriptor(data, "r") }.getOrNull()
        if (descriptor != null) {
            val bound = runCatching { descriptor.use { retriever.setDataSource(it.fileDescriptor) } }
            if (bound.isSuccess) return
        }
        val path = data.path
        if (path != null) {
            retriever.setDataSource(path)
            return
        }
        throw direct.exceptionOrNull() ?: IllegalArgumentException("No data source for $data")
    }

    private fun bindStringSource(
        retriever: MediaMetadataRetriever,
        data: String,
        ctx: Context,
    ): Unit? {
        val uri = runCatching { data.toUri() }.getOrNull()
        if (uri != null && uri.scheme == CONTENT_SCHEME) {
            bindUriSource(retriever, uri, ctx)
            return Unit
        }
        if (data.startsWith(ABSOLUTE_PATH_PREFIX) || data.startsWith(FILE_URI_PREFIX)) {
            val path = data.removePrefix(FILE_URI_PREFIX)
            retriever.setDataSource(path)
            return Unit
        }
        if (data.startsWith(HTTP_PREFIX) || data.startsWith(HTTPS_PREFIX)) {
            // MediaMetadataRetriever supports remote URL – supply empty headers.
            retriever.setDataSource(data, HashMap())
            return Unit
        }
        val file = File(data)
        if (!file.exists()) return null
        retriever.setDataSource(file.absolutePath)
        return Unit
    }

    private fun extractFrame(
        retriever: MediaMetadataRetriever,
        millis: Long,
        size: Size?,
    ): Bitmap? {
        val timeUs = millis * MICROSECONDS_PER_MILLISECOND
        val storedWidth = retriever.metadataInt(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val storedHeight = retriever.metadataInt(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val rotation = retriever.metadataInt(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        val target = frameTargetSize(storedWidth, storedHeight, rotation, size, MAX_FRAME_DIMENSION)
        if (target != null) {
            // Scaled decode at the frame's own aspect ratio inside the requested
            // box; passing the box straight through stretched a 16:9 frame into a
            // square tile. Falls through when the retriever refuses the size.
            val scaled = retriever.getScaledFrameAtTime(
                timeUs, MediaMetadataRetriever.OPTION_CLOSEST, target.width, target.height,
            ) ?: retriever.getScaledFrameAtTime(
                timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, target.width, target.height,
            ) ?: retriever.getScaledFrameAtTime(
                0, MediaMetadataRetriever.OPTION_CLOSEST, target.width, target.height,
            )
            if (scaled != null) {
                return scaled.rotateUnlessDisplayOriented(storedWidth, storedHeight, rotation)
            }
        }
        // No usable dimensions: the frame is the only thing left, so take it
        // whole rather than return nothing.
        val frame =
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: return null
        return frame.rotateUnlessDisplayOriented(storedWidth, storedHeight, rotation)
    }

    private fun MediaMetadataRetriever.metadataInt(key: Int): Int =
        runCatching { extractMetadata(key)?.toIntOrNull() ?: 0 }.getOrDefault(0)

    /**
     * The size to decode at, in the video's **stored** orientation, or null when
     * the dimensions are unknown.
     *
     * The retriever's frame may already be unrotated or display-oriented, so
     * the target is expressed in stored pixels: the display aspect ratio is
     * [storedWidth]x[storedHeight] swapped for a 90/270 rotation, and the scale
     * that fits that oriented frame inside [box] is applied to the stored
     * dimensions. Without a [box] the longest oriented edge is capped at
     * [maxDimension]; a frame already smaller is never upscaled.
     */
    internal fun frameTargetSize(
        storedWidth: Int,
        storedHeight: Int,
        rotationDegrees: Int,
        box: Size?,
        maxDimension: Int,
    ): Size? {
        if (storedWidth <= 0 || storedHeight <= 0) return null
        val orientedWidth = if (VideoPosterTag.swapsDimensions(rotationDegrees)) storedHeight else storedWidth
        val orientedHeight = if (VideoPosterTag.swapsDimensions(rotationDegrees)) storedWidth else storedHeight
        val boxWidth = box?.width?.takeIf { it > 0 }
        val boxHeight = box?.height?.takeIf { it > 0 }
        val scale = when {
            boxWidth != null && boxHeight != null ->
                minOf(boxWidth.toFloat() / orientedWidth, boxHeight.toFloat() / orientedHeight)
            boxWidth != null -> boxWidth.toFloat() / orientedWidth
            boxHeight != null -> boxHeight.toFloat() / orientedHeight
            else -> maxDimension.toFloat() / maxOf(orientedWidth, orientedHeight)
        }
        val effective = minOf(scale, NO_UPSCALE_SCALE)
        return Size(
            (storedWidth * effective).roundToInt().coerceAtLeast(MIN_FRAME_DIMENSION),
            (storedHeight * effective).roundToInt().coerceAtLeast(MIN_FRAME_DIMENSION),
        )
    }

    /**
     * Whether an embedded poster of [posterWidth]x[posterHeight] is at least
     * as large as what this request would decode: the request box (or, when
     * unsized, [maxDimension]) must not need the poster upscaled. A small
     * poster for a fullscreen request fails here so the real frame is decoded.
     */
    internal fun embeddedPosterCoversRequest(
        posterWidth: Int,
        posterHeight: Int,
        box: Size?,
        maxDimension: Int,
    ): Boolean {
        if (posterWidth <= 0 || posterHeight <= 0) return false
        val boxWidth = box?.width?.takeIf { it > 0 }
        val boxHeight = box?.height?.takeIf { it > 0 }
        val needed = when {
            boxWidth != null && boxHeight != null ->
                minOf(boxWidth.toFloat() / posterWidth, boxHeight.toFloat() / posterHeight)
            boxWidth != null -> boxWidth.toFloat() / posterWidth
            boxHeight != null -> boxHeight.toFloat() / posterHeight
            else -> maxDimension.toFloat() / maxOf(posterWidth, posterHeight)
        }
        return needed <= 1f
    }

    /** Rotates [this] only when the retriever returned it in the stored orientation. */
    private fun Bitmap.rotateUnlessDisplayOriented(
        storedWidth: Int,
        storedHeight: Int,
        rotationDegrees: Int,
    ): Bitmap =
        if (VideoPosterTag.needsDisplayRotation(width, height, storedWidth, storedHeight, rotationDegrees)) {
            withRotation(rotationDegrees)
        } else {
            this
        }

    /** Applies the container rotation the retriever leaves off the frame. */
    private fun Bitmap.withRotation(rotationDegrees: Int): Bitmap {
        val degrees = VideoPosterTag.normalizeRotation(rotationDegrees)
        if (degrees == NO_ROTATION_DEGREES) return this
        val rotated = runCatching {
            Bitmap.createBitmap(
                this,
                0,
                0,
                width,
                height,
                Matrix().apply { postRotate(degrees.toFloat()) },
                true,
            )
        }.getOrNull() ?: return this
        if (rotated !== this) runCatching { recycle() }
        return rotated
    }

    /** The poster embedded in [data]'s file, or null when it has none. */
    private fun readEmbeddedPoster(ctx: Context, data: Any): VideoPosterTag.Poster? =
        when (data) {
            is File -> VideoPosterTag.read(data)
            is Uri -> readEmbeddedPoster(ctx, data)
            is String -> when {
                data.startsWith(CONTENT_PREFIX) -> readEmbeddedPoster(ctx, data.toUri())
                data.startsWith(FILE_URI_PREFIX) ->
                    VideoPosterTag.read(File(data.removePrefix(FILE_URI_PREFIX)))
                data.startsWith(ABSOLUTE_PATH_PREFIX) -> VideoPosterTag.read(File(data))
                else -> null
            }
            else -> null
        }

    private fun readEmbeddedPoster(ctx: Context, uri: Uri): VideoPosterTag.Poster? =
        when (uri.scheme) {
            CONTENT_SCHEME -> {
                val descriptor = runCatching {
                    ctx.contentResolver.openFileDescriptor(uri, "r")
                }.getOrNull() ?: return null
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use {
                    VideoPosterTag.read(it.channel)
                }
            }
            FILE_SCHEME -> uri.path?.let { VideoPosterTag.read(File(it)) }
            else -> null
        }

    /**
     * Decodes an embedded poster and fits it to the request box.
     *
     * The JPEG is already display-oriented, so no container rotation is applied
     * here; it is scaled like a retriever frame (fit inside the box, never
     * upscaled) so a tagged file and a freshly decoded one come back the same
     * size.
     */
    private fun decodeEmbeddedPoster(poster: VideoPosterTag.Poster, size: Size?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(poster.jpeg, 0, poster.jpeg.size, bounds)
        // The embedded poster is a small JPEG (the camera writes at most 640 px).
        // A request that wants more pixels than it holds (a fullscreen page) must
        // not be served by upscaling it: return null so the caller decodes the
        // real frame through MediaMetadataRetriever.
        if (!embeddedPosterCoversRequest(bounds.outWidth, bounds.outHeight, size, MAX_FRAME_DIMENSION)) {
            return null
        }
        val target = frameTargetSize(
            bounds.outWidth,
            bounds.outHeight,
            NO_ROTATION_DEGREES,
            size,
            MAX_FRAME_DIMENSION,
        ) ?: return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = posterSampleSize(bounds.outWidth, bounds.outHeight, target)
        }
        val decoded = BitmapFactory.decodeByteArray(poster.jpeg, 0, poster.jpeg.size, options)
            ?: return null
        if (decoded.width == target.width && decoded.height == target.height) return decoded
        return runCatching {
            Bitmap.createScaledBitmap(decoded, target.width, target.height, true).also { scaled ->
                if (scaled !== decoded) decoded.recycle()
            }
        }.getOrElse { decoded }
    }

    /** Power-of-two sample that still leaves at least [target]'s pixels to scale. */
    private fun posterSampleSize(width: Int, height: Int, target: Size): Int {
        var sample = 1
        while (width / (sample * 2) >= target.width && height / (sample * 2) >= target.height) {
            sample *= 2
        }
        return sample
    }

    /** Appends [bitmap] to the source file when it is writable; failures are remembered. */
    private fun backfillEmbeddedPoster(ctx: Context, data: Any, bitmap: Bitmap) {
        val key = data.toString()
        if (key in backfillFailures) return
        val jpeg = encodePosterJpeg(bitmap) ?: return
        val appended = when (data) {
            is File -> VideoPosterTag.append(data, jpeg, rotationBaked = true)
            is Uri -> appendEmbeddedPoster(ctx, data, jpeg)
            is String -> when {
                data.startsWith(CONTENT_PREFIX) ->
                    appendEmbeddedPoster(ctx, data.toUri(), jpeg)
                data.startsWith(FILE_URI_PREFIX) ->
                    VideoPosterTag.append(
                        File(data.removePrefix(FILE_URI_PREFIX)),
                        jpeg,
                        rotationBaked = true,
                    )
                data.startsWith(ABSOLUTE_PATH_PREFIX) ->
                    VideoPosterTag.append(File(data), jpeg, rotationBaked = true)
                else -> false
            }
            else -> false
        }
        if (!appended) rememberBackfillFailure(key)
    }

    private fun appendEmbeddedPoster(ctx: Context, uri: Uri, jpeg: ByteArray): Boolean =
        when (uri.scheme) {
            CONTENT_SCHEME -> {
                val descriptor = runCatching {
                    ctx.contentResolver.openFileDescriptor(uri, "rw")
                }.getOrNull() ?: return false
                ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use {
                    VideoPosterTag.append(it.channel, jpeg, rotationBaked = true)
                }
            }
            FILE_SCHEME -> uri.path?.let { VideoPosterTag.append(File(it), jpeg, true) } ?: false
            else -> false
        }

    /** JPEG bytes for [bitmap], downscaled until the poster fits the box cap. */
    private fun encodePosterJpeg(bitmap: Bitmap): ByteArray? {
        var candidate = bitmap
        var owned = false
        try {
            repeat(POSTER_MAX_ENCODE_ATTEMPTS) {
                val bytes = compressPosterJpeg(candidate) ?: return null
                if (bytes.size <= VideoPosterTag.MAX_POSTER_BYTES) return bytes
                if (candidate.width <= POSTER_MIN_DIMENSION ||
                    candidate.height <= POSTER_MIN_DIMENSION
                ) {
                    return null
                }
                val scaled = Bitmap.createScaledBitmap(
                    candidate,
                    (candidate.width * POSTER_DOWNSCALE).roundToInt().coerceAtLeast(1),
                    (candidate.height * POSTER_DOWNSCALE).roundToInt().coerceAtLeast(1),
                    true,
                )
                if (owned) candidate.recycle()
                candidate = scaled
                owned = scaled !== bitmap
            }
            return null
        } finally {
            if (owned) candidate.recycle()
        }
    }

    private fun compressPosterJpeg(bitmap: Bitmap): ByteArray? {
        val out = ByteArrayOutputStream()
        return if (bitmap.compress(Bitmap.CompressFormat.JPEG, POSTER_JPEG_QUALITY, out)) {
            out.toByteArray()
        } else {
            null
        }
    }
}

/**
 * Sources whose poster append failed (read-only media, a closed provider).
 *
 * Kept in memory so a read-only tile does not try (and fail) a write on every
 * scroll; bounded so a large library cannot grow it without limit.
 */
private val backfillFailures: MutableSet<String> =
    java.util.Collections.synchronizedSet(LinkedHashSet<String>())

private fun rememberBackfillFailure(key: String) {
    synchronized(backfillFailures) {
        if (backfillFailures.size >= BACKFILL_FAILURE_MEMORY) {
            val oldest = backfillFailures.iterator()
            if (oldest.hasNext()) {
                oldest.next()
                oldest.remove()
            }
        }
        backfillFailures.add(key)
    }
}

private const val CONTENT_SCHEME = "content"
private const val FILE_SCHEME = "file"
private const val CONTENT_PREFIX = "content://"
private const val ABSOLUTE_PATH_PREFIX = "/"
private const val FILE_URI_PREFIX = "file://"
private const val HTTP_PREFIX = "http://"
private const val HTTPS_PREFIX = "https://"
