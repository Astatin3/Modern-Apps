package dev.astatin3.ma.camera.domain

import java.io.ByteArrayOutputStream

/**
 * Builds and injects a standard GPano XMP packet so stitched panoramas/spheres
 * are recognised as 360/panoramic by compliant viewers (Google Photos, VR
 * viewers, etc.). Uses only the JPEG APP1 segment — no extra dependency.
 */
object PanoXmp {

    private const val XMP_NAMESPACE = "http://ns.adobe.com/xap/1.0/\u0000"

    // JPEG segment markers/fields (APP1 XMP injection).
    private const val JPEG_MARKER_PREFIX = 0xFF
    private const val JPEG_SOI_SECOND = 0xD8
    private const val JPEG_APP1 = 0xE1
    private const val JPEG_APP0 = 0xE0
    private const val JPEG_SEGMENT_MAX = 0xFFFF
    private const val JPEG_BYTE_MASK = 0xFF
    private const val LENGTH_FIELD_BYTES = 2
    private const val HIGH_BYTE_SHIFT = 8

    /** Emit a standard XMP packet carrying the GPano fields for [info]. */
    fun buildGPanoXmp(info: PanoInfo): String = buildString {
        append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>")
        append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">")
        append("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">")
        append("<rdf:Description rdf:about=\"\" ")
        append("xmlns:GPano=\"http://ns.google.com/photos/1.0/panorama/\" ")
        append("GPano:UsePanoramaViewer=\"True\" ")
        append("GPano:ProjectionType=\"${info.projectionType}\" ")
        append("GPano:FullPanoWidthPixels=\"${info.fullWidth}\" ")
        append("GPano:FullPanoHeightPixels=\"${info.fullHeight}\" ")
        append("GPano:CroppedAreaImageWidthPixels=\"${info.croppedWidth}\" ")
        append("GPano:CroppedAreaImageHeightPixels=\"${info.croppedHeight}\" ")
        append("GPano:CroppedAreaLeftPixels=\"${info.croppedLeft}\" ")
        append("GPano:CroppedAreaTopPixels=\"${info.croppedTop}\"/>")
        append("</rdf:RDF>")
        append("</x:xmpmeta>")
        append("<?xpacket end=\"w\"?>")
    }

    /**
     * Insert an APP1 (0xFFE1) XMP segment after the JPEG's leading metadata
     * segments — past any APP0/JFIF and past the camera's Exif APP1 — which is
     * where every real motion photo carries it and where AndroidX
     * `ExifInterface` looks for `TAG_XMP` (it reads the XMP APP1 that follows
     * the Exif block, so an XMP segment placed before Exif is invisible to it).
     * An existing XMP APP1 is replaced rather than duplicated.
     * Payload = namespace signature + XMP bytes; length is a 2-byte big-endian
     * value covering the length field + payload (must fit in 65533 bytes, which
     * these few fields always do).
     */
    fun injectXmp(jpeg: ByteArray, xmp: String): ByteArray {
        // Not a JPEG (no SOI) — return unchanged rather than corrupting it.
        if (jpeg.size < 2 || jpeg[0] != JPEG_MARKER_PREFIX.toByte() || jpeg[1] != JPEG_SOI_SECOND.toByte()) return jpeg

        val nsBytes = XMP_NAMESPACE.toByteArray(Charsets.UTF_8)
        val xmpBytes = xmp.toByteArray(Charsets.UTF_8)
        val payloadLen = nsBytes.size + xmpBytes.size
        val segmentLen = payloadLen + 2 // includes the 2-byte length field itself
        if (segmentLen > JPEG_SEGMENT_MAX) return jpeg

        // SOI, then the leading metadata segments with the XMP placed after
        // the Exif block (or after JFIF/at SOI when there is no Exif). A stale
        // XMP segment is dropped instead of duplicated.
        val out = ByteArrayOutputStream(jpeg.size + segmentLen + LENGTH_FIELD_BYTES)
        out.write(JPEG_MARKER_PREFIX)
        out.write(JPEG_SOI_SECOND)
        var cursor = 2
        var inserted = false
        while (cursor + 4 <= jpeg.size && jpeg[cursor] == JPEG_MARKER_PREFIX.toByte()) {
            val marker = jpeg[cursor + 1].toInt() and JPEG_BYTE_MASK
            if (marker != JPEG_APP0 && marker != JPEG_APP1) break
            val len = ((jpeg[cursor + 2].toInt() and JPEG_BYTE_MASK) shl HIGH_BYTE_SHIFT) or
                (jpeg[cursor + 3].toInt() and JPEG_BYTE_MASK)
            if (len < 2 || cursor + 2 + len > jpeg.size) break
            val segmentEnd = cursor + 2 + len
            val payloadStart = cursor + 4
            if (marker == JPEG_APP1 && payloadStartsWith(jpeg, payloadStart, len - 2, XMP_NAMESPACE)) {
                cursor = segmentEnd
                continue
            }
            out.write(jpeg, cursor, segmentEnd - cursor)
            cursor = segmentEnd
            val isExif = marker == JPEG_APP1 && payloadStartsWith(jpeg, payloadStart, len - 2, "Exif\u0000\u0000")
            if (isExif) {
                writeXmpSegment(out, nsBytes, xmpBytes, segmentLen)
                inserted = true
                break
            }
        }
        if (!inserted) writeXmpSegment(out, nsBytes, xmpBytes, segmentLen)
        out.write(jpeg, cursor, jpeg.size - cursor)
        return out.toByteArray()
    }

    private fun writeXmpSegment(
        out: ByteArrayOutputStream,
        nsBytes: ByteArray,
        xmpBytes: ByteArray,
        segmentLen: Int,
    ) {
        out.write(JPEG_MARKER_PREFIX)
        out.write(JPEG_APP1)
        out.write((segmentLen shr HIGH_BYTE_SHIFT) and JPEG_BYTE_MASK)
        out.write(segmentLen and JPEG_BYTE_MASK)
        out.write(nsBytes)
        out.write(xmpBytes)
    }

    private fun payloadStartsWith(jpeg: ByteArray, offset: Int, length: Int, prefix: String): Boolean {
        val bytes = prefix.toByteArray(Charsets.UTF_8)
        if (length < bytes.size || offset + bytes.size > jpeg.size) return false
        for (i in bytes.indices) if (jpeg[offset + i] != bytes[i]) return false
        return true
    }
}
