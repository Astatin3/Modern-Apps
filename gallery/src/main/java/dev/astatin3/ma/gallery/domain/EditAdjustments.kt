package dev.astatin3.ma.gallery.domain

/**
 * Non-destructive photo-edit parameters.
 *
 * Geometry is applied in a fixed order: [rotationQuarterTurns] clockwise,
 * then the flips, then the crop. The crop rectangle is therefore expressed in
 * the rotated/flipped image, not the original one, so rotating a photo keeps
 * the same selected region in the same place on screen.
 *
 * Field ranges (every out-of-range value is repaired by [normalized]):
 * - [rotationQuarterTurns]: clockwise quarter turns, normalized to `0..3`.
 * - [flipHorizontal]/[flipVertical]: mirror after rotation, in screen space.
 * - [cropLeft]/[cropTop]/[cropRight]/[cropBottom]: normalized `0..1` corners of
 *   the rotated/flipped image; the rectangle stays inside the unit square and
 *   keeps at least [MIN_CROP_EXTENT] on each axis.
 * - [brightness]: `-1..1`, `0` is unchanged; applied as ±255 colour levels.
 * - [contrast]: `0.5..2`, `1` is unchanged; scales each channel around
 *   mid-grey (128).
 * - [saturation]: `0..2`, `0` is greyscale, `1` is unchanged, `2` doubles the
 *   distance from the channel average.
 *
 * The model is pure Kotlin so the editor's maths is unit-testable without an
 * Android runtime.
 */
data class EditAdjustments(
    val rotationQuarterTurns: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
) {
    /** True when this edit would reproduce the source image unchanged. */
    val isIdentity: Boolean
        get() = normalized() == EditAdjustments()

    /**
     * Clamps every field into its documented range and repairs the crop: the
     * rectangle stays inside the unit square with at least [MIN_CROP_EXTENT] of
     * width and height. Values that are already valid are returned unchanged.
     */
    fun normalized(): EditAdjustments {
        val turns = ((rotationQuarterTurns % 4) + 4) % 4
        val left = cropLeft.coerceIn(0f, 1f - MIN_CROP_EXTENT)
        val top = cropTop.coerceIn(0f, 1f - MIN_CROP_EXTENT)
        val right = cropRight.coerceIn(left + MIN_CROP_EXTENT, 1f)
        val bottom = cropBottom.coerceIn(top + MIN_CROP_EXTENT, 1f)
        return copy(
            rotationQuarterTurns = turns,
            cropLeft = left,
            cropTop = top,
            cropRight = right,
            cropBottom = bottom,
            brightness = brightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS),
            contrast = contrast.coerceIn(MIN_CONTRAST, MAX_CONTRAST),
            saturation = saturation.coerceIn(MIN_SATURATION, MAX_SATURATION),
        )
    }

    /**
     * Shifts the crop rectangle by a normalized delta without resizing it; the
     * rectangle stops at the image bounds instead of leaving the unit square.
     */
    fun moved(
        dx: Float,
        dy: Float,
    ): EditAdjustments {
        val current = normalized()
        val width = current.cropRight - current.cropLeft
        val height = current.cropBottom - current.cropTop
        val left = (current.cropLeft + dx).coerceIn(0f, 1f - width)
        val top = (current.cropTop + dy).coerceIn(0f, 1f - height)
        return current.copy(cropLeft = left, cropTop = top, cropRight = left + width, cropBottom = top + height)
    }

    companion object {
        /** Smallest allowed crop width and height, as a fraction of the image. */
        const val MIN_CROP_EXTENT = 0.1f

        const val MIN_BRIGHTNESS = -1f
        const val MAX_BRIGHTNESS = 1f
        const val MIN_CONTRAST = 0.5f
        const val MAX_CONTRAST = 2f
        const val MIN_SATURATION = 0f
        const val MAX_SATURATION = 2f
    }
}
