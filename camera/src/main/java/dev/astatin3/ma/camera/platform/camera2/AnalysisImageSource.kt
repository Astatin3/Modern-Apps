package dev.astatin3.ma.camera.platform.camera2

import android.graphics.ImageFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.view.Surface
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.domain.FrameCrop
import dev.astatin3.ma.camera.domain.PlaneView
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

/**
 * Static per-source metadata an [AnalysisImageSource] needs to stamp
 * each frame with its display rotation: the lens's sensor orientation
 * and facing (from the characteristics snapshot) plus a live supplier
 * of the current display rotation in degrees (0/90/180/270), read per
 * frame because the display rotates while a session lives.
 */
data class AnalysisFrameMetadata(
    val sensorOrientationDegrees: Int = 0,
    val lensFacing: dev.astatin3.ma.camera.domain.LensFacing? = null,
    val displayRotationDegrees: () -> Int = { 0 },
)

/**
 * One analysis frame as plane views. The buffers are borrowed: they are only
 * valid until [close], consumers must read them synchronously during the
 * delivery call and retain nothing. A sensor-oriented bitmap is available
 * via [toBitmapFromPlanes].
 *
 * [rotationDegrees] is the CameraX `imageInfo.rotationDegrees`
 * equivalent, computed from the source's [AnalysisFrameMetadata] via
 * [dev.astatin3.ma.camera.domain.AnalysisRotation]; [cropRect] is the
 * full frame (the analysis stream applies no scaler crop of its own),
 * the honest equivalent of a full-frame `ImageProxy.cropRect`.
 */
interface AnalysisFrame : AutoCloseable {
    val width: Int
    val height: Int
    val timestampNs: Long

    /** Clockwise degrees to rotate this sensor frame to display-upright. */
    val rotationDegrees: Int

    /** Crop of this frame in its own coordinates (full frame today). */
    val cropRect: dev.astatin3.ma.camera.domain.FrameCrop

    /** Plane 0 (Y in YUV_420_888), the only plane the cheap consumers read. */
    val yPlane: PlaneView

    /** All planes, in format order. */
    val planes: List<PlaneView>
}

/** Synchronous plane consumer; see the lifetime contract on [AnalysisFrame]. */
fun interface AnalysisConsumer {
    fun onFrame(frame: AnalysisFrame)
}

/**
 * Converts this frame to a sensor-oriented `Bitmap` via the pure
 * [dev.astatin3.ma.camera.domain.Yuv420ToArgb] math (BT.601 limited
 * range, strides honoured, no rotation, no crop — the same orientation
 * contract `ImageProxy.toBitmap()` hands the bitmap consumers). Must be
 * called synchronously while the frame is open; the caller owns the
 * returned bitmap. Null when the planes cannot describe a full frame.
 * Rotation/crop travel separately on the frame ([AnalysisFrame.rotationDegrees],
 * [AnalysisFrame.cropRect]), exactly as CameraX carries them on
 * `ImageProxy.imageInfo`/`cropRect`.
 */
fun AnalysisFrame.toBitmapFromPlanes(): android.graphics.Bitmap? {
    val argb =
        dev.astatin3.ma.camera.domain.Yuv420ToArgb
            .convert(planes, width, height)
            ?: return null
    return android.graphics.Bitmap.createBitmap(
        argb,
        width,
        height,
        android.graphics.Bitmap.Config.ARGB_8888,
    )
}

/**
 * Testable handle over a YUV analysis output (an `ImageReader` in the real
 * driver). The session adds [surface] as a capture-session output alongside
 * preview/still and includes it in the repeating request targets; frames
 * arrive through the consumer given at creation. Mirrors [RingOutput].
 */
interface AnalysisOutput : AutoCloseable {
    val surface: Surface

    override fun close()
}

/**
 * The drop policy, isolated from Android so it is unit-testable: at most one
 * frame is in flight to the consumer. A frame that arrives while the consumer
 * is busy is dropped (and counted) instead of queued — analysis consumers
 * want the latest frame, never a backlog of stale ones. This mirrors
 * `acquireLatestImage()` semantics one level up, where the count is visible.
 */
