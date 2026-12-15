package dev.astatin3.ma.camera.platform

import android.os.SystemClock
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.HybridBinarizer
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.domain.FrameCrop
import dev.astatin3.ma.camera.platform.camera2.AnalysisFrame

/**
 * Minimum gap between decode attempts in QR mode (ms). Dedicated scanning
 * wants a held code to resolve fast, but binarizing near-megapixel luma
 * dozens of times a second would starve the single analysis executor;
 * frames arriving inside the gap are dropped by the source's drop gate
 * semantics (the scanner simply declines to decode them).
 */
internal const val QR_SCAN_INTERVAL_MS = 250L

/**
 * Formats decoded live in PHOTO mode (there is no separate QR mode):
 * the 2D family the old ambient scanner covered (QR above all) plus
 * the common 1D symbologies, stock-camera style. [PhotoAnalyzer]'s own
 * decode stays QR-only and is disabled where this scanner is fed, so
 * each frame is binarized once; the 250 ms throttle bounds the cost of
 * the wider set on the analysis executor.
 */
internal val QR_BARCODE_FORMATS: List<BarcodeFormat> =
    listOf(
        BarcodeFormat.QR_CODE,
        // No PDF417: its detector is the most expensive of the set (about a
        // third of a core at this cadence on a 640x480 frame) and phone-camera
        // scanning means QR and the retail 1D codes, not shipping labels.
        BarcodeFormat.AZTEC,
        BarcodeFormat.DATA_MATRIX,
        BarcodeFormat.EAN_13,
        BarcodeFormat.EAN_8,
        BarcodeFormat.UPC_A,
        BarcodeFormat.UPC_E,
        BarcodeFormat.CODE_39,
        BarcodeFormat.CODE_93,
        BarcodeFormat.CODE_128,
        BarcodeFormat.ITF,
        BarcodeFormat.CODABAR,
    )

/**
 * QR/barcode scanner running inside PHOTO mode, fed from the Camera2
 * analysis stream ([AnalysisFrame]).
 *
 * Decode path:
 * 1. The Y (luma) plane is subsampled 2x2 into a tightly packed greyscale
 *    buffer ([subsampleYPlaneTight]) — every other pixel and every other
 *    row, strides honoured — and handed straight to ZXing's
 *    [PlanarYUVLuminanceSource]. No ARGB bitmap: ZXing never needs colour.
 *    The subsampling is deliberate: see the cost rationale on
 *    [subsampleYPlaneTight]; the analysis stream itself stays
 *    full-resolution for the other consumers.
 * 2. Only when the frame reports a quarter-turn rotation and the upright
 *    decode missed: the cropped sampled buffer transposed, so 1D barcodes
 *    (which, unlike QR finder patterns, are orientation-sensitive) still
 *    read when the phone is held sideways relative to the code.
 *
 * The frame's [AnalysisFrame.cropRect] bounds the decode region on every
 * path (mapped onto the subsampled grid).
 *
 * Threading: [onAnalysisFrame] is invoked through the analysis stream's
 * dispatcher, i.e. on the Camera2 analysis executor — never on the
 * capture/session thread and never on the main thread. Instances are
 * confined to that executor (the cadence fields are plain for that
 * reason); the ViewModel swaps the sink atomically per mode.
 */
