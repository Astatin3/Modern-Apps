package com.vayunmathur.library.image.decoders

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoFrameOrientationTest {

    @Test
    fun `an already display-oriented frame is not rotated again`() {
        // OnePlus 5T / Android 15: getScaledFrameAtTime returned 323x574 for a
        // stored 1280x720 portrait capture, so rotating it again made the
        // poster a landscape 574x323 image.
        assertFalse(frameNeedsRotation(323, 574, 1280, 720, 90))
        assertFalse(frameNeedsRotation(323, 574, 1280, 720, 270))
        assertFalse(frameNeedsRotation(323, 574, 1280, 720, -90))
    }

    @Test
    fun `a frame still in the stored orientation is rotated`() {
        assertTrue(frameNeedsRotation(1280, 720, 1280, 720, 90))
        assertTrue(frameNeedsRotation(1280, 720, 1280, 720, 270))
    }

    @Test
    fun `no rotation is applied without a container rotation`() {
        assertFalse(frameNeedsRotation(1280, 720, 1280, 720, 0))
        assertFalse(frameNeedsRotation(720, 1280, 1280, 720, 0))
    }

    @Test
    fun `odd scaled sizes keep their orientation`() {
        assertFalse(frameNeedsRotation(323, 575, 1280, 720, 90))
        assertTrue(frameNeedsRotation(575, 323, 1280, 720, 90))
    }

    @Test
    fun `unknown stored dimensions fall back to rotating`() {
        assertTrue(frameNeedsRotation(323, 574, 0, 0, 90))
        assertTrue(frameNeedsRotation(0, 0, 1280, 720, 90))
    }

    @Test
    fun `a half turn cannot be detected from the aspect and is not applied twice`() {
        assertFalse(frameNeedsRotation(1280, 720, 1280, 720, 180))
    }
}
