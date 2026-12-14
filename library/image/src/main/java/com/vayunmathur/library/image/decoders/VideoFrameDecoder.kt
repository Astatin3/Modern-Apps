package com.vayunmathur.library.image.decoders

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.net.toUri
import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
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
private const val QUARTER_TURN_DEGREES = 90
private const val THREE_QUARTER_TURN_DEGREES = 270
private const val FULL_TURN_DEGREES = 360

/** Extracts video frames as bitmaps for thumbnail requests. */
object VideoFrameDecoder {

    suspend fun decode(
        request: ImageRequest,
        context: Context?,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val millis = request.videoFrameMillis ?: return@withContext null
        val ctx = context ?: request.context ?: return@withContext null
        val data = request.data ?: return@withContext null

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
        val orientedWidth = if (swapsDimensions(rotationDegrees)) storedHeight else storedWidth
        val orientedHeight = if (swapsDimensions(rotationDegrees)) storedWidth else storedHeight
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

    /** Rotates [this] only when the retriever returned it in the stored orientation. */
    private fun Bitmap.rotateUnlessDisplayOriented(
        storedWidth: Int,
        storedHeight: Int,
        rotationDegrees: Int,
    ): Bitmap =
        if (frameNeedsRotation(width, height, storedWidth, storedHeight, rotationDegrees)) {
            withRotation(rotationDegrees)
        } else {
            this
        }

    /** Applies the container rotation the retriever leaves off the frame. */
    private fun Bitmap.withRotation(rotationDegrees: Int): Bitmap {
        val degrees = normalizeRotation(rotationDegrees)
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
}

/**
 * Whether a decoded frame still needs the container rotation applied.
 *
 * Retrievers differ: some return frames in the stored orientation, others
 * already apply the container rotation. For quarter turns the bitmap's aspect
 * tells them apart: compare it with the display aspect (the stored dimensions
 * swapped) and the stored aspect. A frame closer to the display aspect was
 * already rotated by the retriever. Zero-degree and half-turn rotations do not
 * swap dimensions, so a 180° frame cannot be told apart by size; the platform
 * retrievers this decoder supports already apply that rotation, so it is not
 * applied again. Unknown dimensions fall back to applying the rotation.
 */
internal fun frameNeedsRotation(
    frameWidth: Int,
    frameHeight: Int,
    storedWidth: Int,
    storedHeight: Int,
    rotationDegrees: Int,
): Boolean {
    if (normalizeRotation(rotationDegrees) == NO_ROTATION_DEGREES) return false
    if (frameWidth <= 0 || frameHeight <= 0 || storedWidth <= 0 || storedHeight <= 0) return true
    if (!swapsDimensions(rotationDegrees)) return false
    val frameAspect = frameWidth.toFloat() / frameHeight
    val storedAspect = storedWidth.toFloat() / storedHeight
    val displayAspect = storedHeight.toFloat() / storedWidth
    return abs(frameAspect - displayAspect) > abs(frameAspect - storedAspect)
}

/** Clockwise rotation for a container rotation value, normalised to 0..359. */
internal fun normalizeRotation(degrees: Int): Int =
    ((degrees % FULL_TURN_DEGREES) + FULL_TURN_DEGREES) % FULL_TURN_DEGREES

/** True when a rotation swaps the stored width and height. */
internal fun swapsDimensions(rotationDegrees: Int): Boolean {
    val normalized = normalizeRotation(rotationDegrees)
    return normalized == QUARTER_TURN_DEGREES || normalized == THREE_QUARTER_TURN_DEGREES
}

private const val CONTENT_SCHEME = "content"
private const val ABSOLUTE_PATH_PREFIX = "/"
private const val FILE_URI_PREFIX = "file://"
private const val HTTP_PREFIX = "http://"
private const val HTTPS_PREFIX = "https://"
