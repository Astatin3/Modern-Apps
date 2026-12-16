package com.vayunmathur.library.media

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs

/**
 * A video's own thumbnail, stored inside the MP4 as a trailing ISO-BMFF `uuid` box.
 *
 * The box is appended after the movie's last top-level box, so players parse
 * the movie they already know and skip the unknown box. A reader that knows
 * this format gets a display-oriented JPEG without opening a decoder or a
 * thumbnail cache.
 *
 * Layout (integers are big-endian, as ISO-BMFF requires):
 * ```
 * u32  size        total box size, including this header
 * u32  type        'uuid' (0x75756964)
 * 16   usertype    BOX_UUID (generation 1) or BOX_UUID_KEYFRAME (generation 2)
 * u8   version     1 for generation 1, 2 for generation 2
 * u8   flags       bit 0: the JPEG is already display-oriented
 *                  bit 1: the clip is a Motion Photo payload
 * u32  jpegLength  payload length
 * i64  keyFrameMs  generation 2 only: the clip time the JPEG was taken from
 * ...  jpeg        JPEG bytes
 * ```
 * Generation 2 (the key-frame layout) is only written when a key-frame time is
 * known and carries its own usertype, so a reader of generation 1 ignores it
 * rather than misreading the JPEG; both generations are read here.
 *
 * The reader trusts only a box that ends exactly at EOF and whose declared
 * size matches the payload; a truncated write, a foreign trailer or garbage
 * reads as "no poster" and never throws. Appends are all-or-nothing: any
 * failure truncates the file back to its original length.
 *
 * Also owns the container-rotation decision shared by the frame decoder and
 * the camera's poster extractor: retrievers differ in whether they apply the
 * container rotation to the returned frame, and the aspect comparison here
 * tells them apart without a second convention.
 */
object VideoPosterTag {

    /** Largest poster stored in the box; writers downscale before appending. */
    const val MAX_POSTER_BYTES = 48 * 1024

    /**
     * A poster read from, or about to be written to, a video file.
     *
     * [motionPhoto] marks the clip as a Motion Photo payload: the camera writes
     * its still-less motion takes with this flag, and the gallery reads it back
     * to present the clip as a photo instead of a video.
     */
    data class Poster(
        val jpeg: ByteArray,
        val rotationBaked: Boolean,
        val motionPhoto: Boolean = false,
        val keyFrameMs: Long? = null,
    )

    private const val BOX_VERSION = 1
    private const val BOX_VERSION_KEYFRAME = 2
    private const val FLAG_ROTATION_BAKED = 0x01
    private const val FLAG_MOTION_PHOTO = 0x02
    private const val BOX_TYPE_UUID = 0x75756964 // 'uuid'
    private const val SIZE_FIELD_BYTES = 4
    private const val TYPE_FIELD_BYTES = 4
    private const val BOX_UUID_LENGTH = 16
    private const val BOX_HEADER_BYTES = SIZE_FIELD_BYTES + TYPE_FIELD_BYTES + BOX_UUID_LENGTH
    private const val PAYLOAD_HEADER_BYTES = 1 + 1 + 4
    private const val FIXED_BYTES = BOX_HEADER_BYTES + PAYLOAD_HEADER_BYTES
    private const val KEYFRAME_FIELD_BYTES = 8
    private const val FIXED_BYTES_KEYFRAME = FIXED_BYTES + KEYFRAME_FIELD_BYTES
    private const val MAX_BOX_BYTES = FIXED_BYTES_KEYFRAME + MAX_POSTER_BYTES
    private const val MIN_BOX_BYTES = FIXED_BYTES + 1
    private const val SHIFT_32 = 32
    private const val U32_MASK = 0xFFFFFFFFL

    private const val BOX_SIZE_OFFSET = 0
    private const val BOX_TYPE_OFFSET = BOX_SIZE_OFFSET + SIZE_FIELD_BYTES
    private const val BOX_UUID_OFFSET = BOX_TYPE_OFFSET + TYPE_FIELD_BYTES
    private const val BOX_FLAGS_OFFSET = BOX_HEADER_BYTES + 1
    private const val BOX_LENGTH_OFFSET = BOX_FLAGS_OFFSET + 1

