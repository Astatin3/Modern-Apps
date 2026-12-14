package com.vayunmathur.library.image.decoders

import com.vayunmathur.library.media.VideoPosterTag
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoFrameOrientationTest {

    @Test
    fun `an already display-oriented frame is not rotated again`() {
        // OnePlus 5T / Android 15: getScaledFrameAtTime returned 323x574 for a
        // stored 1280x720 portrait capture, so rotating it again made the
        // poster a landscape 574x323 image.
        assertFalse(VideoPosterTag.needsDisplayRotation(323, 574, 1280, 720, 90))
        assertFalse(VideoPosterTag.needsDisplayRotation(323, 574, 1280, 720, 270))
        assertFalse(VideoPosterTag.needsDisplayRotation(323, 574, 1280, 720, -90))
    }

    @Test
    fun `a frame still in the stored orientation is rotated`() {
        assertTrue(VideoPosterTag.needsDisplayRotation(1280, 720, 1280, 720, 90))
        assertTrue(VideoPosterTag.needsDisplayRotation(1280, 720, 1280, 720, 270))
    }

    @Test
    fun `no rotation is applied without a container rotation`() {
        assertFalse(VideoPosterTag.needsDisplayRotation(1280, 720, 1280, 720, 0))
        assertFalse(VideoPosterTag.needsDisplayRotation(720, 1280, 1280, 720, 0))
    }

    @Test
    fun `odd scaled sizes keep their orientation`() {
        assertFalse(VideoPosterTag.needsDisplayRotation(323, 575, 1280, 720, 90))
        assertTrue(VideoPosterTag.needsDisplayRotation(575, 323, 1280, 720, 90))
    }

    @Test
    fun `unknown stored dimensions fall back to rotating`() {
        assertTrue(VideoPosterTag.needsDisplayRotation(323, 574, 0, 0, 90))
        assertTrue(VideoPosterTag.needsDisplayRotation(0, 0, 1280, 720, 90))
    }

    @Test
    fun `a half turn cannot be detected from the aspect and is not applied twice`() {
        assertFalse(VideoPosterTag.needsDisplayRotation(1280, 720, 1280, 720, 180))
    }
}
