package dev.astatin3.ma.camera.platform

import dev.astatin3.ma.camera.domain.PlaneView
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

/**
 * Plain-JVM tests for the live scanner's 2x2 Y-plane subsampler:
 * dimensions, source strides, odd sizes and tiny frames. These pin the
 * contract the scanner relies on to binarize a quarter of the pixels
 * without shearing on HAL row padding.
 */
class SubsampleYPlaneTest {
    private fun plane(
        bytes: ByteArray,
        rowStride: Int,
        pixelStride: Int = 1,
        width: Int = rowStride,
        height: Int = if (rowStride > 0) bytes.size / rowStride else 0,
    ) = PlaneView(ByteBuffer.wrap(bytes), rowStride, pixelStride, width, height)

    @Test
    fun halvesBothDimensionsAndTakesEveryOtherPixelAndRow() {
        val bytes = ByteArray(6 * 4) { it.toByte() }
        assertContentEquals(
            byteArrayOf(0, 2, 4, 12, 14, 16),
            subsampleYPlaneTight(plane(bytes, 6), 6, 4),
        )
    }

    @Test
    fun honoursRowStrideWithoutSamplingPadding() {
        // 4-wide rows padded to stride 8; the 0x7F padding must never appear.
        val bytes = ByteArray(8 * 3) { 0x7F }
        for (row in 0 until 3) {
            for (col in 0 until 4) {
                bytes[row * 8 + col] = (row * 10 + col).toByte()
            }
        }
        assertContentEquals(
            byteArrayOf(0, 2, 20, 22),
            subsampleYPlaneTight(plane(bytes, 8, width = 4), 4, 3),
        )
    }

    @Test
    fun honoursPixelStrideForSemiPlanarPlanes() {
        // pixelStride 2: luma sits on even offsets, 0x55 interleaved bytes between.
        val bytes = ByteArray(8 * 3) { 0x55 }
        for (row in 0 until 3) {
            for (col in 0 until 4) {
                bytes[row * 8 + col * 2] = (row * 10 + col).toByte()
            }
        }
        assertContentEquals(
            byteArrayOf(0, 2, 20, 22),
            subsampleYPlaneTight(plane(bytes, 8, pixelStride = 2, width = 4), 4, 3),
        )
    }

    @Test
    fun oddDimensionsRoundUpAndSampleEvenIndices() {
        val bytes = ByteArray(5 * 3) { it.toByte() }
        assertContentEquals(
            byteArrayOf(0, 2, 4, 10, 12, 14),
            subsampleYPlaneTight(plane(bytes, 5), 5, 3),
        )
    }

    @Test
    fun tinyFramesStayWellFormed() {
        assertContentEquals(
            byteArrayOf(7),
            subsampleYPlaneTight(plane(byteArrayOf(7), 1, width = 1), 1, 1),
        )
        assertContentEquals(
            byteArrayOf(9),
            subsampleYPlaneTight(plane(byteArrayOf(9, 8), 2, width = 2), 2, 1),
        )
        assertContentEquals(
            byteArrayOf(9),
            subsampleYPlaneTight(plane(byteArrayOf(9, 8), 1, width = 1), 1, 2),
        )
    }

    @Test
    fun rejectsPlanesThatCannotDescribeTheFrame() {
        assertNull(subsampleYPlaneTight(plane(ByteArray(0), 0, width = 0), 0, 0))
        assertNull(subsampleYPlaneTight(plane(ByteArray(4), 2), 2, 3))
        assertNull(subsampleYPlaneTight(PlaneView(ByteBuffer.wrap(ByteArray(4)), 0, 1, 2, 2), 2, 2))
        assertNull(subsampleYPlaneTight(plane(ByteArray(4), 2), -1, 2))
    }
}
