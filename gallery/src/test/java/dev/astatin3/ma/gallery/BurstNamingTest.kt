package dev.astatin3.ma.gallery

import dev.astatin3.ma.gallery.domain.BURST_FRAME
import dev.astatin3.ma.gallery.domain.burstFrameIndex
import dev.astatin3.ma.gallery.domain.clampCover
import dev.astatin3.ma.gallery.domain.isBurst
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pins burst frame naming, contiguity detection, and cover clamping. */
class BurstNamingTest {
    @Test
    fun `four digits plus a still extension identify a frame`() {
        assertTrue(BURST_FRAME.matches("0000.jpg"))
        assertEquals(0, burstFrameIndex("0000.jpg"))
        assertEquals(12, burstFrameIndex("0012.png"))
        assertEquals(3, burstFrameIndex("0003.avif"))
        assertNull(burstFrameIndex("12.jpg"))
        assertNull(burstFrameIndex("00000.jpg"))
        assertNull(burstFrameIndex("000a.jpg"))
        assertNull(burstFrameIndex("0001.mp4"))
    }

    @Test
    fun `two or more contiguous frames from zero are a burst`() {
        assertTrue(isBurst(listOf("0000.jpg", "0001.jpg")))
        assertTrue(isBurst(listOf("0002.png", "0000.png", "0001.png")))
        assertTrue(isBurst(listOf("0000.jpg", "0001.jpg", "0002.webp", "0003.avif")))
    }

    @Test
    fun `gaps, duplicates, non-frames and singles are not bursts`() {
        assertFalse(isBurst(listOf("0000.jpg")))
        assertFalse(isBurst(emptyList()))
        assertFalse(isBurst(listOf("0000.jpg", "0002.jpg")))
        assertFalse(isBurst(listOf("0001.jpg", "0002.jpg")))
        assertFalse(isBurst(listOf("0000.jpg", "0000.png")))
        assertFalse(isBurst(listOf("0000.jpg", "cover.jpg")))
    }

    @Test
    fun `cover is clamped into the frame range and defaults to zero`() {
        assertEquals(0, clampCover(null, 3))
        assertEquals(2, clampCover(2, 3))
        assertEquals(2, clampCover(9, 3))
        assertEquals(0, clampCover(-1, 3))
        assertEquals(0, clampCover(5, 0))
    }
}
