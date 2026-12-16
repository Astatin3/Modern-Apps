package dev.astatin3.ma.camera.platform

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Bundle
import android.view.Surface
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.domain.CaptureRotation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * A take that starts from the pre-roll ring instead of the press.
 *
 * [write] is called on the encoder's drain thread with the encoder's own
 * buffers, already rebased so the clip starts at zero; [finish] runs on the
 * recorder's finalize thread and blocks until the muxer is closed.
 */
internal interface MotionPreRollTake {
    /** Completes once the first sample (buffered or live) is muxed. */
    suspend fun awaitFirstSample(timeoutMillis: Long): Boolean

    /** True when the clip starts in the ring, before the press. */
    val bufferedBeforePress: Boolean

    /** Samples the muxer has written, for the empty-take check. */
    val writtenSamples: Int

    /** Closes the muxer and returns the file, or null when nothing was written. */
    fun finish(): File?

    /** Abandons the take and deletes its file. */
    fun discard()
}

/** What a Motion Photo take needs from a running pre-roll encoder. */
internal interface MotionPreRollSource {
    val isRunning: Boolean

    /** Hands the ring to a new muxer; null when the encoder has no format yet. */
    fun takeOver(
        file: File,
        orientationDegrees: Int,
    ): MotionPreRollTake?
}

/**
 * The Motion Photo encoder kept running while Motion Photo is enabled with
 * pre-roll on: it encodes the live preview into a [MotionPreRollRing] and,
 * on a press, hands that ring to a muxer and keeps feeding it until the take
 * ends. Nothing is re-encoded and the preview session is never torn down.
 *
 * The ring's byte cap comes from the encoder's own output format when the
 * device reports one, and from the plan's bitrate otherwise, so a long window
 * on a high bitrate cannot grow without bound.
 */
