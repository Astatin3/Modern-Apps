package dev.astatin3.ma.gallery.domain

/**
 * Frame sharpness as the variance of the Laplacian.
 *
 * A motion clip's frames differ mostly in focus and motion blur, and the
 * variance of the Laplacian is the standard cheap measure of that: a sharp
 * frame has strong second derivatives at its edges, so the responses spread
 * widely around zero and the variance is high; a blurred or flat frame
 * produces small responses and a low variance.
 *
 * The score is only ever compared between frames of the same clip at the same
 * size, so it is returned unscaled and its absolute value is meaningless.
 */
object SharpnessScore {
    /**
     * Variance of the 4-neighbour Laplacian over the luma of [argb].
     *
     * [argb] is row-major, [width] × [height], one packed ARGB pixel per entry
     * (as `Bitmap.getPixels` returns). The 1-pixel border is skipped because a
     * Laplacian there would read pixels that do not exist. A frame smaller than
     * 3×3 has no interior and scores 0.
     */
    fun varianceOfLaplacian(
        argb: IntArray,
        width: Int,
        height: Int,
    ): Double {
        if (width < MIN_SIDE || height < MIN_SIDE) return 0.0
        if (argb.size < width * height) return 0.0
        val luma = IntArray(width * height)
        for (index in 0 until width * height) {
            val pixel = argb[index]
            // Rec. 601 luma: what the eye weights, cheap enough at this size.
            val r = (pixel shr RED_SHIFT) and BYTE_MASK
            val g = (pixel shr GREEN_SHIFT) and BYTE_MASK
            val b = pixel and BYTE_MASK
            luma[index] = (LUMA_RED * r + LUMA_GREEN * g + LUMA_BLUE * b) shr LUMA_SHIFT
        }
        var sum = 0.0
        var sumSquares = 0.0
        var count = 0
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val index = row + x
                val response =
                    luma[index - width] + luma[index + width] + luma[index - 1] + luma[index + 1] -
                        NEIGHBOUR_COUNT * luma[index]
                sum += response
                sumSquares += response.toDouble() * response
                count++
            }
        }
        if (count == 0) return 0.0
        val mean = sum / count
        return (sumSquares / count - mean * mean).coerceAtLeast(0.0)
    }

    private const val MIN_SIDE = 3
    private const val BYTE_MASK = 0xFF
    private const val RED_SHIFT = 16
    private const val GREEN_SHIFT = 8
    private const val LUMA_SHIFT = 8
    private const val LUMA_RED = 77
    private const val LUMA_GREEN = 150
    private const val LUMA_BLUE = 29
    private const val NEIGHBOUR_COUNT = 4
}
