package dev.astatin3.ma.gallery

import dev.astatin3.ma.gallery.domain.clipStart
import dev.astatin3.ma.gallery.platform.MotionPhotoAssembler
import dev.astatin3.ma.gallery.platform.motionPhotoClipOffset
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the classic XMP motion-photo container [MotionPhotoAssembler] writes:
 * the GCamera trailer offset and Container lengths in the packet, and a
 * round-trip through the gallery's own XMP parser ([motionPhotoClipOffset])
 * plus [clipStart] that slices exactly the appended clip back out.
 */
class MotionPhotoAssemblerTest {
    @Test
    fun `xmp declares the trailer and both container lengths`() =
        runBlocking {
            val out = MotionPhotoAssembler.assemble(STILL, CLIP, PRESENTATION_TIMESTAMP_US)
            val text = out.toString(Charsets.ISO_8859_1)
            val trailerStart = out.size - CLIP.size

            assertTrue(text.contains("GCamera:MicroVideo=\"1\""), "packet must declare a MicroVideo")
            assertTrue(text.contains("GCamera:MicroVideoOffset=\"${CLIP.size}\""), text)
            assertTrue(
                text.contains("GCamera:MicroVideoPresentationTimestampUs=\"$PRESENTATION_TIMESTAMP_US\""),
                text,
            )
            assertTrue(text.contains("Item:Mime=\"image/jpeg\" Item:Length=\"$trailerStart\""), text)
            assertTrue(text.contains("Item:Mime=\"video/mp4\" Item:Length=\"${CLIP.size}\""), text)
            // Packet rides in the APP1 segment right after SOI: marker, the
            // 2-byte segment length, then the XMP namespace signature.
            assertEquals(0xFF, out[0].toInt() and 0xFF)
            assertEquals(0xD8, out[1].toInt() and 0xFF)
            assertEquals(0xFF, out[2].toInt() and 0xFF)
            assertEquals(0xE1, out[3].toInt() and 0xFF)
            val segmentLength = ((out[4].toInt() and 0xFF) shl 8) or (out[5].toInt() and 0xFF)
            val namespace = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.UTF_8)
            assertContentEquals(namespace, out.copyOfRange(APP1_HEADER_BYTES, APP1_HEADER_BYTES + namespace.size))
            // The length field covers exactly the namespace plus the packet,
            // whose xpacket terminator ends the segment.
            val segmentEnd = APP1_MARKER_BYTES + segmentLength
            assertContentEquals("?>".toByteArray(Charsets.UTF_8), out.copyOfRange(segmentEnd - 2, segmentEnd))
        }

    @Test
    fun `trailer round-trips through the gallery offset parser`() =
        runBlocking {
            val out = MotionPhotoAssembler.assemble(STILL, CLIP, PRESENTATION_TIMESTAMP_US)
            val declared = motionPhotoClipOffset(out.toString(Charsets.ISO_8859_1))
            assertEquals(CLIP.size.toLong(), declared)
            val start = clipStart(out.size.toLong(), declared!!)!!
            assertEquals(out.size - CLIP.size, start.toInt())
            assertContentEquals(CLIP, out.copyOfRange(start.toInt(), out.size))
        }

    @Test
    fun `empty clip leaves the still untouched`() =
        runBlocking {
            assertContentEquals(STILL, MotionPhotoAssembler.assemble(STILL, ByteArray(0), -1L))
        }

    private companion object {
        const val PRESENTATION_TIMESTAMP_US = 1_234_567L
        const val APP1_HEADER_BYTES = 6
        const val APP1_MARKER_BYTES = 4

        val STILL =
            byteArrayOf(0xFF.toByte(), 0xD8.toByte()) +
                ByteArray(40) { (it + 1).toByte() } +
                byteArrayOf(0xFF.toByte(), 0xD9.toByte())

        val CLIP = ByteArray(25) { (it * 3 + 7).toByte() }
    }
}