    private const val BYTE_MASK = 0xFF
    private const val SHIFT_8 = 8
    private const val SHIFT_16 = 16
    private const val SHIFT_24 = 24
    private const val BYTE_OFFSET_2 = 2
    private const val BYTE_OFFSET_3 = 3
    private const val JPEG_MARKER_1 = 0xFF
    private const val JPEG_MARKER_2 = 0xD8
    private const val JPEG_MARKER_3 = 0xFF

    private const val FULL_TURN_DEGREES = 360
    private const val QUARTER_TURN_DEGREES = 90
    private const val THREE_QUARTER_TURN_DEGREES = 270

    /**
     * The format's usertype. ASCII "MAVPOSTERTAG" plus a format generation, so
     * a future box layout can ship under a different usertype.
     */
    private val BOX_UUID = byteArrayOf(
        0x4D, 0x41, 0x56, 0x50, 0x4F, 0x53, 0x54, 0x45,
        0x52, 0x54, 0x41, 0x47, 0x00, 0x00, 0x00, 0x01,
    )

    /**
     * Generation 2 usertype: same "MAVPOSTER" prefix with a "KEY" marker and a
     * generation-2 suffix, so the two layouts never alias.
     */
    private val BOX_UUID_KEYFRAME = byteArrayOf(
        0x4D, 0x41, 0x56, 0x50, 0x4F, 0x53, 0x54, 0x45,
        0x52, 0x4B, 0x45, 0x59, 0x00, 0x00, 0x00, 0x02,
    )

    /**
     * Reads the trailing poster from [file], or null when the file has none or
     * the tail is not a complete, well-formed box. Never throws.
     */
    fun read(file: File): Poster? = runCatching {
        if (!file.isFile) return@runCatching null
        RandomAccessFile(file, "r").use { raf ->
            readTrailing(raf.length()) { start, tail ->
                raf.seek(start)
                raf.readFully(tail)
            }
        }
    }.getOrNull()

