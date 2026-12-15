package dev.astatin3.ma.camera.platform

import android.graphics.Bitmap
import android.graphics.Bitmap.Config
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.domain.PlaneView
import dev.astatin3.ma.camera.domain.Yuv420ToArgb
import dev.astatin3.ma.camera.platform.camera2.AnalysisFrame
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Off-thread Motion-Photo frame copies.
 *
 * The YUV->ARGB conversion is tens of milliseconds per frame at the
 * analysis size (1.2 MP here). Run on the analysis thread it held that
 * thread for most of every frame slot, so the frame source's drop gate
 * starved every other consumer and the Motion-Photo ring only collected a
 * handful of frames per shot. [submit] therefore copies the planes on the
 * caller's thread (bulk row reads, well under a millisecond) and converts
 * plus emits on one shared daemon worker; a copy still in flight drops the
 * next one, because the ring is capped at 8 fps and the worker converts
 * faster than that.
 *
 * A copy owns its own tight plane buffers, so the frame may be closed as
 * soon as [submit] returns. Emitting from the worker never touches the
 * frame again.
 */
internal object MotionFrameCopy {

    private val executor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "MotionFrameCopy").apply { isDaemon = true }
        }

    private val busy = AtomicBoolean(false)

    /** True when a copy was accepted; false when the planes could not be copied. */
    fun submit(frame: AnalysisFrame, emit: (Bitmap, Long, Int) -> Unit): Boolean {
        val copy = FrameCopy.of(frame) ?: return false
        // Latest-wins: a conversion in flight already covers this slot.
        if (!busy.compareAndSet(false, true)) return true
        executor.execute {
            try {
                val bitmap = copy.toBitmap()
                if (bitmap != null) {
                    try {
                        emit(bitmap, copy.timestampNs, copy.rotationDegrees)
                    } catch (e: IllegalStateException) {
                        Log.error("MotionFrameCopy", "emit threw", e)
                    } catch (e: IllegalArgumentException) {
                        Log.error("MotionFrameCopy", "emit threw", e)
                    }
                }
            } finally {
                busy.set(false)
            }
        }
        return true
    }

    /** Tight copies of a frame's three planes; see the class doc for ownership. */
    private class FrameCopy(
        private val y: TightPlane,
        private val u: TightPlane,
        private val v: TightPlane,
        private val width: Int,
        private val height: Int,
        private val chromaWidth: Int,
        private val chromaHeight: Int,
        val rotationDegrees: Int,
        val timestampNs: Long,
    ) {
        fun toBitmap(): Bitmap? {
            val planes = listOf(
                PlaneView(ByteBuffer.wrap(y.bytes), y.rowStride, y.pixelStride, width, height),
                PlaneView(ByteBuffer.wrap(u.bytes), u.rowStride, u.pixelStride, chromaWidth, chromaHeight),
                PlaneView(ByteBuffer.wrap(v.bytes), v.rowStride, v.pixelStride, chromaWidth, chromaHeight),
            )
            val argb = Yuv420ToArgb.convert(planes, width, height) ?: return null
            return Bitmap.createBitmap(argb, width, height, Config.ARGB_8888)
        }

        companion object {
            fun of(frame: AnalysisFrame): FrameCopy? {
                if (frame.width <= 0 || frame.height <= 0 || frame.planes.size < 3) return null
                val chromaWidth = (frame.width + 1) / 2
                val chromaHeight = (frame.height + 1) / 2
                val y = TightPlane.of(frame.planes[0], frame.width, frame.height) ?: return null
                val u = TightPlane.of(frame.planes[1], chromaWidth, chromaHeight) ?: return null
                val v = TightPlane.of(frame.planes[2], chromaWidth, chromaHeight) ?: return null
                return FrameCopy(
                    y, u, v,
                    frame.width, frame.height, chromaWidth, chromaHeight,
                    frame.rotationDegrees, frame.timestampNs,
                )
            }
        }
    }

    /** One plane copied without row padding; [rowStride] is the new tight stride. */
    private class TightPlane(val bytes: ByteArray, val rowStride: Int, val pixelStride: Int) {
        companion object {
            /**
             * Copies [width] samples per row for [height] rows. Only the bytes the
             * samples need are read: the last sample of a row sits at
             * `(width - 1) * pixelStride`, and a plane's buffer frequently ends
             * exactly there (no trailing padding byte), so a full-stride read
             * would reject every real frame.
             */
            fun of(plane: PlaneView, width: Int, height: Int): TightPlane? {
                if (plane.rowStride <= 0 || plane.pixelStride <= 0) return null
                val rowBytes = (width - 1) * plane.pixelStride + 1
                val buffer = plane.buffer.duplicate()
                if (buffer.limit() < (height - 1).toLong() * plane.rowStride + rowBytes) return null
                val out = ByteArray(rowBytes * height)
                for (y in 0 until height) {
                    buffer.position(y * plane.rowStride)
                    buffer.get(out, y * rowBytes, rowBytes)
                }
                return TightPlane(out, rowBytes, plane.pixelStride)
            }
        }
    }
}
