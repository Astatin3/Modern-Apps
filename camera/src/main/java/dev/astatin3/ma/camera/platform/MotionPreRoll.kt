package dev.astatin3.ma.camera.platform

/**
 * One encoded video sample kept for Motion Photo pre-roll: the muxer can write
 * it later exactly as the encoder produced it, so nothing is re-encoded.
 */
internal class PreRollSample(
    val ptsUs: Long,
    val flags: Int,
    val bytes: ByteArray,
)

/**
 * Rolling window of the most recent encoded samples, for a Motion Photo clip
 * that must start before the shutter press.
 *
 * The ring is bounded twice: by the window's duration (a sample older than
 * `capacityUs` behind the newest one is dropped) and by [maxBytes], which the
 * caller reads from the encoder's output format rather than assuming. The
 * newest sample is never dropped, so a single oversized frame still leaves a
 * one-sample ring instead of an empty one.
 */
internal class MotionPreRollRing(
    private val capacityUs: Long,
    private val maxBytes: Int,
) {
    private val samples = ArrayDeque<PreRollSample>()
    private var bytes = 0

    val isEmpty: Boolean get() = samples.isEmpty()
    val size: Int get() = samples.size

    /** Bytes currently held, the number the memory gate must respect. */
    val sizeBytes: Int get() = bytes

    /** Appends [sample] and evicts whatever no longer fits. */
    fun add(sample: PreRollSample) {
        samples.addLast(sample)
        bytes += sample.bytes.size
        while (samples.size > 1 && !fits()) {
            val dropped = samples.removeFirst()
            bytes -= dropped.bytes.size
        }
    }

    private fun fits(): Boolean {
        if (bytes > maxBytes) return false
        val newest = samples.last().ptsUs
        val oldest = samples.first().ptsUs
        return newest - oldest <= capacityUs
    }

    /** Oldest to newest, the order a muxer must write them in. */
    fun snapshot(): List<PreRollSample> = samples.toList()

    /** Drops every held sample; the ring keeps its bounds. */
    fun clear() {
        samples.clear()
        bytes = 0
    }
}

/**
 * How a Motion Photo window splits around the press once pre-roll is on: half
 * buffered before it, half recorded after it.
 *
 * Pure arithmetic so the split is pinned without a camera: the odd millisecond
 * of an odd window goes to the post-roll, and a window too short to split
 * records entirely after the press.
 */
internal object MotionPreRollPolicy {
    private const val MIN_SPLIT_WINDOW_MS = 2

    /** Milliseconds of clip that must exist before the press. */
    fun preRollMs(windowMs: Int): Int = if (windowMs < MIN_SPLIT_WINDOW_MS) 0 else windowMs / MIN_SPLIT_WINDOW_MS

    /** Milliseconds of clip recorded after the press. */
    fun postRollMs(windowMs: Int): Int = windowMs - preRollMs(windowMs)

    /** True when the window has something to buffer before the press. */
    fun buffersBeforePress(windowMs: Int): Boolean = preRollMs(windowMs) > 0

    /**
     * True when [availableBytes] covers [requiredBytes] with the headroom a
     * live encoder needs. A device without it keeps press-start behaviour
     * instead of risking an OOM in the middle of the viewfinder.
     */
    fun hasHeadroom(
        availableBytes: Long,
        requiredBytes: Long,
    ): Boolean = requiredBytes > 0 && availableBytes >= requiredBytes * HEADROOM_FACTOR

    private const val HEADROOM_FACTOR = 2L
}
