package dev.astatin3.ma.camera.domain

import java.nio.ByteBuffer

/**
 * Pure YUV_420_888 -> ARGB conversion: the sensor-oriented pixel math a
 * Camera2 analysis frame needs to feed a `Bitmap` consumer
 * (`SelfieSegmenter.segment(Bitmap)`, `PanoramaEngine.offerFrame(Bitmap)`,
 * Motion-Photo frame copies), which CameraX frames get from
 * `ImageProxy.toBitmap()`.
 *
 * Semantics, deliberately identical to that path's contract:
 * - BT.601 limited range (Y 16-235, chroma centred on 128), the same
 *   colour science `YuvImage`/CameraX apply to these planes.
 * - Strides honoured exactly: every sample goes through
 *   `rowStride`/`pixelStride`, so HAL row padding and semi-planar
 *   (pixelStride 2) chroma are never mistaken for pixels.
 * - Sensor orientation preserved: the output is the unrotated sensor
 *   frame, exactly as `toBitmap()` hands it to the consumers above.
 *   Rotation is carried separately by the caller (as the CameraX paths
 *   carry `imageInfo.rotationDegrees`); this conversion neither knows
 *   nor invents it, and it applies no crop.
 *
 * Returns null when the planes cannot describe a full frame (fewer than
 * three planes, non-positive size, or a plane too short for its strides):
 * a partial bitmap would silently corrupt a mask/stitch, so the caller
 * drops the frame instead.
 */
object Yuv420ToArgb {

    /** Converts [planes] (Y, U, V in format order) to row-major ARGB ints. */
    fun convert(planes: List<PlaneView>, width: Int, height: Int): IntArray? {
        if (planes.size < 3 || width <= 0 || height <= 0) return null
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        if (!readable(yPlane, width, height)) return null
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        if (!readable(uPlane, chromaWidth, chromaHeight)) return null
        if (!readable(vPlane, chromaWidth, chromaHeight)) return null

        val out = IntArray(width * height)
        // Rows are read out of the direct buffer in bulk: a per-pixel
        // `ByteBuffer.get` (plus a duplicate() per sample, as this used to
        // do) cost about a full core at the Motion-Photo cadence on a
        // 1280x960 frame, starving every other analysis consumer.
        val yRow = ByteArray((width - 1) * yPlane.pixelStride + 1)
        val uRow = ByteArray((chromaWidth - 1) * uPlane.pixelStride + 1)
        val vRow = ByteArray((chromaWidth - 1) * vPlane.pixelStride + 1)
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val yStride = yPlane.pixelStride
        val uStride = uPlane.pixelStride
        val vStride = vPlane.pixelStride
        var offset = 0
        for (row in 0 until height) {
            readRow(yBuffer, row * yPlane.rowStride, yRow)
            val chromaRow = row / 2
            if (row % 2 == 0) {
                readRow(uBuffer, chromaRow * uPlane.rowStride, uRow)
                readRow(vBuffer, chromaRow * vPlane.rowStride, vRow)
            }
            for (col in 0 until width) {
                val y = yRow[col * yStride].toInt() and 0xFF
                val cb = col / 2
                val u = uRow[cb * uStride].toInt() and 0xFF
                val v = vRow[cb * vStride].toInt() and 0xFF
                out[offset++] = argb(y, u, v)
            }
        }
        return out
    }

    /** Bulk-copies one plane row (its sampled span) into [into]. */
    private fun readRow(buffer: ByteBuffer, rowOffset: Int, into: ByteArray) {
        val src = buffer.duplicate()
        src.position(rowOffset)
        src.get(into, 0, into.size)
    }

    private fun readable(plane: PlaneView, width: Int, height: Int): Boolean {
        if (plane.rowStride <= 0 || plane.pixelStride <= 0) return false
        val last = (height - 1).toLong() * plane.rowStride +
            (width - 1).toLong() * plane.pixelStride
        return last < plane.buffer.limit()
    }

    /**
     * BT.601 limited-range YUV to ARGB in 8.8 fixed point (the same colour
     * science as before, without three float multiplies and a roundToInt per
     * pixel: 298/409/100/208/516 are the coefficients scaled by 256).
     */
    private fun argb(y: Int, u: Int, v: Int): Int {
        val c = (y - 16).coerceAtLeast(0) * 298
        val d = u - 128
        val e = v - 128
        val r = clamp((c + 409 * e + 128) shr 8)
        val g = clamp((c - 100 * d - 208 * e + 128) shr 8)
        val b = clamp((c + 516 * d + 128) shr 8)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun clamp(value: Int): Int = when {
        value < 0 -> 0
        value > 255 -> 255
        else -> value
    }
}