class FrameDropGate {
    private val busy = AtomicBoolean(false)
    private val dropped = AtomicLong(0)
    private val delivered = AtomicLong(0)

    val droppedFrames: Long get() = dropped.get()
    val deliveredFrames: Long get() = delivered.get()
    val isBusy: Boolean get() = busy.get()

    /** Claims the single in-flight slot; false means this frame must drop. */
    fun tryBeginDelivery(): Boolean {
        if (!busy.compareAndSet(false, true)) {
            dropped.incrementAndGet()
            return false
        }
        delivered.incrementAndGet()
        return true
    }

    fun endDelivery() {
        busy.set(false)
    }

    /** Counts a frame dropped before delivery was even attempted. */
    fun recordDrop() {
        dropped.incrementAndGet()
    }
}

/**
 * Hands frames to [consumer] on [executor] under [gate]'s drop policy. The
 * frame stays open while the consumer runs and is closed on every path —
 * an unclosed ImageReader image exhausts the reader's image pool and stalls
 * the stream, the same failure mode as an unclosed CameraX proxy.
 *
 * Delivery is fenced against teardown ([seal]): the consumer call holds
 * [FrameDeliveryFence]'s lock and sealing takes it, so the reader cannot
 * free an image under a running consumer. A task that loses the race is not
 * consumed; it only closes its frame.
 */
class AnalysisFrameDispatcher(
    private val consumer: AnalysisConsumer,
    private val executor: Executor,
    val gate: FrameDropGate = FrameDropGate(),
) {
    internal val fence = FrameDeliveryFence()

    /** Returns true when the frame was accepted for delivery. */
    fun dispatch(frame: AnalysisFrame): Boolean {
        if (!gate.tryBeginDelivery()) {
            closeQuietly(frame)
            return false
        }
        return try {
            executor.execute {
                if (!fence.enter()) {
                    // Teardown sealed the source before this task ran: never
                    // hand the consumer a frame it cannot hold open, but the
                    // acquired image still has to be closed.
                    closeQuietly(frame)
                    gate.endDelivery()
                    return@execute
                }
                try {
                    consumer.onFrame(frame)
                } catch (e: IllegalStateException) {
                    Log.error("AnalysisImageSource", "consumer threw", e)
                } catch (e: IllegalArgumentException) {
                    Log.error("AnalysisImageSource", "consumer threw", e)
                } finally {
                    closeQuietly(frame)
                    fence.exit()
                    gate.endDelivery()
                }
            }
            true
        } catch (e: RejectedExecutionException) {
            gate.endDelivery()
            gate.recordDrop()
            closeQuietly(frame)
            false
        }
    }

    /**
     * Blocks until an in-flight [AnalysisConsumer.onFrame] returns, then
     * refuses every later delivery (a queued task closes its frame without
     * invoking the consumer). Teardown calls this before closing the reader,
     * so no image is freed under a consumer.
     */
    internal fun seal() = fence.seal()

    private fun closeQuietly(frame: AnalysisFrame) {
        try {
            frame.close()
        } catch (e: IllegalStateException) {
            Log.error("AnalysisImageSource", "frame close threw", e)
        }
    }
}

/**
 * The teardown/dispatch ordering gate, kept free of Android types so the
 * ordering is unit-testable on a plain JVM.
 *
 * [enter] takes an exclusive lock that the dispatcher holds across the
 * consumer call; [seal] acquires the same lock, so it returns only once the
 * in-flight consumer has finished (or immediately when none is running) and
 * every later [enter] is refused. Losing entries must still close their own
 * frame — [seal] never touches frames.
 */
internal class FrameDeliveryFence {
    private val lock = ReentrantLock()
    private var sealed = false

    /** Locks the fence for one consumer call; false (lock released) once sealed. */
    fun enter(): Boolean {
        lock.lock()
        if (sealed) {
            lock.unlock()
            return false
        }
        return true
    }

    fun exit() {
        lock.unlock()
    }

