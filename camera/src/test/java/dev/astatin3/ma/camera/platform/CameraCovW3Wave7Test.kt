package dev.astatin3.ma.camera.platform

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/** Cov-w3 wave 7: video remux timestamp/size maths. */
class CameraCovW3Wave7Test {

    @Test fun videoProcessorRemuxMaths() {
        // Remux timestamp maths: identity at 1x, scaled and monotonic.
        assertEquals(1_000_000L, VideoProcessor.remappedPtsUs(1_000_000L, 1f))
        assertEquals(500_000L, VideoProcessor.remappedPtsUs(1_000_000L, 2f))
        assertEquals(2_000_000L, VideoProcessor.remappedPtsUs(1_000_000L, 0.5f))
        assertTrue(VideoProcessor.sampleBufferSize(1024) >= 1024)
        assertTrue(VideoProcessor.sampleBufferSize(0) > 0)
    }
}
