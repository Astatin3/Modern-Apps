package dev.astatin3.ma.gallery

import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.coverMs
import dev.astatin3.ma.gallery.domain.coverSidecarName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Pins the sidecar > database > item > zero cover priority and clamping. */
class CoverPolicyTest {
    private fun item(
        durationMs: Long?,
        coverMs: Long?,
    ): GalleryItem =
        GalleryItem(
            id = "1",
            folderPath = "DCIM/Camera",
            name = "motion.mp4",
            kind = Kind.MOTION,
            sizeBytes = 1L,
            dateTakenMs = 1L,
            durationMs = durationMs,
            coverMs = coverMs,
            frameCount = null,
        )

    @Test
    fun `sidecar wins over database and item`() {
        assertEquals(700L, coverMs(item(3_000L, 100L), sidecarCover = 700L, dbCover = 400L))
    }

    @Test
    fun `database wins over item`() {
        assertEquals(400L, coverMs(item(3_000L, 100L), sidecarCover = null, dbCover = 400L))
    }

    @Test
    fun `item wins over the default`() {
        assertEquals(100L, coverMs(item(3_000L, 100L), sidecarCover = null, dbCover = null))
    }

    @Test
    fun `no source defaults to zero`() {
        assertEquals(0L, coverMs(item(3_000L, null), sidecarCover = null, dbCover = null))
    }

    @Test
    fun `cover is clamped into the clip`() {
        assertEquals(3_000L, coverMs(item(3_000L, null), sidecarCover = 9_000L, dbCover = null))
        assertEquals(0L, coverMs(item(3_000L, null), sidecarCover = -5L, dbCover = null))
    }

    @Test
    fun `unknown duration keeps the choice`() {
        assertEquals(100L, coverMs(item(null, 100L), sidecarCover = null, dbCover = null))
        assertEquals(1_240L, coverMs(item(null, null), sidecarCover = 1_240L, dbCover = 400L))
        assertEquals(0L, coverMs(item(null, null), sidecarCover = -5L, dbCover = null))
    }

    @Test
    fun `motion cover sidecar is the clip base name`() {
        assertEquals("motion.json", coverSidecarName(item(3_000L, 100L)))
    }

    @Test
    fun `burst cover sidecar is meta json for a folder burst`() {
        val burst =
            item(3_000L, null)
                .copy(kind = Kind.BURST, frameCount = 4, id = "content://tree/burst")
        assertEquals("meta.json", coverSidecarName(burst))
    }

    @Test
    fun `media store burst keeps its cover in the app`() {
        val burst =
            item(3_000L, null)
                .copy(kind = Kind.BURST, frameCount = 4, id = "burst:DCIM/Camera")
        assertNull(coverSidecarName(burst))
    }

    @Test
    fun `classic still keeps its cover in the app`() {
        assertNull(coverSidecarName(item(3_000L, null).copy(kind = Kind.STILL)))
    }
}
