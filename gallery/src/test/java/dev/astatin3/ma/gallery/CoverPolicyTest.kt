package dev.astatin3.ma.gallery

import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.coverMs
import kotlin.test.Test
import kotlin.test.assertEquals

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
    fun `unknown duration clamps to zero`() {
        assertEquals(0L, coverMs(item(null, 100L), sidecarCover = null, dbCover = null))
    }
}
