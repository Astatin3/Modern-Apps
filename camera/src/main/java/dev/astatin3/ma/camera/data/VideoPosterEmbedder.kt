package dev.astatin3.ma.camera.data

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.media.VideoPosterTag
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/**
 * Embeds a finished recording's own thumbnail in its MP4 before the file is
 * copied into MediaStore.
 *
 * The poster is the first sync frame, scaled down (never upscaled) and rotated
 * into its display orientation, then stored in a trailing `uuid` box by
 * [VideoPosterTag]. Appending happens on the staged cache file, so the copy
 * that lands in MediaStore (or a SAF document) already carries it. Extraction
 * is best-effort: a file the retriever cannot read is still saved, just
 * without a poster.
 */
internal object VideoPosterEmbedder {

    private const val TAG = "VideoPoster"
    private const val POSTER_MAX_EDGE = 640
    private const val JPEG_QUALITY = 85
    private const val MAX_ENCODE_ATTEMPTS = 4
    private const val MIN_DIMENSION = 64
    private const val DOWNSCALE = 0.75f
    private const val NO_UPSCALE = 1f
    private const val NO_ROTATION_DEGREES = 0
    private const val FIRST_FRAME_MICROS = 0L
    private const val MIN_SCALE_DIMENSION = 1

    /** Embeds a poster into [file]; a file that already carries one is left alone. */
    fun embed(file: File, motionPhoto: Boolean = false): Boolean {
        if (!file.isFile) return false
        if (VideoPosterTag.read(file) != null) return true
        return runCatching {
            val poster = extractPoster(file) ?: return@runCatching false
            val appended = VideoPosterTag.append(
                file,
                poster.jpeg,
                poster.rotationBaked,
                motionPhoto = motionPhoto,
            )
            if (appended) {
                Log.debug(TAG, "Embedded ${poster.jpeg.size}-byte poster in ${file.name}")
            } else {
                Log.status(TAG, "Poster append refused for ${file.name}")
            }
            appended
        }.getOrElse { e ->
            Log.status(TAG, "Poster embed failed for ${file.name}", e)
            false
        }
    }

    private fun extractPoster(file: File): VideoPosterTag.Poster? {
        val retriever = MediaMetadataRetriever()
        var frame: Bitmap? = null
        var oriented: Bitmap? = null
        return try {
            retriever.setDataSource(file.absolutePath)
            val storedWidth = retriever.metadataInt(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val storedHeight = retriever.metadataInt(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val rotation = retriever.metadataInt(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            if (storedWidth <= 0 || storedHeight <= 0) return null
            val scale = minOf(
                NO_UPSCALE,
                POSTER_MAX_EDGE.toFloat() / maxOf(storedWidth, storedHeight).toFloat(),
            )
            val targetWidth = (storedWidth * scale).roundToInt().coerceAtLeast(MIN_SCALE_DIMENSION)
            val targetHeight = (storedHeight * scale).roundToInt().coerceAtLeast(MIN_SCALE_DIMENSION)
            val raw = retriever.getScaledFrameAtTime(
                FIRST_FRAME_MICROS,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                targetWidth,
                targetHeight,
            ) ?: retriever.getFrameAtTime(
                FIRST_FRAME_MICROS,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: return null
            frame = raw
            oriented = if (
                VideoPosterTag.needsDisplayRotation(
                    raw.width,
                    raw.height,
                    storedWidth,
                    storedHeight,
                    rotation,
                )
            ) {
                raw.rotate(VideoPosterTag.normalizeRotation(rotation))
            } else {
                raw
            }
            val jpeg = encodeJpeg(oriented) ?: return null
            VideoPosterTag.Poster(jpeg, rotationBaked = true)
        } finally {
            if (oriented != null && oriented !== frame) oriented.recycle()
            frame?.takeIf { !it.isRecycled }?.recycle()
            runCatching { retriever.release() }
        }
    }

    private fun MediaMetadataRetriever.metadataInt(key: Int): Int =
        runCatching { extractMetadata(key)?.toIntOrNull() ?: 0 }.getOrDefault(0)

    private fun Bitmap.rotate(degrees: Int): Bitmap {
        if (degrees == NO_ROTATION_DEGREES) return this
        return runCatching {
            Bitmap.createBitmap(
                this,
                0,
                0,
                width,
                height,
                Matrix().apply { postRotate(degrees.toFloat()) },
                true,
            )
        }.getOrNull() ?: this
    }

    /** JPEG bytes for [bitmap], downscaled until it fits the box cap. */
    private fun encodeJpeg(bitmap: Bitmap): ByteArray? {
        var candidate = bitmap
        var owned = false
        try {
            repeat(MAX_ENCODE_ATTEMPTS) {
                val bytes = compressJpeg(candidate) ?: return null
                if (bytes.size <= VideoPosterTag.MAX_POSTER_BYTES) return bytes
                if (candidate.width <= MIN_DIMENSION || candidate.height <= MIN_DIMENSION) {
                    return null
                }
                val scaled = Bitmap.createScaledBitmap(
                    candidate,
                    (candidate.width * DOWNSCALE).roundToInt().coerceAtLeast(MIN_SCALE_DIMENSION),
                    (candidate.height * DOWNSCALE).roundToInt().coerceAtLeast(MIN_SCALE_DIMENSION),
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

    private fun compressJpeg(bitmap: Bitmap): ByteArray? {
        val out = ByteArrayOutputStream()
        return if (bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
            out.toByteArray()
        } else {
            null
        }
    }
}
