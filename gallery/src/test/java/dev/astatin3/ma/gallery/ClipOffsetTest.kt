package dev.astatin3.ma.gallery

import dev.astatin3.ma.gallery.domain.clipStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Pins the trailer-length rule for classic XMP motion photos. */
class ClipOffsetTest {
    @Test
    fun `clip starts offset bytes back from the end of the file`() {
        assertEquals(700L, clipStart(fileLength = 1_000L, microVideoOffset = 300L))
        assertEquals(1L, clipStart(fileLength = 1_000L, microVideoOffset = 999L))
    }

    @Test
    fun `zero and negative offsets have no clip`() {
        assertNull(clipStart(fileLength = 1_000L, microVideoOffset = 0L))
        assertNull(clipStart(fileLength = 1_000L, microVideoOffset = -1L))
    }

    @Test
    fun `an offset that covers the whole file has no clip`() {
        assertNull(clipStart(fileLength = 1_000L, microVideoOffset = 1_000L))
        assertNull(clipStart(fileLength = 1_000L, microVideoOffset = 1_001L))
    }

    @Test
    fun `an empty file has no clip`() {
        assertNull(clipStart(fileLength = 0L, microVideoOffset = 1L))
    }
}
