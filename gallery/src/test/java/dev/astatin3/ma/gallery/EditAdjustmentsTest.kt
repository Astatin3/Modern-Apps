package dev.astatin3.ma.gallery

import dev.astatin3.ma.gallery.domain.EditAdjustments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pins the editor model's identity check, ranges and crop repair. */
class EditAdjustmentsTest {
    @Test
    fun `defaults are identity`() {
        assertTrue(EditAdjustments().isIdentity)
    }

    @Test
    fun `full turns are identity`() {
        assertTrue(EditAdjustments(rotationQuarterTurns = 4).isIdentity)
        assertTrue(EditAdjustments(rotationQuarterTurns = -4).isIdentity)
    }

    @Test
    fun `rotation wraps into zero to three`() {
        assertEquals(3, EditAdjustments(rotationQuarterTurns = -1).normalized().rotationQuarterTurns)
        assertEquals(1, EditAdjustments(rotationQuarterTurns = 5).normalized().rotationQuarterTurns)
    }

    @Test
    fun `adjustment ranges are clamped`() {
        val high = EditAdjustments(brightness = 5f, contrast = 9f, saturation = 9f).normalized()
        assertEquals(EditAdjustments.MAX_BRIGHTNESS, high.brightness)
        assertEquals(EditAdjustments.MAX_CONTRAST, high.contrast)
        assertEquals(EditAdjustments.MAX_SATURATION, high.saturation)

        val low = EditAdjustments(brightness = -5f, contrast = -1f, saturation = -1f).normalized()
        assertEquals(EditAdjustments.MIN_BRIGHTNESS, low.brightness)
        assertEquals(EditAdjustments.MIN_CONTRAST, low.contrast)
        assertEquals(EditAdjustments.MIN_SATURATION, low.saturation)
    }

    @Test
    fun `crop is clamped inside the unit square`() {
        val normalized =
            EditAdjustments(
                cropLeft = -0.5f,
                cropTop = -0.5f,
                cropRight = 1.5f,
                cropBottom = 1.5f,
            ).normalized()
        assertEquals(0f, normalized.cropLeft)
        assertEquals(0f, normalized.cropTop)
        assertEquals(1f, normalized.cropRight)
        assertEquals(1f, normalized.cropBottom)
        assertTrue(normalized.isIdentity)
    }

    @Test
    fun `crop keeps the minimum extent`() {
        val normalized =
            EditAdjustments(
                cropLeft = 0.95f,
                cropTop = 0.95f,
                cropRight = 0.1f,
                cropBottom = 0.1f,
            ).normalized()
        assertTrue(normalized.cropLeft >= 0f)
        assertTrue(normalized.cropTop >= 0f)
        assertTrue(normalized.cropRight <= 1f)
        assertTrue(normalized.cropBottom <= 1f)
        assertTrue(normalized.cropRight - normalized.cropLeft >= EditAdjustments.MIN_CROP_EXTENT - 1e-6f)
        assertTrue(normalized.cropBottom - normalized.cropTop >= EditAdjustments.MIN_CROP_EXTENT - 1e-6f)
    }

    @Test
    fun `already valid crop is unchanged`() {
        val crop = EditAdjustments(cropLeft = 0.2f, cropTop = 0.1f, cropRight = 0.8f, cropBottom = 0.9f)
        assertEquals(crop, crop.normalized())
    }

    @Test
    fun `moved shifts the rectangle and stops at the bounds`() {
        val half = EditAdjustments(cropLeft = 0.25f, cropTop = 0.25f, cropRight = 0.75f, cropBottom = 0.75f)
        val shifted = half.moved(0.1f, -0.1f)
        assertEquals(0.35f, shifted.cropLeft, 1e-6f)
        assertEquals(0.15f, shifted.cropTop, 1e-6f)
        assertEquals(0.85f, shifted.cropRight, 1e-6f)
        assertEquals(0.65f, shifted.cropBottom, 1e-6f)
        val clamped = half.moved(5f, 5f)
        assertEquals(1f, clamped.cropRight, 1e-6f)
        assertEquals(1f, clamped.cropBottom, 1e-6f)
        assertEquals(0.5f, clamped.cropRight - clamped.cropLeft, 1e-6f)
        assertEquals(0.5f, clamped.cropBottom - clamped.cropTop, 1e-6f)
        val toOrigin = half.moved(-5f, -5f)
        assertEquals(0f, toOrigin.cropLeft, 1e-6f)
        assertEquals(0f, toOrigin.cropTop, 1e-6f)
    }

    @Test
    fun `any edit breaks identity`() {
        assertFalse(EditAdjustments(rotationQuarterTurns = 1).isIdentity)
        assertFalse(EditAdjustments(flipHorizontal = true).isIdentity)
        assertFalse(EditAdjustments(flipVertical = true).isIdentity)
        assertFalse(EditAdjustments(cropLeft = 0.2f).isIdentity)
        assertFalse(EditAdjustments(brightness = 0.1f).isIdentity)
        assertFalse(EditAdjustments(contrast = 1.1f).isIdentity)
        assertFalse(EditAdjustments(saturation = 1.1f).isIdentity)
    }
}
