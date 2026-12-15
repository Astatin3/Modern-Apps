package dev.astatin3.ma.gallery

import dev.astatin3.ma.gallery.domain.SharpnessScore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pins the Laplacian variance used to rank motion-clip frames by focus. */
class SharpnessScoreTest {
    private fun gray(value: Int): Int = (0xFF shl 24) or (value shl 16) or (value shl 8) or value

    /** A step edge in the middle: one column of sharp transitions. */
    private fun stepEdge(
        width: Int,
        height: Int,
    ): IntArray =
        IntArray(width * height) { index ->
            val x = index % width
            gray(if (x < width / 2) 0 else 255)
        }

    /** The same edge averaged over a 3×3 window, as defocus would leave it. */
    private fun blurred(
        argb: IntArray,
        width: Int,
        height: Int,
    ): IntArray {
        val out = IntArray(argb.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var sum = 0
                var count = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val nx = x + dx
                        val ny = y + dy
                        if (nx in 0 until width && ny in 0 until height) {
                            sum += argb[ny * width + nx] and 0xFF
                            count++
                        }
                    }
                }
                out[y * width + x] = gray(sum / count)
            }
        }
        return out
    }

    @Test
    fun `a flat frame has no sharpness`() {
        val flat = IntArray(16 * 16) { gray(128) }
        assertEquals(0.0, SharpnessScore.varianceOfLaplacian(flat, 16, 16))
    }

    @Test
    fun `a sharp edge scores above the same edge blurred`() {
        val sharp = stepEdge(32, 32)
        val soft = blurred(sharp, 32, 32)
        val sharpScore = SharpnessScore.varianceOfLaplacian(sharp, 32, 32)
        val softScore = SharpnessScore.varianceOfLaplacian(soft, 32, 32)
        assertTrue(sharpScore > 0.0, "a step edge must register some focus")
        assertTrue(sharpScore > softScore, "sharp=$sharpScore soft=$softScore")
    }

    @Test
    fun `more detail outranks a single edge`() {
        val edge = SharpnessScore.varianceOfLaplacian(stepEdge(32, 32), 32, 32)
        val checker =
            IntArray(32 * 32) { index ->
                val x = index % 32
                val y = index / 32
                gray(if ((x + y) % 2 == 0) 0 else 255)
            }
        val checkerScore = SharpnessScore.varianceOfLaplacian(checker, 32, 32)
        assertTrue(checkerScore > edge, "checker=$checkerScore edge=$edge")
    }

    @Test
    fun `a frame without an interior scores zero`() {
        assertEquals(0.0, SharpnessScore.varianceOfLaplacian(IntArray(4) { gray(255) }, 2, 2))
        assertEquals(0.0, SharpnessScore.varianceOfLaplacian(IntArray(9) { gray(0) }, 3, 3))
        assertEquals(0.0, SharpnessScore.varianceOfLaplacian(IntArray(2) { gray(9) }, 4, 4))
    }
}
