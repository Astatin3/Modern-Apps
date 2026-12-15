package com.vayunmathur.library.image.decoders

import com.vayunmathur.library.image.Size
import com.vayunmathur.library.media.VideoPosterTag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoFrameTargetSizeTest {

    @Test
    fun `a frame fits inside the box at its own aspect ratio`() {
        // 16:9 into a square tile: the full width, not a stretched square.
        assertEquals(
            Size(320, 180),
            VideoFrameDecoder.frameTargetSize(1920, 1080, 0, Size(320, 320), 2048),
        )
    }

    @Test
    fun `rotation is measured on the displayed frame and applied to the stored one`() {
        // Portrait capture: stored landscape, rotated 90. A 1080x320 box fits the
        // displayed 1080x1920 frame, which is the stored 1920 width at 1/6 scale.
        assertEquals(
            Size(320, 180),
            VideoFrameDecoder.frameTargetSize(1920, 1080, 90, Size(1080, 320), 2048),
        )
        assertEquals(
            Size(320, 180),
            VideoFrameDecoder.frameTargetSize(1920, 1080, 270, Size(1080, 320), 2048),
        )
    }

    @Test
    fun `an unsized request caps the longest displayed edge`() {
        assertEquals(Size(2048, 1152), VideoFrameDecoder.frameTargetSize(3840, 2160, 0, null, 2048))
        assertEquals(Size(2048, 1024), VideoFrameDecoder.frameTargetSize(4000, 2000, 270, null, 2048))
    }

    @Test
    fun `a small frame is never upscaled`() {
        assertEquals(Size(640, 480), VideoFrameDecoder.frameTargetSize(640, 480, 0, null, 2048))
        assertEquals(
            Size(640, 480),
            VideoFrameDecoder.frameTargetSize(640, 480, 0, Size(5000, 5000), 2048),
        )
    }

    @Test
    fun `a small embedded poster does not serve a fullscreen request`() {
        // Camera-written posters are at most 640 px; a fullscreen box asks for
        // more than they hold, so the decoder must decode the real frame.
        assertFalse(VideoFrameDecoder.embeddedPosterCoversRequest(640, 360, Size(1080, 2160), 2048))
        assertFalse(VideoFrameDecoder.embeddedPosterCoversRequest(640, 360, Size.Original, 2048))
        // A grid tile fits inside the poster: the fast path stays.
        assertTrue(VideoFrameDecoder.embeddedPosterCoversRequest(640, 360, Size(300, 300), 2048))
        // A poster already decoded at the cap serves an unsized request.
        assertTrue(VideoFrameDecoder.embeddedPosterCoversRequest(2048, 1152, null, 2048))
        assertFalse(VideoFrameDecoder.embeddedPosterCoversRequest(0, 0, Size(300, 300), 2048))
    }

    @Test
    fun `degenerate boxes still yield a positive frame`() {
        assertEquals(Size(1, 1), VideoFrameDecoder.frameTargetSize(1920, 1080, 0, Size(1, 1), 2048))
        // A zero box is no box: the unsized cap applies instead.
        assertEquals(
            Size(1920, 1080),
            VideoFrameDecoder.frameTargetSize(1920, 1080, 0, Size(0, 0), 2048),
        )
    }

    @Test
    fun `unknown dimensions cannot be targeted`() {
        assertNull(VideoFrameDecoder.frameTargetSize(0, 1080, 0, Size(320, 320), 2048))
        assertNull(VideoFrameDecoder.frameTargetSize(1920, -1, 0, null, 2048))
    }

    @Test
    fun `rotation values normalise before swapping dimensions`() {
        assertEquals(270, VideoPosterTag.normalizeRotation(-90))
        assertEquals(90, VideoPosterTag.normalizeRotation(450))
        assertEquals(0, VideoPosterTag.normalizeRotation(720))
        assertTrue(VideoPosterTag.swapsDimensions(90))
        assertTrue(VideoPosterTag.swapsDimensions(-90))
        assertFalse(VideoPosterTag.swapsDimensions(180))
        assertFalse(VideoPosterTag.swapsDimensions(0))
    }
}
