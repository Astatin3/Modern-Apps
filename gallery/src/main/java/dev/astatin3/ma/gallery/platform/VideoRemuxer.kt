package dev.astatin3.ma.gallery.platform

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/**
 * Rotate and trim a video without re-encoding it.
 *
 * Rotation is written as the output's display matrix (`MediaMuxer`'s
 * orientation hint), so the frames themselves are untouched and no decoder
 * runs. Trimming copies the source samples between the two cut points: the
 * output starts at the first sync frame at or after the requested start (a
 * stream cannot be cut mid-GOP without re-encoding) and every sample's
 * presentation time is shifted so the output starts at zero. All tracks share
 * one origin — the video's first kept sample — so audio stays in sync.
 *
 * The result lands in the app cache; publishing it is the caller's job. Any
 * failure (unreadable source, no track, muxer error) returns null and leaves no
 * file behind.
 */
object VideoRemuxer {
    /** What to change about the source clip. */
    data class Edit(
        /** Quarter turns clockwise to add on top of the source's own rotation. */
        val rotationQuarterTurns: Int = 0,
        /** First kept frame, or null to keep the source start. */
        val trimStartMs: Long? = null,
        /** Last kept frame, or null to keep the source end. */
        val trimEndMs: Long? = null,
    )

    /** True when [edit] would change nothing, so no file needs writing. */
    fun isIdentity(edit: Edit): Boolean =
        edit.rotationQuarterTurns % FULL_TURN == 0 &&
            edit.trimStartMs == null &&
            edit.trimEndMs == null

    /**
     * Writes [source] with [edit] applied to a new file in [cacheDir] named
     * after [nameHint]. Runs on [Dispatchers.IO].
     */
    suspend fun remux(
        context: Context,
        source: Uri,
        edit: Edit,
        cacheDir: File,
        nameHint: String,
    ): File? =
        withContext(Dispatchers.IO) {
            val output = File(cacheDir, "$nameHint.remux.mp4")
            val written = runCatching { remuxTo(context, source, edit, output) }.getOrDefault(false)
            if (written) {
                output
            } else {
                output.delete()
                null
            }
        }

    private fun remuxTo(
        context: Context,
        source: Uri,
        edit: Edit,
        output: File,
    ): Boolean {
        output.delete()
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(context, source, null)
            val tracks = selectTracks(extractor)
            if (tracks.isEmpty()) return false
            val startUs = (edit.trimStartMs ?: 0L) * MICROS_PER_MILLI
            val endUs = edit.trimEndMs?.let { it * MICROS_PER_MILLI } ?: Long.MAX_VALUE
            val baseUs = cutOrigin(extractor, tracks, startUs) ?: return false
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxerTracks = HashMap<Int, Int>()
            for (track in tracks) {
                muxerTracks[track] = muxer.addTrack(extractor.getTrackFormat(track))
            }
            val rotation =
                (sourceRotation(context, source) + QUARTER_TURN * edit.rotationQuarterTurns) % FULL_TURN
            muxer.setOrientationHint((rotation + FULL_TURN) % FULL_TURN)
            muxer.start()
            for (track in tracks) {
                copyTrack(extractor, muxer, track, muxerTracks.getValue(track), baseUs, endUs)
            }
            muxer.stop()
            true
        } catch (_: RuntimeException) {
            output.delete()
            false
        } finally {
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    private fun selectTracks(extractor: MediaExtractor): List<Int> {
        val tracks = mutableListOf<Int>()
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(VIDEO_PREFIX) || mime.startsWith(AUDIO_PREFIX)) tracks += index
        }
        return tracks
    }

    /**
     * The time the output starts at: the first sync frame at or after
     * [startUs] on the video track, or the first sample when there is no video.
     */
    private fun cutOrigin(
        extractor: MediaExtractor,
        tracks: List<Int>,
        startUs: Long,
    ): Long? {
        val ordered = tracks.sortedByDescending { isVideo(extractor, it) }
        for (track in ordered) {
            val video = isVideo(extractor, track)
            selectOnly(extractor, track)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            while (extractor.sampleTime >= 0) {
                val time = extractor.sampleTime
                val sync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                if (time >= startUs && (!video || sync)) return time
                if (!extractor.advance()) break
            }
        }
        return null
    }

    /** Copies [track]'s samples from [baseUs] up to [endUs] into the muxer. */
    private fun copyTrack(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        track: Int,
        muxerTrack: Int,
        baseUs: Long,
        endUs: Long,
    ) {
        val format = extractor.getTrackFormat(track)
        val buffer = ByteBuffer.allocateDirect(bufferSize(format))
        val info = MediaCodec.BufferInfo()
        val video = isVideo(extractor, track)
        var started = false
        selectOnly(extractor, track)
        extractor.seekTo(baseUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        while (extractor.sampleTime >= 0) {
            val time = extractor.sampleTime
            if (time >= endUs) return
            val sync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
            // Before the cut origin, or a video sample no decoder can start
            // from: skip it rather than write a broken stream.
            if (time < baseUs || (video && !started && !sync)) {
                if (!extractor.advance()) return
                continue
            }
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) return
            info.set(
                0,
                size,
                time - baseUs,
                if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0,
            )
            muxer.writeSampleData(muxerTrack, buffer, info)
            started = true
            if (!extractor.advance()) return
        }
    }

    /** Selects exactly [track], so sample reads and seeks are unambiguous. */
    private fun selectOnly(
        extractor: MediaExtractor,
        track: Int,
    ) {
        for (index in 0 until extractor.trackCount) {
            if (index == track) extractor.selectTrack(index) else extractor.unselectTrack(index)
        }
    }

    private fun isVideo(
        extractor: MediaExtractor,
        track: Int,
    ): Boolean {
        val mime = extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME)
        return mime?.startsWith(VIDEO_PREFIX) == true
    }

    private fun bufferSize(format: MediaFormat): Int =
        if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(MIN_BUFFER_BYTES)
        } else {
            MIN_BUFFER_BYTES
        }

    /** The source's own display rotation, 0/90/180/270. */
    private fun sourceRotation(
        context: Context,
        source: Uri,
    ): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, source)
            retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull()
                ?: 0
        } catch (_: RuntimeException) {
            0
        } finally {
            retriever.release()
        }
    }

    private const val VIDEO_PREFIX = "video/"
    private const val AUDIO_PREFIX = "audio/"
    private const val QUARTER_TURN = 90
    private const val FULL_TURN = 360
    private const val MICROS_PER_MILLI = 1000L
    private const val MIN_BUFFER_BYTES = 1024 * 1024
}
