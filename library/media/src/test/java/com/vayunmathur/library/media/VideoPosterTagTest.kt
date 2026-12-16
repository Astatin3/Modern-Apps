package com.vayunmathur.library.media

import java.io.File
import java.io.RandomAccessFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoPosterTagTest {

    private val jpeg = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
        0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01,
        0xFF.toByte(), 0xD9.toByte(),
    )

    private fun tempVideo(): File =
        File.createTempFile("video-poster-tag", ".mp4").apply { writeBytes(MOVIE_PREFIX) }

    private fun File.withCleanup(block: (File) -> Unit) {
        try {
            block(this)
        } finally {
            delete()
        }
    }

    @Test
    fun `append then read returns the same poster`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            val poster = VideoPosterTag.read(file)
            assertEquals(jpeg.toList(), poster?.jpeg?.toList())
            assertTrue(poster?.rotationBaked == true)
            assertEquals(MOVIE_PREFIX.size + BOX_OVERHEAD + jpeg.size, file.length().toInt())
        }
    }

    @Test
    fun `the rotation baked flag round-trips both ways`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = false))
            assertFalse(VideoPosterTag.read(file)?.rotationBaked ?: true)
        }
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            assertTrue(VideoPosterTag.read(file)?.rotationBaked ?: false)
        }
    }

    @Test
    fun `the motion photo flag round-trips and stays off by default`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true, motionPhoto = true))
            val poster = VideoPosterTag.read(file)
            assertTrue(poster?.motionPhoto == true)
            // The rotation flag shares the byte and must survive alongside it.
            assertTrue(poster.rotationBaked)
        }
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            assertFalse(VideoPosterTag.read(file)?.motionPhoto ?: true)
        }
    }

    @Test
    fun `a file without a box has no poster`() {
        tempVideo().withCleanup { file ->
            assertNull(VideoPosterTag.read(file))
        }
        File.createTempFile("video-poster-empty", ".mp4").withCleanup { file ->
            assertNull(VideoPosterTag.read(file))
        }
    }

    @Test
    fun `a foreign usertype is not our tag`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek((MOVIE_PREFIX.size + UUID_OFFSET).toLong())
                raf.write(0x00)
            }
            assertNull(VideoPosterTag.read(file))
        }
    }

    @Test
    fun `a wrong box type is not our tag`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek((MOVIE_PREFIX.size + TYPE_OFFSET).toLong())
                raf.write(byteArrayOf(0x66, 0x72, 0x65, 0x65)) // 'free'
            }
            assertNull(VideoPosterTag.read(file))
        }
    }

    @Test
    fun `a truncated tail has no poster`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            RandomAccessFile(file, "rw").use { raf ->
                raf.setLength(raf.length() - TRUNCATED_TAIL_BYTES)
            }
            assertNull(VideoPosterTag.read(file))
        }
    }

    @Test
    fun `a truncated box header has no poster`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            RandomAccessFile(file, "rw").use { raf ->
                raf.setLength(MOVIE_PREFIX.size + BOX_OVERHEAD - 1L)
            }
            assertNull(VideoPosterTag.read(file))
        }
    }

    @Test
    fun `an absurd box length is rejected`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek(MOVIE_PREFIX.size.toLong())
                raf.write(byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
            }
            assertNull(VideoPosterTag.read(file))
        }
    }

    @Test
    fun `an absurd jpeg length is rejected`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek((MOVIE_PREFIX.size + JPEG_LENGTH_OFFSET).toLong())
                raf.write(byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
            }
            assertNull(VideoPosterTag.read(file))
        }
    }

    @Test
    fun `an oversized poster is rejected without touching the file`() {
        tempVideo().withCleanup { file ->
            val before = file.length()
            val oversized = ByteArray(VideoPosterTag.MAX_POSTER_BYTES + 1) { 0x11 }
            assertFalse(VideoPosterTag.append(file, oversized, rotationBaked = true))
            assertEquals(before, file.length())
            assertNull(VideoPosterTag.read(file))
        }
    }

    @Test
    fun `a key frame time round-trips in its own layout`() {
        tempVideo().withCleanup { file ->
            assertTrue(
                VideoPosterTag.append(
                    file,
                    jpeg,
                    rotationBaked = true,
                    motionPhoto = true,
                    keyFrameMs = KEY_FRAME_MS,
                ),
            )
            val poster = VideoPosterTag.read(file)!!
            assertEquals(jpeg.toList(), poster.jpeg.toList())
            assertEquals(KEY_FRAME_MS, poster.keyFrameMs)
            assertTrue(poster.rotationBaked)
            assertTrue(poster.motionPhoto)
            assertEquals(MOVIE_PREFIX.size + BOX_OVERHEAD_KEYFRAME + jpeg.size, file.length().toInt())
        }
    }

    @Test
    fun `a zero key frame time is a value, not an absent one`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true, keyFrameMs = 0L))
            assertEquals(0L, VideoPosterTag.read(file)?.keyFrameMs)
        }
    }

    @Test
    fun `a generation 1 box has no key frame time`() {
        tempVideo().withCleanup { file ->
            assertTrue(VideoPosterTag.append(file, jpeg, rotationBaked = true))
            assertNull(VideoPosterTag.read(file)?.keyFrameMs)
            assertEquals(MOVIE_PREFIX.size + BOX_OVERHEAD + jpeg.size, file.length().toInt())
        }
    }

    private companion object {
        /** Opaque movie bytes: the codec never parses anything before the box. */
        val MOVIE_PREFIX = byteArrayOf(
            0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70,
            0x69, 0x73, 0x6F, 0x6D, 0x00, 0x00, 0x02, 0x00,
            0x69, 0x73, 0x6F, 0x6D, 0x69, 0x73, 0x6F, 0x32,
        )

        const val BOX_OVERHEAD = 30
        const val BOX_OVERHEAD_KEYFRAME = BOX_OVERHEAD + 8
        const val KEY_FRAME_MS = 1_500L
        const val TYPE_OFFSET = 4
        const val UUID_OFFSET = 8
        const val JPEG_LENGTH_OFFSET = 26
        const val TRUNCATED_TAIL_BYTES = 5
    }
}
