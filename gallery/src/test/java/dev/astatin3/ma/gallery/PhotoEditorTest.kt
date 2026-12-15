package dev.astatin3.ma.gallery

import android.graphics.Bitmap
import android.graphics.Color
import dev.astatin3.ma.gallery.domain.EditAdjustments
import dev.astatin3.ma.gallery.platform.PhotoEditor
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/**
 * Pins the off-main-thread editor pipeline: geometry order, crop in the
 * transformed image and the colour-matrix maths. Native graphics are required
 * because legacy Robolectric returns blank pixels from Canvas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoEditorTest {
    private fun bitmap(
        width: Int,
        height: Int,
        pixels: IntArray,
    ): Bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)

    @Test
    fun `identity returns a fresh copy`() =
        runBlocking {
            val source = bitmap(1, 1, intArrayOf(Color.rgb(10, 20, 30)))
            val edited = PhotoEditor.edit(source, EditAdjustments())
            assertNotSame(source, edited)
            assertEquals(Color.rgb(10, 20, 30), edited.getPixel(0, 0))
        }

    @Test
    fun `rotation swaps dimensions and turns clockwise`() =
        runBlocking {
            val source = bitmap(2, 1, intArrayOf(Color.RED, Color.BLUE))
            val edited = PhotoEditor.edit(source, EditAdjustments(rotationQuarterTurns = 1))
            assertEquals(1, edited.width)
            assertEquals(2, edited.height)
            assertEquals(Color.RED, edited.getPixel(0, 0))
            assertEquals(Color.BLUE, edited.getPixel(0, 1))
        }

    @Test
    fun `horizontal flip mirrors the image`() =
        runBlocking {
            val source = bitmap(2, 1, intArrayOf(Color.RED, Color.BLUE))
            val edited = PhotoEditor.edit(source, EditAdjustments(flipHorizontal = true))
            assertEquals(2, edited.width)
            assertEquals(1, edited.height)
            assertEquals(Color.BLUE, edited.getPixel(0, 0))
            assertEquals(Color.RED, edited.getPixel(1, 0))
        }

    @Test
    fun `crop selects the normalized rectangle`() =
        runBlocking {
            val source = bitmap(4, 1, intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE))
            val edited =
                PhotoEditor.edit(
                    source,
                    EditAdjustments(cropLeft = 0.5f, cropTop = 0f, cropRight = 0.75f, cropBottom = 1f),
                )
            assertEquals(1, edited.width)
            assertEquals(1, edited.height)
            assertEquals(Color.BLUE, edited.getPixel(0, 0))
        }

    @Test
    fun `crop is applied after rotation`() =
        runBlocking {
            val source = bitmap(2, 1, intArrayOf(Color.RED, Color.BLUE))
            // After a quarter turn the image is 1x2, bottom pixel blue.
            val edited =
                PhotoEditor.edit(
                    source,
                    EditAdjustments(rotationQuarterTurns = 1, cropTop = 0.5f, cropBottom = 1f),
                )
            assertEquals(1, edited.width)
            assertEquals(1, edited.height)
            assertEquals(Color.BLUE, edited.getPixel(0, 0))
        }

    @Test
    fun `brightness and contrast follow the colour matrix`() =
        runBlocking {
            val source = bitmap(1, 1, intArrayOf(Color.rgb(100, 100, 100)))
            val brighter = PhotoEditor.edit(source, EditAdjustments(brightness = 0.2f))
            assertChannel(151, Color.red(brighter.getPixel(0, 0)))
            val contrasted = PhotoEditor.edit(source, EditAdjustments(contrast = 2f))
            assertChannel(72, Color.red(contrasted.getPixel(0, 0)))
        }

    @Test
    fun `zero saturation produces grey`() =
        runBlocking {
            val source = bitmap(1, 1, intArrayOf(Color.rgb(200, 100, 50)))
            val edited = PhotoEditor.edit(source, EditAdjustments(saturation = 0f))
            val pixel = edited.getPixel(0, 0)
            assertEquals(Color.red(pixel), Color.green(pixel))
            assertEquals(Color.green(pixel), Color.blue(pixel))
        }

    /** Allows the single level a Skia colour-matrix rounding step may differ. */
    private fun assertChannel(
        expected: Int,
        actual: Int,
    ) {
        assertTrue(kotlin.math.abs(expected - actual) <= 1, "expected ~$expected, was $actual")
    }
}