class QrBarcodeScanner(
    private val onDetected: (text: String, format: BarcodeFormat) -> Unit,
) {
    private val reader =
        MultiFormatReader().apply {
            // No TRY_HARDER: it makes the 1D readers scan every row of the
            // frame (and the 2D readers retry variants) per attempt, which
            // held this thread at a full core at the 250 ms cadence and
            // starved every other analysis consumer — the Motion-Photo ring
            // got 4 frames per shot. Normal binarization still reads the
            // codes the unit tests render, upright and quarter-turned.
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to QR_BARCODE_FORMATS,
                    DecodeHintType.ALSO_INVERTED to true,
                ),
            )
        }

    /** Last decode attempt; internal so tests can rewind the cadence. */
    internal var lastDecodeAtMs = 0L

    /** Camera2 analysis-frame entry. See the class doc for threading. */
    fun onAnalysisFrame(frame: AnalysisFrame) {
        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastDecodeAtMs < QR_SCAN_INTERVAL_MS) return
        lastDecodeAtMs = nowMs
        val result = decodeFrame(frame) ?: return
        try {
            onDetected(result.text, result.barcodeFormat)
        } catch (e: IllegalStateException) {
            Log.error("QrBarcodeScanner", "onDetected threw", e)
        } catch (e: IllegalArgumentException) {
            Log.error("QrBarcodeScanner", "onDetected threw", e)
        }
    }

    private fun decodeFrame(frame: AnalysisFrame): Result? {
        val width = frame.width
        val height = frame.height
        if (width <= 0 || height <= 0) return null
        val sampled = subsampleYPlaneTight(frame.yPlane, width, height) ?: return null
        val sampledWidth = (width + 1) / 2
        val sampledHeight = (height + 1) / 2
        val crop = frame.cropRect
        // Map the source-frame crop onto the 2x2-sampled grid: an output
        // pixel belongs to the crop when its source sample does.
        val left = ((crop.left + 1) / 2).coerceIn(0, sampledWidth)
        val top = ((crop.top + 1) / 2).coerceIn(0, sampledHeight)
        val right = ((crop.right + 1) / 2).coerceIn(left, sampledWidth)
        val bottom = ((crop.bottom + 1) / 2).coerceIn(top, sampledHeight)
        if (right <= left || bottom <= top) return null
        val sampledCrop = FrameCrop(left, top, right, bottom)
        val cropped =
            if (sampledCrop.isFullFrame(sampledWidth, sampledHeight)) {
                PackedCrop(sampled, sampledWidth, sampledHeight)
            } else {
                cropPacked(sampled, sampledWidth, sampledCrop) ?: return null
            }
        decodePacked(cropped.bytes, cropped.width, cropped.height, 0, 0, cropped.width, cropped.height)
            ?.let { return it }
        // 1D codes read along one axis only: retry quarter-turned frames
        // transposed. The crop is applied before transposing so the
        // rotated source needs no offset bookkeeping.
        val quarterTurn = frame.rotationDegrees == 90 || frame.rotationDegrees == 270
        if (!quarterTurn) return null
        val transposed = transpose(cropped.bytes, cropped.width, cropped.height)
        return decodePacked(transposed, cropped.height, cropped.width, 0, 0, cropped.height, cropped.width)
    }

    private fun decodePacked(
        bytes: ByteArray,
        dataWidth: Int,
        dataHeight: Int,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
    ): Result? {
        if (width <= 0 || height <= 0) return null
        return try {
            val source = PlanarYUVLuminanceSource(bytes, dataWidth, dataHeight, left, top, width, height, false)
            tryDecode(source)
        } catch (e: IllegalArgumentException) {
            Log.error("QrBarcodeScanner", "packed luminance source rejected", e)
            null
        }
    }

    private fun tryDecode(source: PlanarYUVLuminanceSource): Result? =
        try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
        } catch (_: NotFoundException) {
            null // expected: no code in this frame, not an error
        } catch (e: com.google.zxing.ChecksumException) {
            Log.error("QrBarcodeScanner", "ZXing decode threw", e)
            null
        } catch (e: com.google.zxing.FormatException) {
            Log.error("QrBarcodeScanner", "ZXing decode threw", e)
            null
        } finally {
            try {
                reader.reset()
            } catch (e: IllegalStateException) {
                Log.error("QrBarcodeScanner", "reader.reset() threw", e)
            }
        }

    private class PackedCrop(
        val bytes: ByteArray,
        val width: Int,
        val height: Int,
    )

    /** Extracts [crop] out of a tightly packed full frame, or null if invalid. */
    private fun cropPacked(
        packed: ByteArray,
        frameWidth: Int,
        crop: dev.astatin3.ma.camera.domain.FrameCrop,
    ): PackedCrop? {
        if (crop.width <= 0 || crop.height <= 0) return null
        if (crop.left < 0 || crop.top < 0 || crop.right > frameWidth) return null
        if (crop.top + crop.height > packed.size / frameWidth) return null
        if (crop.isFullFrame(frameWidth, packed.size / frameWidth)) {
            return PackedCrop(packed, frameWidth, packed.size / frameWidth)
        }
        val out = ByteArray(crop.width * crop.height)
        var offset = 0
        for (row in 0 until crop.height) {
            val src = (crop.top + row) * frameWidth + crop.left
            System.arraycopy(packed, src, out, offset, crop.width)
            offset += crop.width
        }
        return PackedCrop(out, crop.width, crop.height)
    }

    /** Rotates a tightly packed luma image a quarter turn (dimensions swap). */
    private fun transpose(
        bytes: ByteArray,
        width: Int,
        height: Int,
    ): ByteArray {
        val out = ByteArray(bytes.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                out[x * height + (height - 1 - y)] = bytes[y * width + x]
            }
        }
        return out
    }
}