    fun seal() {
        lock.lock()
        try {
            sealed = true
        } finally {
            lock.unlock()
        }
    }
}

/** [AnalysisFrame] over a Camera2 [Image]; duplicates buffers so position state is private. */
private class ImageAnalysisFrame(
    private val image: Image,
    private val metadata: AnalysisFrameMetadata,
) : AnalysisFrame {
    override val width: Int = image.width
    override val height: Int = image.height
    override val timestampNs: Long = image.timestamp

    override val rotationDegrees: Int
        get() =
            dev.astatin3.ma.camera.domain.AnalysisRotation.rotationDegrees(
                metadata.sensorOrientationDegrees,
                metadata.displayRotationDegrees(),
                metadata.lensFacing,
            )

    override val cropRect: FrameCrop = FrameCrop.fullFrame(width, height)

    override val planes: List<PlaneView> =
        image.planes.map { plane ->
            PlaneView(
                buffer = plane.buffer.duplicate(),
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
                width = width,
                height = height,
            )
        }

    override val yPlane: PlaneView get() = planes[0]

    override fun close() {
        image.close()
    }
}

/**
 * Camera2 migration Phase 3: an `ImageReader` (YUV_420_888) analysis source.
 *
 * The listener uses `acquireLatestImage()`: when the HAL delivers faster
 * than the consumer drains, intermediate images are discarded by the reader
 * itself, and any image that still arrives while [FrameDropGate] reports the
 * consumer busy is closed immediately and counted in [droppedFrames]. Frames
 * are never queued — a stale analysis frame has no value to luma or motion
 * consumers, and queueing would only add latency to the latest one.
 *
 * Teardown ordering: [close] seals the dispatcher before closing the reader,
 * so an in-flight consumer finishes while its image is still open. Images
 * that arrive after the seal are never acquired; a delivery whose executor
 * task lost the race is closed exactly once without reaching the consumer.
 *
 * Ownership: whoever constructs this owns it and must call [close] when the
 * session ends. The reader's [surface] is the capture-session target.
 */
class AnalysisImageSource(
    width: Int,
    height: Int,
    maxImages: Int = DEFAULT_MAX_IMAGES,
    handler: Handler,
    executor: Executor,
    consumer: AnalysisConsumer,
    private val metadata: AnalysisFrameMetadata = AnalysisFrameMetadata(),
    /** Executor this source owns (shut down by [close]); null when borrowed. */
    private val ownedExecutor: java.util.concurrent.ExecutorService? = null,
) : AnalysisOutput {
    private val reader: ImageReader =
        ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, maxImages)
    private val dispatcher = AnalysisFrameDispatcher(consumer, executor)

    override val surface: Surface get() = reader.surface

    /** Frames dropped because the consumer was busy (see [FrameDropGate]). */
    val droppedFrames: Long get() = dispatcher.gate.droppedFrames
    val deliveredFrames: Long get() = dispatcher.gate.deliveredFrames

    init {
        reader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, handler)
    }

    private fun onImageAvailable(reader: ImageReader) {
        // Acquire and build the frame under the fence: once close() seals,
        // the reader may free its buffers, so an image must not be picked up
        // (or read into a frame) after that point.
        if (!dispatcher.fence.enter()) return
        try {
            val image =
                try {
                    reader.acquireLatestImage()
                } catch (e: IllegalStateException) {
                    Log.error("AnalysisImageSource", "acquireLatestImage threw", e)
                    null
                } ?: return
            dispatcher.dispatch(ImageAnalysisFrame(image, metadata))
        } finally {
            dispatcher.fence.exit()
        }
    }

    override fun close() {
        // Waits for the running consumer (and any listener critical section)
        // before the reader frees image buffers those threads may be reading.
        dispatcher.seal()
        try {
            reader.setOnImageAvailableListener(null, null)
        } catch (e: IllegalStateException) {
            Log.error("AnalysisImageSource", "clearing listener threw", e)
        }
        reader.close()
        ownedExecutor?.shutdown()
    }

    companion object {
        const val DEFAULT_MAX_IMAGES: Int = 3
    }
}