internal class MotionPreRollEncoder(
    private val surface: Surface,
    private val plan: RecordingPlan,
    private val windowMs: Int,
    private val orientationDegrees: Int,
) : MotionPreRollSource {
    private val lock = Any()
    private var codec: MediaCodec? = null
    private var drainThread: Thread? = null

    @Volatile private var running = false
    private var format: MediaFormat? = null
    private var take: MotionPreRollTakeImpl? = null
    private var ring = MotionPreRollRing(capacityUs = ringWindowUs(), maxBytes = plannedBytes())

    @Volatile override var isRunning: Boolean = false
        private set

    /** Newest sync sample the ring holds, so a take can start at a keyframe. */
    private var lastSyncUs = -1L

    /** Starts the encoder and its drain thread; false when the codec refuses. */
    fun start(): Boolean {
        if (isRunning) return true
        val created =
            try {
                MediaCodec.createEncoderByType(plan.mime).apply {
                    configure(
                        MotionPhotoEncoderSurface.videoFormat(plan).apply {
                            // A one-second backstop; the ring requests a sync
                            // frame far more often (see drain).
                            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEYFRAME_BACKSTOP_S)
                        },
                        null,
                        null,
                        MediaCodec.CONFIGURE_FLAG_ENCODE,
                    )
                    setInputSurface(surface)
                    start()
                }
            } catch (e: Exception) {
                Log.status("MotionPreRoll", "pre-roll encoder unavailable", e)
                return false
            }
        synchronized(lock) { codec = created }
        running = true
        isRunning = true
        drainThread =
            Thread({ drain(created) }, "MotionPreRollDrain").apply {
                priority = Thread.NORM_PRIORITY
                start()
            }
        return true
    }

    override fun takeOver(
        file: File,
        orientationDegrees: Int,
    ): MotionPreRollTake? {
        // The snapshot, the ring clear and the take's first frame spread
        // happen under one lock, so no sample is lost at the join.
        synchronized(lock) {
            val format = format ?: return null
            val snapshotted = ring.snapshot()
            val buffered =
                if (snapshotted.isEmpty()) {
                    // Pressed before the encoder produced its first frame: the
                    // take still opens, starting at the press.
                    emptyList()
                } else {
                    val newest = snapshotted.last().ptsUs
                    val target = newest - preRollUs()
                    // Start one window back at a keyframe: the sync sample
                    // closest to it, so the clip starts within half a keyframe
                    // interval of the target. Earlier samples are undecodable.
                    val syncs =
                        snapshotted.filter {
                            it.flags and MediaCodec.BUFFER_FLAG_SYNC_FRAME != 0
                        }
                    val pick =
                        syncs.minByOrNull { kotlin.math.abs(it.ptsUs - target) }
                            ?: snapshotted.first()
                    snapshotted.drop(snapshotted.indexOfFirst { it.ptsUs == pick.ptsUs })
                }
            val spanUs = if (buffered.size > 1) buffered.last().ptsUs - buffered.first().ptsUs else 0L
            Log.status(
                "MotionPreRoll",
                "take buffered=${buffered.size} bufferedUs=$spanUs sampled=${snapshotted.size}",
            )
            val created =
                try {
                    MotionPreRollTakeImpl(
                        file = file,
                        format = format,
                        orientationDegrees = orientationDegrees,
                        buffered = buffered,
                        windowUs = windowMs.toLong() * MICROS_PER_MILLI,
                        postRollUs = MotionPreRollPolicy.postRollMs(windowMs).toLong() * MICROS_PER_MILLI,
                        onFinished = { ended ->
                            synchronized(lock) {
                                if (take === ended) take = null
                                ring.clear()
                            }
                        },
                    )
                } catch (e: Exception) {
                    Log.error("MotionPreRoll", "pre-roll take could not open a muxer", e)
                    return null
                }
            take = created
            ring.clear()
            return created
        }
    }

    /** Stops the encoder and drops the ring; safe to call twice. */
    fun release() {
        val codec =
            synchronized(lock) {
                running = false
                isRunning = false
                take?.discard()
                take = null
                ring.clear()
                this.codec.also { this.codec = null }
            }
        codec ?: return
        runCatching { codec.signalEndOfInputStream() }
        drainThread?.let { runCatching { it.join(DRAIN_JOIN_MS) } }
        drainThread = null
        runCatching { codec.stop() }
        runCatching { codec.release() }
    }

    private fun drain(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (running) {
            val index =
                try {
                    codec.dequeueOutputBuffer(info, DRAIN_POLL_US)
                } catch (_: IllegalStateException) {
                    return
                }
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val output = codec.outputFormat
                    synchronized(lock) {
                        format = output
                        ring =
                            MotionPreRollRing(
                                capacityUs = ringWindowUs(),
                                maxBytes = formatBytes(output) ?: plannedBytes(),
                            )
                    }
                    // Hold a sync frame in the ring from the very start, so a
                    // press right after enabling still begins at a keyframe.
                    requestSync(codec)
                }
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)
                    if (info.size > 0 && buffer != null) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size)
                        buffer.get(bytes)
                        // The lock covers the take/ring choice and the write,
                        // so a sample cannot slip between a take's ring flush
                        // and its first live frame.
                        val needsSync =
                            synchronized(lock) {
                                val active = take
                                if (active != null) {
                                    active.write(bytes, info.presentationTimeUs, info.flags)
                                    false
                                } else {
                                    ring.add(
                                        PreRollSample(
                                            ptsUs = info.presentationTimeUs,
                                            flags = info.flags,
                                            bytes = bytes,
                                        ),
                                    )
                                    if (info.flags and MediaCodec.BUFFER_FLAG_SYNC_FRAME != 0) {
                                        lastSyncUs = info.presentationTimeUs
                                        false
                                    } else {
                                        // Keep a keyframe no older than half
                                        // the window, or the ring has none at all.
                                        lastSyncUs < 0 ||
                                            lastSyncUs < info.presentationTimeUs - syncSpacingUs()
                                    }
                                }
                            }
                        if (needsSync) requestSync(codec)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private fun preRollUs(): Long = MotionPreRollPolicy.preRollMs(windowMs).toLong() * MICROS_PER_MILLI

    /** The ring keeps two windows, so a keyframe a full window back is there. */
    private fun ringWindowUs(): Long = preRollUs() * 2

    private fun syncSpacingUs(): Long = (preRollUs() / 2).coerceAtLeast(MIN_SYNC_SPACING_US)

    private fun requestSync(codec: MediaCodec) {
        runCatching {
            codec.setParameters(
                Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) },
            )
        }
    }

    /**
     * Ring cap when the device does not publish one: the plan's bitrate over
     * the buffered window, tripled for keyframe spikes.
     */
    private fun plannedBytes(): Int = estimateBytes(plan, windowMs)

    private fun formatBytes(format: MediaFormat): Int? =
        if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            // An encoder's input size is a per-frame upper bound; a window of
            // frames at the plan's rate cannot exceed it times the frame count.
            val perFrame = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            val frames = ringWindowUs() * plan.fps / MICROS_PER_SECOND + 1
            (perFrame.toLong() * frames).coerceAtLeast(MIN_RING_BYTES.toLong()).toInt()
        } else {
            null
        }

    internal companion object {
        private const val KEYFRAME_BACKSTOP_S = 1
        private const val MIN_SYNC_SPACING_US = 50_000L

        /** Ring cap the encoder will use before the device publishes a format. */
        internal fun estimateBytes(
            plan: RecordingPlan,
            windowMs: Int,
        ): Int {
            val bytesPerSecond = plan.tier.baseBitrateBps / BITS_PER_BYTE
            val windowBytes =
                bytesPerSecond.toLong() * MotionPreRollPolicy.preRollMs(windowMs) / MILLIS_PER_SECOND
            return (windowBytes * HEADROOM).coerceAtLeast(MIN_RING_BYTES.toLong()).toInt()
        }

        const val MICROS_PER_MILLI = 1_000L
        const val MICROS_PER_SECOND = 1_000_000L
        const val MILLIS_PER_SECOND = 1_000L
        const val BITS_PER_BYTE = 8
        const val HEADROOM = 3L
        const val MIN_RING_BYTES = 64 * 1024
        const val DRAIN_POLL_US = 10_000L
        const val DRAIN_JOIN_MS = 500L
    }
}

