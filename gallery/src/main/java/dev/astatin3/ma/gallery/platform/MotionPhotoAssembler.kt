package dev.astatin3.ma.gallery.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Assembles a classic XMP motion photo from a freshly encoded still JPEG and
 * the motion clip.
 *
 * The layout is the camera's MicroVideo one: the still JPEG followed by the MP4
 * trailer, with an XMP APP1 packet declaring the trailer. `MicroVideoOffset` is
 * the trailer length counted back from the end of the file, so the clip starts
 * at `fileLength - offset` (see [dev.astatin3.ma.gallery.domain.clipStart]).
 *
 * A `Bitmap`-encoded JPEG carries no Exif block, so [assemble] puts the packet
 * straight after the SOI marker, where AndroidX `ExifInterface` finds
 * `TAG_XMP`. The `Container:Directory`'s primary-image `Item:Length` covers
 * every byte before the trailer — the JPEG plus that packet.
 */
object MotionPhotoAssembler {
    /**
     * Returns [stillJpeg] with a GCamera XMP packet after SOI and [clip]
     * appended verbatim, or [stillJpeg] unchanged when there is no clip to
     * append (the non-motion path).
     *
     * [presentationTimestampUs] is the time of the frame [stillJpeg] shows; a
     * negative value means unknown, matching the camera's `-1` convention.
     */
    suspend fun assemble(
        stillJpeg: ByteArray,
        clip: ByteArray,
        presentationTimestampUs: Long,
    ): ByteArray =
        withContext(Dispatchers.Default) {
            if (clip.isEmpty()) return@withContext stillJpeg
            require(isJpeg(stillJpeg)) { "motion photo still must be a JPEG" }
            val segment = app1Segment(settleXmp(stillJpeg.size, clip.size, presentationTimestampUs))
            val out = ByteArrayOutputStream(stillJpeg.size + segment.size + clip.size)
            out.write(stillJpeg, 0, SOI.size)
            out.write(segment)
            out.write(stillJpeg, SOI.size, stillJpeg.size - SOI.size)
            out.write(clip)
            out.toByteArray()
        }

    /**
     * Repeats [buildXmp] until the declared primary-image length matches the
     * packet it produces: the packet is part of that length, and the length's
     * digit count is part of the packet's size. Monotonic, so it stabilises
     * within a few passes.
     */
    private fun settleXmp(
        stillLength: Int,
        clipLength: Int,
        presentationTimestampUs: Long,
    ): String {
        var primaryLength = stillLength
        while (true) {
            val xmp = buildXmp(primaryLength, clipLength, presentationTimestampUs)
            val next = stillLength + app1Segment(xmp).size
            if (next == primaryLength) return xmp
            primaryLength = next
        }
    }

    private fun buildXmp(
        primaryLength: Int,
        clipLength: Int,
        presentationTimestampUs: Long,
    ): String =
        buildString {
            append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>")
            append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">")
            append("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">")
            append("<rdf:Description rdf:about=\"\" ")
            append("xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\" ")
            append("xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" ")
            append("xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\" ")
            append("GCamera:MotionPhoto=\"1\" ")
            append("GCamera:MotionPhotoVersion=\"1\" ")
            append("GCamera:MotionPhotoPresentationTimestampUs=\"$presentationTimestampUs\" ")
            append("GCamera:MicroVideo=\"1\" ")
            append("GCamera:MicroVideoVersion=\"1\" ")
            append("GCamera:MicroVideoOffset=\"$clipLength\" ")
            append("GCamera:MicroVideoPresentationTimestampUs=\"$presentationTimestampUs\">")
            append("<Container:Directory>")
            append("<rdf:Seq>")
            append("<rdf:li rdf:parseType=\"Resource\">")
            append(
                "<Container:Item Item:Mime=\"image/jpeg\" Item:Length=\"$primaryLength\" " +
                    "Item:Semantic=\"Primary\"/>",
            )
            append("</rdf:li>")
            append("<rdf:li rdf:parseType=\"Resource\">")
            append(
                "<Container:Item Item:Mime=\"video/mp4\" Item:Length=\"$clipLength\" " +
                    "Item:Semantic=\"Motion\"/>",
            )
            append("</rdf:li>")
            append("</rdf:Seq>")
            append("</Container:Directory>")
            append("</rdf:Description>")
            append("</rdf:RDF>")
            append("</x:xmpmeta>")
            append("<?xpacket end=\"w\"?>")
        }

    /** APP1 segment: marker, big-endian length incl. itself, namespace, packet. */
    private fun app1Segment(xmp: String): ByteArray {
        val payload = XMP_NAMESPACE.toByteArray(Charsets.UTF_8) + xmp.toByteArray(Charsets.UTF_8)
        val length = payload.size + LENGTH_FIELD_BYTES
        require(length <= MAX_SEGMENT_LENGTH) { "XMP packet does not fit in one APP1 segment" }
        return ByteArray(MARKER_BYTES + length).also { segment ->
            segment[0] = MARKER_PREFIX
            segment[1] = APP1_MARKER
            segment[2] = (length shr BYTE_BITS).toByte()
            segment[3] = length.toByte()
            payload.copyInto(segment, MARKER_BYTES + LENGTH_FIELD_BYTES)
        }
    }

    private fun isJpeg(bytes: ByteArray): Boolean = bytes.size >= SOI.size && bytes[0] == SOI[0] && bytes[1] == SOI[1]

    private val MARKER_PREFIX = 0xFF.toByte()
    private val APP1_MARKER = 0xE1.toByte()
    private val SOI = byteArrayOf(0xFF.toByte(), 0xD8.toByte())

    private const val MARKER_BYTES = 2
    private const val LENGTH_FIELD_BYTES = 2
    private const val BYTE_BITS = 8
    private const val MAX_SEGMENT_LENGTH = 0xFFFF
    private const val XMP_NAMESPACE = "http://ns.adobe.com/xap/1.0/\u0000"
}
