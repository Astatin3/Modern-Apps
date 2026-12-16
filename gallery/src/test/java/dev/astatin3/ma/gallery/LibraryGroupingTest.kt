package dev.astatin3.ma.gallery

import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Grouping
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.sections
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pins day/month/year timeline sectioning with a fixed zone offset. */
class LibraryGroupingTest {
    private val offsetSeconds = 2 * 60 * 60

    private fun at(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ): Long =
        OffsetDateTime
            .of(year, month, day, hour, minute, 0, 0, ZoneOffset.ofHours(2))
            .toInstant()
            .toEpochMilli()

    private fun item(
        id: String,
        takenAt: Long,
    ): GalleryItem =
        GalleryItem(
            id = id,
            folderPath = "DCIM/Camera",
            name = "$id.jpg",
            kind = Kind.STILL,
            sizeBytes = 1L,
            dateTakenMs = takenAt,
            durationMs = null,
            coverMs = null,
            frameCount = null,
        )

    @Test
    fun `all groups by local day across a month boundary`() {
        val jan31Late = at(2026, 1, 31, 23, 30)
        val jan31Later = at(2026, 1, 31, 23, 45)
        val feb1Early = at(2026, 2, 1, 0, 30)
        val result =
            sections(
                listOf(item("jan31", jan31Late), item("feb1", feb1Early), item("jan31b", jan31Later)),
                Grouping.ALL,
                offsetSeconds,
            )
        assertEquals(2, result.size)
        assertEquals(at(2026, 1, 31, 0, 0), result[0].key)
        assertEquals(listOf("jan31", "jan31b"), result[0].items.map { it.id })
        assertEquals(at(2026, 2, 1, 0, 0), result[1].key)
        assertEquals(listOf("feb1"), result[1].items.map { it.id })
    }

    @Test
    fun `months split at the local month start`() {
        val result =
            sections(
                listOf(
                    item("feb", at(2026, 2, 1, 0, 30)),
                    item("jan", at(2026, 1, 31, 23, 30)),
                ),
                Grouping.MONTHS,
                offsetSeconds,
            )
        assertEquals(2, result.size)
        assertEquals(at(2026, 1, 1, 0, 0), result[0].key)
        assertEquals(at(2026, 2, 1, 0, 0), result[1].key)
    }

    @Test
    fun `years collapse to one section`() {
        val result =
            sections(
                listOf(
                    item("feb", at(2026, 2, 1, 0, 30)),
                    item("jan", at(2026, 1, 31, 23, 30)),
                ),
                Grouping.YEARS,
                offsetSeconds,
            )
        assertEquals(1, result.size)
        assertEquals(at(2026, 1, 1, 0, 0), result[0].key)
        assertEquals(listOf("jan", "feb"), result[0].items.map { it.id })
    }

    @Test
    fun `empty input has no sections`() {
        assertTrue(sections(emptyList(), Grouping.ALL, offsetSeconds).isEmpty())
    }
}
