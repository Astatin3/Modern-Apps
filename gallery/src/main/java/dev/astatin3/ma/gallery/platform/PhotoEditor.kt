package dev.astatin3.ma.gallery.platform

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import dev.astatin3.ma.gallery.domain.EditAdjustments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Turns a decoded [Bitmap] plus [EditAdjustments] into a new edited bitmap.
 *
 * The pipeline mirrors the model's fixed order: rotate/flip through a
 * [Matrix], crop to the normalized rectangle in the transformed image, then
 * colour. The caller keeps ownership of [source]; only bitmaps this object
 * created are recycled, and the returned bitmap is always a fresh one (even
 * for an identity edit) so callers can hand it to an exporter and recycle it.
 *
 * Runs on [Dispatchers.Default] because full-resolution transforms allocate
 * and copy large buffers.
 */
object PhotoEditor {
    /** Applies [adjustments] to [source] and returns a new bitmap. */
    suspend fun edit(
        source: Bitmap,
        adjustments: EditAdjustments,
    ): Bitmap =
        withContext(Dispatchers.Default) {
            val edit = adjustments.normalized()
            val transformed = transform(source, edit)
            val cropped = crop(transformed, edit)
            if (cropped !== transformed && transformed !== source) transformed.recycle()
            val painted = paint(cropped, edit)
            if (cropped !== source) cropped.recycle()
            painted
        }

    /**
     * Rotates by whole quarter turns, then mirrors. The flip is posted after
     * the rotation, so it acts on the rotated image the user sees; [Matrix]
     * bounds are normalized by [Bitmap.createBitmap].
     */
    private fun transform(
        source: Bitmap,
        edit: EditAdjustments,
    ): Bitmap {
        if (edit.rotationQuarterTurns == 0 && !edit.flipHorizontal && !edit.flipVertical) return source
        val matrix =
            Matrix().apply {
                postRotate(edit.rotationQuarterTurns * 90f)
                if (edit.flipHorizontal || edit.flipVertical) {
                    postScale(
                        if (edit.flipHorizontal) -1f else 1f,
                        if (edit.flipVertical) -1f else 1f,
                    )
                }
            }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /** Cuts the normalized rectangle out of the transformed bitmap, at least 1x1. */
    private fun crop(
        bitmap: Bitmap,
        edit: EditAdjustments,
    ): Bitmap {
        if (edit.cropLeft <= 0f && edit.cropTop <= 0f && edit.cropRight >= 1f && edit.cropBottom >= 1f) {
            return bitmap
        }
        val left = (edit.cropLeft * bitmap.width).roundToInt().coerceIn(0, bitmap.width - 1)
        val top = (edit.cropTop * bitmap.height).roundToInt().coerceIn(0, bitmap.height - 1)
        val right = (edit.cropRight * bitmap.width).roundToInt().coerceIn(left + 1, bitmap.width)
        val bottom = (edit.cropBottom * bitmap.height).roundToInt().coerceIn(top + 1, bitmap.height)
        return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    }

    /** Draws the cropped bitmap through the colour matrix into a fresh bitmap. */
    private fun paint(
        bitmap: Bitmap,
        edit: EditAdjustments,
    ): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val paint =
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(colorMatrix(edit))
            }
        Canvas(out).drawBitmap(bitmap, 0f, 0f, paint)
        return out
    }

    /**
     * Contrast and brightness first, saturation second.
     *
     * Contrast `c` scales each channel around mid-grey: `out = (in - 128) * c +
     * 128`, which is the affine matrix with `c` on the diagonal and `128 * (1 -
     * c)` on the translation. Brightness `b` adds `b * 255` to that translation.
     * Saturation `s` comes from [ColorMatrix.setSaturation], whose 0 is the
     * luminance greyscale and whose 1 is the identity; post-concatenating it
     * means the contrast/brightness result is what gets saturated.
     */
    private fun colorMatrix(edit: EditAdjustments): ColorMatrix {
        val translate = 128f * (1f - edit.contrast) + edit.brightness * 255f
        val contrast =
            ColorMatrix(
                floatArrayOf(
                    edit.contrast,
                    0f,
                    0f,
                    0f,
                    translate,
                    0f,
                    edit.contrast,
                    0f,
                    0f,
                    translate,
                    0f,
                    0f,
                    edit.contrast,
                    0f,
                    translate,
                    0f,
                    0f,
                    0f,
                    1f,
                    0f,
                ),
            )
        val saturation = ColorMatrix().apply { setSaturation(edit.saturation) }
        contrast.postConcat(saturation)
        return contrast
    }
}
