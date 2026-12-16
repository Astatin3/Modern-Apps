package dev.astatin3.ma.camera

import dev.astatin3.ma.camera.domain.LensFacing
import dev.astatin3.ma.camera.domain.VideoQualityTier
import dev.astatin3.ma.camera.platform.MotionPreRollEncoder
import dev.astatin3.ma.camera.platform.MotionPreRollPolicy
import dev.astatin3.ma.camera.platform.MotionPreRollRing
import dev.astatin3.ma.camera.platform.PreRollSample
import dev.astatin3.ma.camera.platform.RecordingPlan
import dev.astatin3.ma.camera.platform.VideoCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pins the Motion Photo pre-roll ring's bounds and the window split. */
class MotionPreRollRingTest {
    private fun sample(
        ptsUs: Long,
        size: Int = 4,
    ) = PreRollSample(ptsUs = ptsUs, flags = 0, bytes = ByteArray(size))

    @Test
    fun `samples older than the window are dropped`() {
        val ring = MotionPreRollRing(capacityUs = 100_000, maxBytes = Int.MAX_VALUE)
        ring.add(sample(0))
        ring.add(sample(40_000))
        ring.add(sample(80_000))
        assertEquals(3, ring.size)
        ring.add(sample(120_000))
        // 0 is 120 ms behind the newest, outside a 100 ms window.
        assertEquals(listOf(40_000L, 80_000L, 120_000L), ring.snapshot().map { it.ptsUs })
    }

    @Test
    fun `the byte cap evicts oldest first and keeps the newest`() {
        val ring = MotionPreRollRing(capacityUs = Long.MAX_VALUE, maxBytes = 10)
        ring.add(sample(0, size = 4))
        ring.add(sample(10_000, size = 4))
        assertEquals(8, ring.sizeBytes)
        ring.add(sample(20_000, size = 4))
        assertEquals(listOf(10_000L, 20_000L), ring.snapshot().map { it.ptsUs })
        assertEquals(8, ring.sizeBytes)
    }

    @Test
    fun `a single oversized sample is kept`() {
        val ring = MotionPreRollRing(capacityUs = 1_000, maxBytes = 2)
        ring.add(sample(0, size = 100))
        assertEquals(1, ring.size)
        assertEquals(100, ring.sizeBytes)
        ring.add(sample(50_000, size = 100))
        assertEquals(listOf(50_000L), ring.snapshot().map { it.ptsUs })
    }

    @Test
    fun `clear empties the ring and its byte count`() {
        val ring = MotionPreRollRing(capacityUs = 100_000, maxBytes = 1_000)
        ring.add(sample(0))
        ring.add(sample(1_000))
        assertFalse(ring.isEmpty)
        ring.clear()
        assertTrue(ring.isEmpty)
        assertEquals(0, ring.sizeBytes)
        assertEquals(emptyList(), ring.snapshot())
    }

    private fun plan(tier: VideoQualityTier) =
        RecordingPlan(
            facing = LensFacing.BACK,
            codec = VideoCodec.AVC,
            cameraId = "0",
            mime = "video/avc",
            useAv1 = false,
            useHevc = false,
            tier = tier,
            sensorOrientationDegrees = 90,
            snapshotLensFacing = LensFacing.BACK,
            boostAllowed = false,
            fps = 30,
        )

    @Test
    fun `the ring cap is the window's bitrate with headroom, never below the floor`() {
        // FHD at 25 Mbps for a 125 ms pre-roll: 390625 bytes, tripled.
        assertEquals(1_171_875, MotionPreRollEncoder.estimateBytes(plan(VideoQualityTier.FHD), 250))
        // A 10 ms window is small enough that the floor wins.
        assertEquals(64 * 1024, MotionPreRollEncoder.estimateBytes(plan(VideoQualityTier.SD), 10))
    }

    @Test
    fun `the memory gate wants twice the ring`() {
        assertTrue(MotionPreRollPolicy.hasHeadroom(availableBytes = 2_000, requiredBytes = 1_000))
        assertFalse(MotionPreRollPolicy.hasHeadroom(availableBytes = 1_999, requiredBytes = 1_000))
        assertFalse(MotionPreRollPolicy.hasHeadroom(availableBytes = 10_000, requiredBytes = 0))
    }

    @Test
    fun `a 250 ms window buffers 125 ms before and after the press`() {
        assertEquals(125, MotionPreRollPolicy.preRollMs(250))
        assertEquals(125, MotionPreRollPolicy.postRollMs(250))
        assertTrue(MotionPreRollPolicy.buffersBeforePress(250))
    }

    @Test
    fun `the odd millisecond goes to the post-roll and tiny windows do not split`() {
        assertEquals(125, MotionPreRollPolicy.preRollMs(251))
        assertEquals(126, MotionPreRollPolicy.postRollMs(251))
        assertEquals(0, MotionPreRollPolicy.preRollMs(1))
        assertEquals(1, MotionPreRollPolicy.postRollMs(1))
        assertFalse(MotionPreRollPolicy.buffersBeforePress(1))
    }
}
