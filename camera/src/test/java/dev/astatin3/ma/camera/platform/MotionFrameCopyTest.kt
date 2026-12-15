package dev.astatin3.ma.camera.platform

import android.graphics.Bitmap
import dev.astatin3.ma.camera.domain.FrameCrop
import dev.astatin3.ma.camera.domain.PlaneView
import dev.astatin3.ma.camera.platform.camera2.AnalysisFrame
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * [MotionFrameCopy] through a synthetic Camera2 frame: the copy must accept a
 * frame whose planes carry row padding and semi-planar chroma (a full-stride
 * read rejects every real frame — the Motion-Photo ring then stays empty and
 * the shot saves as a plain still), and the worker must emit the right colours.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class MotionFrameCopyTest {

    /** Y plane with padding bytes between rows; U/V interleaved with junk. */
    private class PaddedFrame(
        private val w: Int,
        private val h: Int,
        y: Byte,
    ) : AnalysisFrame {
        override val width get() = w
        override val height get() = h
        override val timestampNs: Long = 7L
        override val rotationDegrees: Int = 0
        override val cropRect: FrameCrop = FrameCrop.fullFrame(w, h)

        private val chromaWidth = (w + 1) / 2
        private val chromaHeight = (h + 1) / 2
        private val yRowStride = w + 3
        private val chromaRowStride = chromaWidth * 2

        override val yPlane: PlaneView = run {
            val bytes = ByteArray(yRowStride * h)
            for (row in 0 until h) {
                for (col in 0 until w) bytes[row * yRowStride + col] = y
                // Padding bytes sit past each row's samples.
                for (col in w until yRowStride) bytes[row * yRowStride + col] = 0x7F
            }
            PlaneView(ByteBuffer.wrap(bytes), yRowStride, 1, w, h)
        }

        override val planes: List<PlaneView> =
            listOf(
                yPlane,
                PlaneView(
                    ByteBuffer.wrap(ByteArray(chromaRowStride * chromaHeight) { if (it % 2 == 0) 128.toByte() else 0x55.toByte() }),
                    chromaRowStride, 2, w, h,
                ),
                PlaneView(
                    ByteBuffer.wrap(ByteArray(chromaRowStride * chromaHeight) { if (it % 2 == 0) 128.toByte() else 0x55.toByte() }),
                    chromaRowStride, 2, w, h,
                ),
            )

        override fun close() {}
    }

    @Test fun emitsDisplayableBitmapFromPaddedSemiPlanarFrame() {
        val latch = CountDownLatch(1)
        var bitmap: Bitmap? = null
        val accepted = MotionFrameCopy.submit(PaddedFrame(4, 4, 16)) { bmp, ts, rot ->
            bitmap = bmp
            assertEquals(7L, ts)
            assertEquals(0, rot)
            latch.countDown()
        }
        assertTrue(accepted, "a padded semi-planar frame must be accepted")
        assertTrue(latch.await(5, TimeUnit.SECONDS), "worker must emit a frame")
        val out = assertNotNull(bitmap)
        assertEquals(4, out.width)
        assertEquals(4, out.height)
        // y=16, neutral chroma: limited-range black, and padding (0x7F) must
        // not leak into any pixel.
        for (y in 0 until out.height) for (x in 0 until out.width) {
            assertEquals(0xFF000000.toInt(), out.getPixel(x, y), "pixel ($x, $y)")
        }
    }
}