    /**
     * Reads the trailing poster from an already-open [channel] (a content
     * resolver descriptor, a SAF document). Does not close the channel. Never
     * throws.
     */
    fun read(channel: FileChannel): Poster? = runCatching {
        readTrailing(channel.size()) { start, tail ->
            channel.position(start)
            val buffer = ByteBuffer.wrap(tail)
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) < 0) throw java.io.EOFException("Truncated video tail")
            }
        }
    }.getOrNull()

    /**
     * Appends [jpeg] to [file] as the file's poster. Returns false when the
     * JPEG is empty, over [MAX_POSTER_BYTES], the file cannot be opened, or
     * the write fails; on failure the file is truncated back to its original
     * length.
     */
    fun append(
        file: File,
        jpeg: ByteArray,
        rotationBaked: Boolean,
        motionPhoto: Boolean = false,
        keyFrameMs: Long? = null,
    ): Boolean {
        val box = boxBytes(jpeg, rotationBaked, motionPhoto, keyFrameMs) ?: return false
        if (!file.isFile) return false
        var originalLength = -1L
        return runCatching {
            RandomAccessFile(file, "rw").use { raf ->
                originalLength = raf.length()
                raf.seek(originalLength)
                raf.write(box)
                raf.fd.sync()
            }
            true
        }.getOrElse {
            truncateFile(file, originalLength)
            false
        }
    }

    /**
     * Appends [jpeg] through an already-open writable [channel] (a content
     * resolver descriptor, a SAF document). Does not close the channel. On
     * failure the channel is truncated back to its original length.
     */
    fun append(
        channel: FileChannel,
        jpeg: ByteArray,
        rotationBaked: Boolean,
        motionPhoto: Boolean = false,
        keyFrameMs: Long? = null,
    ): Boolean {
        val box = boxBytes(jpeg, rotationBaked, motionPhoto, keyFrameMs) ?: return false
        val originalLength = runCatching { channel.size() }.getOrElse { return false }
        return runCatching {
            channel.position(originalLength)
            val buffer = ByteBuffer.wrap(box)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
            true
        }.getOrElse {
            runCatching { channel.truncate(originalLength) }
            false
        }
    }

    /**
     * Whether a frame still needs the container rotation applied before it can
     * be shown (and baked into a poster).
     *
     * Retrievers differ: some return frames in the stored orientation, others
     * already apply the container rotation. For quarter turns the bitmap's
     * aspect tells them apart: compare it with the display aspect (the stored
     * dimensions swapped) and the stored aspect. A frame closer to the display
     * aspect was already rotated by the retriever. Zero-degree and half-turn
     * rotations do not swap dimensions, so a 180° frame cannot be told apart
     * by size; the platform retrievers this repo supports already apply that
     * rotation, so it is not applied again. Unknown dimensions fall back to
     * applying the rotation.
     */
    fun needsDisplayRotation(
        frameWidth: Int,
        frameHeight: Int,
        storedWidth: Int,
        storedHeight: Int,
        rotationDegrees: Int,
    ): Boolean {
        if (normalizeRotation(rotationDegrees) == 0) return false
        if (frameWidth <= 0 || frameHeight <= 0 || storedWidth <= 0 || storedHeight <= 0) return true
        if (!swapsDimensions(rotationDegrees)) return false
        val frameAspect = frameWidth.toFloat() / frameHeight
        val storedAspect = storedWidth.toFloat() / storedHeight
        val displayAspect = storedHeight.toFloat() / storedWidth
        return abs(frameAspect - displayAspect) > abs(frameAspect - storedAspect)
    }

    /** Clockwise rotation for a container rotation value, normalised to 0..359. */
    fun normalizeRotation(degrees: Int): Int =
        ((degrees % FULL_TURN_DEGREES) + FULL_TURN_DEGREES) % FULL_TURN_DEGREES

    /** True when a rotation swaps the stored width and height. */
    fun swapsDimensions(rotationDegrees: Int): Boolean {
        val normalized = normalizeRotation(rotationDegrees)
        return normalized == QUARTER_TURN_DEGREES || normalized == THREE_QUARTER_TURN_DEGREES
    }

    private inline fun readTrailing(size: Long, readAt: (Long, ByteArray) -> Unit): Poster? {
        if (size < MIN_BOX_BYTES) return null
        val window = minOf(size, MAX_BOX_BYTES.toLong()).toInt()
        val tail = ByteArray(window)
        readAt(size - window, tail)
        return parseTrailingBox(tail)
    }

    private fun parseTrailingBox(tail: ByteArray): Poster? {
        for (uuidStart in tail.size - BOX_UUID_LENGTH downTo BOX_UUID_OFFSET) {
            val keyFrameLayout = matchesBoxUuid(tail, uuidStart, BOX_UUID_KEYFRAME)
            if (!keyFrameLayout && !matchesBoxUuid(tail, uuidStart, BOX_UUID)) continue
            if (readU32(tail, uuidStart - TYPE_FIELD_BYTES) != BOX_TYPE_UUID) continue
            val boxStart = uuidStart - BOX_UUID_OFFSET
            val boxSize = readU32(tail, boxStart)
            val fixed = if (keyFrameLayout) FIXED_BYTES_KEYFRAME else FIXED_BYTES
            if (boxSize < fixed + 1 || boxSize > MAX_BOX_BYTES) continue
            if (boxStart + boxSize != tail.size) continue
            val payload = uuidStart + BOX_UUID_LENGTH
            val version = tail[payload].toInt() and BYTE_MASK
            val expectedVersion = if (keyFrameLayout) BOX_VERSION_KEYFRAME else BOX_VERSION
            if (version != expectedVersion) continue
            val flags = tail[payload + 1].toInt() and BYTE_MASK
            val jpegLength = readU32(tail, payload + 2)
            if (jpegLength <= 0 || jpegLength > MAX_POSTER_BYTES) continue
            if (fixed + jpegLength != boxSize) continue
            val keyFrameMs =
                if (keyFrameLayout) {
                    readU64(tail, payload + PAYLOAD_HEADER_BYTES)
                } else {
                    null
                }
            val jpegStart =
                payload + PAYLOAD_HEADER_BYTES +
                    if (keyFrameLayout) KEYFRAME_FIELD_BYTES else 0
            if (!isJpeg(tail, jpegStart)) continue
            return Poster(
                jpeg = tail.copyOfRange(jpegStart, jpegStart + jpegLength),
                rotationBaked = flags and FLAG_ROTATION_BAKED != 0,
                motionPhoto = flags and FLAG_MOTION_PHOTO != 0,
                keyFrameMs = keyFrameMs,
            )
        }
        return null
    }

    private fun boxBytes(
        jpeg: ByteArray,
        rotationBaked: Boolean,
        motionPhoto: Boolean,
        keyFrameMs: Long?,
    ): ByteArray? {
        if (jpeg.isEmpty() || jpeg.size > MAX_POSTER_BYTES) return null
        val keyFrameLayout = keyFrameMs != null
        val fixed = if (keyFrameLayout) FIXED_BYTES_KEYFRAME else FIXED_BYTES
        val box = ByteArray(fixed + jpeg.size)
        writeU32(box, BOX_SIZE_OFFSET, box.size)
        writeU32(box, BOX_TYPE_OFFSET, BOX_TYPE_UUID)
        (if (keyFrameLayout) BOX_UUID_KEYFRAME else BOX_UUID).copyInto(box, BOX_UUID_OFFSET)
        box[BOX_HEADER_BYTES] = (if (keyFrameLayout) BOX_VERSION_KEYFRAME else BOX_VERSION).toByte()
        box[BOX_FLAGS_OFFSET] = (
            (if (rotationBaked) FLAG_ROTATION_BAKED else 0) or
                (if (motionPhoto) FLAG_MOTION_PHOTO else 0)
            ).toByte()
        writeU32(box, BOX_LENGTH_OFFSET, jpeg.size)
        if (keyFrameMs != null) writeU64(box, FIXED_BYTES, keyFrameMs)
        jpeg.copyInto(box, fixed)
        return box
    }

    private fun matchesBoxUuid(
        bytes: ByteArray,
        offset: Int,
        uuid: ByteArray,
    ): Boolean {
        for (i in uuid.indices) {
            if (bytes[offset + i] != uuid[i]) return false
        }
        return true
    }

    private fun isJpeg(bytes: ByteArray, offset: Int): Boolean =
        bytes.size - offset > BYTE_OFFSET_2 &&
            (bytes[offset].toInt() and BYTE_MASK) == JPEG_MARKER_1 &&
            (bytes[offset + 1].toInt() and BYTE_MASK) == JPEG_MARKER_2 &&
            (bytes[offset + BYTE_OFFSET_2].toInt() and BYTE_MASK) == JPEG_MARKER_3

    private fun readU32(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and BYTE_MASK) shl SHIFT_24) or
            ((bytes[offset + 1].toInt() and BYTE_MASK) shl SHIFT_16) or
            ((bytes[offset + BYTE_OFFSET_2].toInt() and BYTE_MASK) shl SHIFT_8) or
            (bytes[offset + BYTE_OFFSET_3].toInt() and BYTE_MASK)

    private fun writeU32(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr SHIFT_24).toByte()
        bytes[offset + 1] = (value ushr SHIFT_16).toByte()
        bytes[offset + BYTE_OFFSET_2] = (value ushr SHIFT_8).toByte()
        bytes[offset + BYTE_OFFSET_3] = value.toByte()
    }

    private fun readU64(bytes: ByteArray, offset: Int): Long =
        (readU32(bytes, offset).toLong() shl SHIFT_32) or
            (readU32(bytes, offset + SIZE_FIELD_BYTES).toLong() and U32_MASK)

    private fun writeU64(bytes: ByteArray, offset: Int, value: Long) {
        writeU32(bytes, offset, (value ushr SHIFT_32).toInt())
        writeU32(bytes, offset + SIZE_FIELD_BYTES, value.toInt())
    }

    private fun truncateFile(file: File, originalLength: Long) {
        if (originalLength < 0) return
        runCatching {
            RandomAccessFile(file, "rw").use { it.setLength(originalLength) }
        }
    }
}
