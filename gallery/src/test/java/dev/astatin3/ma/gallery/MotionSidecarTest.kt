package dev.astatin3.ma.gallery

import dev.astatin3.ma.gallery.domain.MotionSidecar
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Pins motion sidecar parsing and key-preserving rewrites. */
class MotionSidecarTest {
    private val text =
        """
        {
          "format": "mgal.motion",
          "version": 1,
          "coverMs": 1240,
          "still": "motionphoto123.jpg",
          "capturedAt": "2026-12-13T18:04:00Z",
          "clip": { "durationMs": 3000, "width": 640, "height": 480 },
          "source": "camera"
        }
        """.trimIndent()

    @Test
    fun `reads the known fields`() {
        val sidecar = assertNotNull(MotionSidecar.parse(text))
        assertEquals("motionphoto123.jpg", sidecar.still)
        assertEquals(1240L, sidecar.coverMs)
        assertEquals("2026-12-13T18:04:00Z", sidecar.capturedAt)
    }

    @Test
    fun `rewriting cover preserves unknown keys verbatim`() {
        val rewritten = assertNotNull(MotionSidecar.parse(text)).withCover(500L)
        val parsed = assertNotNull(MotionSidecar.parse(rewritten))
        assertEquals(500L, parsed.coverMs)
        assertEquals("camera", parsed.raw["source"]?.jsonPrimitive?.content)
        assertEquals(
            "3000",
            parsed.raw["clip"]
                ?.jsonObject
                ?.get("durationMs")
                ?.jsonPrimitive
                ?.content,
        )
        assertEquals("motionphoto123.jpg", parsed.raw["still"]?.jsonPrimitive?.content)
    }

    @Test
    fun `rejects other formats, newer versions and malformed input`() {
        assertNull(MotionSidecar.parse("""{"format":"mgal.burst","version":1,"cover":2}"""))
        assertNull(MotionSidecar.parse("""{"format":"mgal.motion","version":2}"""))
        assertNull(MotionSidecar.parse("""{"version":1,"coverMs":5}"""))
        assertNull(MotionSidecar.parse("not json"))
        assertNull(MotionSidecar.parse("[]"))
    }
}
