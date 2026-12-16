package dev.astatin3.ma.camera.data

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.media.SharpnessScore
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
 * [VideoPosterTag]. A Motion Photo's poster is the clip's sharpest frame — the
 * key frame, scored at capture time where the camera already holds the clip —
 * and its time is stored beside the poster so the gallery shows and edits that
 * frame without scanning the clip again. Appending happens on the staged cache
 * file, so the copy that lands in MediaStore (or a SAF document) already
 * carries it. Extraction is best-effort: a file the retriever cannot read is
 * still saved, just without a poster.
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
    private const val MICROS_PER_MILLI = 1_000L
    private const val SCORE_SAMPLES = 8
    private const val SCORE_MAX_EDGE = 320
    private const val NO_FRAME_MS = 0L

    /**
     * Embeds a poster into [file]; a file that already carries one is left
     * alone. Returns the poster's JPEG bytes (the new or the existing one),
     * or null when no poster could be embedded — the caller uses them for the
     * last-capture tile without decoding the clip again.
     */
    fun embed(file: File, motionPhoto: Boolean = false): ByteArray? {
        if (!file.isFile) return null
        VideoPosterTag.read(file)?.let { return it.jpeg }
        return runCatching {
            val poster = extractPoster(file, motionPhoto = motionPhoto) ?: return@runCatching null
            val appended = VideoPosterTag.append(
                file,
                poster.jpeg,
                poster.rotationBaked,
                motionPhoto = motionPhoto,
                keyFrameMs = poster.keyFrameMs,
            )
            if (appended) {
                Log.debug(
                    TAG,
                    "Embedded ${poster.jpeg.size}-byte poster in ${file.name} " +
                        "keyFrameMs=${poster.keyFrameMs}",
                )
                poster.jpeg
            } else {
                Log.status(TAG, "Poster append refused for ${file.name}")
                null
            }
        }.getOrElse { e ->
            Log.status(TAG, "Poster embed failed for ${file.name}", e)
            null
        }
    }

    /**
     * The existing poster JPEG when [file] already carries one, else one cheap
     * first-sync-frame decode at poster size (no sharpness scan) for the
     * last-capture tile — the tile lands while [embed] still scans a Motion
     * Photo's frames. Null when the clip cannot be read.
     */
    fun quickPoster(file: File): ByteArray? {
        if (!file.isFile) return null
        VideoPosterTag.read(file)?.let { return it.jpeg }
        return runCatching { extractPoster(file, motionPhoto = false)?.jpeg }.getOrNull()
    }

    private fun extractPoster(
        file: File,
        motionPhoto: Boolean,
    ): VideoPosterTag.Poster? {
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
            // A motion photo's key frame is its sharpest frame, picked here at
            // capture time; a clip whose frames cannot be scored falls back to
            // its first sync frame with no key-frame time.
            val sharpestMs = if (motionPhoto) sharpestFrameMs(retriever) else null
            val positionMs = sharpestMs ?: NO_FRAME_MS
            val positionMicros = positionMs * MICROS_PER_MILLI
            val option =
                if (sharpestMs != null) {
                    MediaMetadataRetriever.OPTION_CLOSEST
                } else {
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                }
            val raw = retriever.getScaledFrameAtTime(
                positionMicros,
                option,
                targetWidth,
                targetHeight,
            ) ?: retriever.getFrameAtTime(positionMicros, option) ?: return null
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
            VideoPosterTag.Poster(
                jpeg,
                rotationBaked = true,
                keyFrameMs = sharpestMs,
            )
        } finally {
            if (oriented != null && oriented !== frame) oriented.recycle()
            frame?.takeIf { !it.isRecycled }?.recycle()
            runCatching { retriever.release() }
        }
    }

    /**
     * Time in ms of the sharpest of [SCORE_SAMPLES] evenly spaced frames, or
     * null when the clip has no readable duration or no frame scores. Each
     * frame is decoded at [SCORE_MAX_EDGE], the size the variance of the
     * Laplacian needs to tell focus apart; ties keep the earliest frame.
     */
    private fun sharpestFrameMs(retriever: MediaMetadataRetriever): Long? {
        val durationMs =
            retriever.metadataInt(MediaMetadataRetriever.METADATA_KEY_DURATION).toLong()
        if (durationMs <= 0) return null
        val last = SCORE_SAMPLES - 1
        var bestMs: Long? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (index in 0 until SCORE_SAMPLES) {
            val timeMs = durationMs * index / last
            val frame = retriever.getScaledFrameAtTime(
                timeMs * MICROS_PER_MILLI,
                MediaMetadataRetriever.OPTION_CLOSEST,
                SCORE_MAX_EDGE,
                SCORE_MAX_EDGE,
            ) ?: continue
            val score =
                try {
                    val pixels = IntArray(frame.width * frame.height)
                    frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
                    SharpnessScore.varianceOfLaplacian(pixels, frame.width, frame.height)
                } finally {
                    frame.recycle()
                }
            if (score > bestScore) {
                bestScore = score
                bestMs = timeMs
            }
        }
        return bestMs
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