/**
 * One muxer fed from the pre-roll ring and then the live encoder.
 *
 * The buffered samples are written first, rebased to the oldest one so the
 * clip starts at zero; live samples continue on the same base, so the clip is
 * one continuous timeline across the press.
 */
private class MotionPreRollTakeImpl(
    private val file: File,
    format: MediaFormat,
    orientationDegrees: Int,
    buffered: List<PreRollSample>,
    private val windowUs: Long,
    private val postRollUs: Long,
    private val onFinished: (MotionPreRollTakeImpl) -> Unit,
) : MotionPreRollTake {
    private val lock = Any()
    private val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val track: Int
    private var basePtsUs = -1L
    private var pressOffsetUs = 0L
    private var closed = false
    private val firstSample = CompletableDeferred<Unit>()

    override val bufferedBeforePress: Boolean = buffered.isNotEmpty()

    @Volatile override var writtenSamples: Int = 0
        private set

    init {
        muxer.setOrientationHint(CaptureRotation.normalize(orientationDegrees))
        track = muxer.addTrack(format)
        muxer.start()
        if (buffered.isNotEmpty()) {
            basePtsUs = buffered.first().ptsUs
            pressOffsetUs = buffered.last().ptsUs - buffered.first().ptsUs
        }
        buffered.forEach { write(it.bytes, it.ptsUs, it.flags) }
    }

    override suspend fun awaitFirstSample(timeoutMillis: Long): Boolean =
        withTimeoutOrNull(timeoutMillis) { firstSample.await() } != null

    fun write(
        bytes: ByteArray,
        ptsUs: Long,
        flags: Int,
    ) {
        synchronized(lock) {
            if (closed) return
            if (basePtsUs < 0) basePtsUs = ptsUs
            // The clip ends a post-roll after the press, whatever the stop
            // latency: samples past the window's end are dropped, not muxed.
            val capUs = if (bufferedBeforePress) pressOffsetUs + postRollUs else windowUs
            if (ptsUs - basePtsUs > capUs) return
            val adjusted =
                MediaCodec.BufferInfo().apply {
                    set(0, bytes.size, maxOf(0L, ptsUs - basePtsUs), flags)
                }
            runCatching { muxer.writeSampleData(track, java.nio.ByteBuffer.wrap(bytes), adjusted) }
                .onSuccess {
                    writtenSamples++
                    firstSample.complete(Unit)
                }
        }
    }

    override fun finish(): File? {
        val written =
            synchronized(lock) {
                if (closed) return null
                closed = true
                writtenSamples
            }
        runCatching { muxer.stop() }.onFailure { Log.error("MotionPreRoll", "muxer stop failed", it) }
        runCatching { muxer.release() }
        onFinished(this)
        return if (written > 0) file else null
    }

    override fun discard() {
        synchronized(lock) {
            if (closed) return
            closed = true
        }
        runCatching { muxer.stop() }
        runCatching { muxer.release() }
        file.delete()
        onFinished(this)
    }
}
