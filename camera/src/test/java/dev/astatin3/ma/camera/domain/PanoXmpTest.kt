package dev.astatin3.ma.camera.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pure-JVM tests for [PanoXmp]: GPano packet content and APP1 injection. */
class PanoXmpTest {

    private fun info() = PanoInfo(
        projectionType = "equirectangular",
        fullWidth = 8000,
        fullHeight = 4000,
        croppedWidth = 8000,
        croppedHeight = 4000,
        croppedLeft = 0,
        croppedTop = 0,
    )

    @Test fun packetCarriesAllFields() {
        val xmp = PanoXmp.buildGPanoXmp(info())
        assertTrue(xmp.contains("GPano:ProjectionType=\"equirectangular\""), xmp)
        assertTrue(xmp.contains("GPano:FullPanoWidthPixels=\"8000\""), xmp)
        assertTrue(xmp.contains("GPano:FullPanoHeightPixels=\"4000\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaImageWidthPixels=\"8000\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaImageHeightPixels=\"4000\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaLeftPixels=\"0\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaTopPixels=\"0\""), xmp)
        assertTrue(xmp.contains("GPano:UsePanoramaViewer=\"True\""), xmp)
        assertTrue(xmp.startsWith("<?xpacket begin="), xmp)
        assertTrue(xmp.endsWith("<?xpacket end=\"w\"?>"), xmp)
    }

    @Test fun packetReflectsCrop() {
        val cropped = info().copy(croppedLeft = 100, croppedTop = 50, croppedWidth = 4000)
        val xmp = PanoXmp.buildGPanoXmp(cropped)
        assertTrue(xmp.contains("GPano:CroppedAreaLeftPixels=\"100\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaTopPixels=\"50\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaImageWidthPixels=\"4000\""), xmp)
        // Full dimensions stay untouched.
        assertTrue(xmp.contains("GPano:FullPanoWidthPixels=\"8000\""), xmp)
    }

    @Test fun spherePacketDescribesFullEquirectWithCropWindow() {
        // Partial-coverage sphere: the JPEG is a crop window inside the full
        // 360x180 equirect (2:1). Google Photos renders the sphere from the
        // full dimensions + crop offsets, so all six must agree with reality.
        val partial = PanoInfo(
            projectionType = "equirectangular",
            fullWidth = 6000,
            fullHeight = 3000,
            croppedWidth = 5000,
            croppedHeight = 2400,
            croppedLeft = 500,
            croppedTop = 300,
        )
        assertEquals(partial.fullWidth, 2 * partial.fullHeight, "equirect full pano must be 2:1")
        val xmp = PanoXmp.buildGPanoXmp(partial)
        assertTrue(xmp.contains("GPano:ProjectionType=\"equirectangular\""), xmp)
        assertTrue(xmp.contains("GPano:FullPanoWidthPixels=\"6000\""), xmp)
        assertTrue(xmp.contains("GPano:FullPanoHeightPixels=\"3000\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaImageWidthPixels=\"5000\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaImageHeightPixels=\"2400\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaLeftPixels=\"500\""), xmp)
        assertTrue(xmp.contains("GPano:CroppedAreaTopPixels=\"300\""), xmp)
    }

    @Test fun injectAfterSoi() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x11, 0x22, 0x33)
        val out = PanoXmp.injectXmp(jpeg, "<x/>")
        // SOI preserved, APP1 marker next, original tail intact.
        assertEquals(0xFF.toByte(), out[0])
        assertEquals(0xD8.toByte(), out[1])
        assertEquals(0xFF.toByte(), out[2])
        assertEquals(0xE1.toByte(), out[3])
        assertEquals(0x11.toByte(), out[out.size - 3])
        assertEquals(0x22.toByte(), out[out.size - 2])
        assertEquals(0x33.toByte(), out[out.size - 1])
        // Payload round-trips: namespace + xmp present.
        val text = out.toString(Charsets.ISO_8859_1)
        assertTrue(text.contains("http://ns.adobe.com/xap/1.0/"), text)
        assertTrue(text.contains("<x/>"), text)
    }

    @Test fun injectLengthFieldCoversPayload() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00)
        val xmp = "Z".repeat(100)
        val out = PanoXmp.injectXmp(jpeg, xmp)
        val nsLen = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.UTF_8).size
        val expected = nsLen + 100 + 2
        val actual = ((out[4].toInt() and 0xFF) shl 8) or (out[5].toInt() and 0xFF)
        assertEquals(expected, actual)
    }

    /** Builds `SOI + segment(marker, payload) + tail` for placement tests. */
    private fun segment(
        marker: Int,
        payload: ByteArray,
    ): ByteArray {
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (len shr 8).toByte(), len.toByte()) + payload
    }

    private fun withSegments(vararg segments: ByteArray): ByteArray {
        val body = segments.fold(ByteArray(0)) { acc, seg -> acc + seg }
        val tail = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02)
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + body + tail
    }

    @Test fun injectFollowsTheExifSegment() {
        val jfif = segment(0xE0, "JFIF\u0000".toByteArray())
        val exif = segment(0xE1, "Exif\u0000\u0000MM".toByteArray(Charsets.ISO_8859_1))
        val jpeg = withSegments(jfif, exif)
        val out = PanoXmp.injectXmp(jpeg, "<x/>")
        val text = out.toString(Charsets.ISO_8859_1)
        val exifAt = text.indexOf("Exif\u0000\u0000MM")
        val xmpAt = text.indexOf("http://ns.adobe.com/xap/1.0/")
        assertTrue(exifAt >= 0, "Exif segment must survive")
        assertTrue(xmpAt > exifAt, "XMP must follow Exif: exif=$exifAt xmp=$xmpAt")
        assertTrue(text.contains("JFIF"), "JFIF must survive")
        assertTrue(text.endsWith("\u00FF\u00DA\u0000\u0002"), "tail must be preserved")
    }

    @Test fun injectReplacesAnExistingXmpSegment() {
        val stale = segment(0xE1, ("http://ns.adobe.com/xap/1.0/\u0000<old/>").toByteArray(Charsets.ISO_8859_1))
        val jpeg = withSegments(stale)
        val out = PanoXmp.injectXmp(jpeg, "<new/>")
        val text = out.toString(Charsets.ISO_8859_1)
        assertTrue(text.indexOf("<old/>") < 0, "stale XMP must be dropped")
        assertEquals(1, text.split("http://ns.adobe.com/xap/1.0/").size - 1, "exactly one XMP segment")
    }

    @Test fun nonJpegReturnedUnchanged() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        assertTrue(PanoXmp.injectXmp(png, "<x/>").contentEquals(png))
        assertTrue(PanoXmp.injectXmp(ByteArray(0), "<x/>").contentEquals(ByteArray(0)))
        assertTrue(PanoXmp.injectXmp(byteArrayOf(0xFF.toByte()), "<x/>").size == 1)
    }
}
