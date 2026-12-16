package dev.astatin3.ma.camera.platform

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.view.Surface
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.platform.camera2.Camera2Session
import dev.astatin3.ma.camera.platform.camera2.RecordingSessionOwnership
import dev.astatin3.ma.camera.platform.camera2.SessionState
import java.io.File

/**
 * Motion Photo without a recording camera session: the live preview session
 * owns one persistent encoder-input surface (`MediaCodec.createPersistentInputSurface`)
 * and lists it as a configure-time target while Motion Photo is enabled.
 * Idle takes run no codec, muxer or consumer; a press attaches a codec to
 * the surface and adds the target to the preview repeating request, so the
 * viewfinder keeps streaming and the camera is never torn down.
 */
internal object MotionPhotoEncoderSurface {

    private const val I_FRAME_INTERVAL_SEC = 1

    /** Video format shared by sizing and the per-take encoder. */
    fun videoFormat(plan: RecordingPlan): MediaFormat =
        MediaFormat.createVideoFormat(plan.mime, plan.tier.width, plan.tier.height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, plan.tier.baseBitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, plan.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SEC)
        }

    /**
     * Creates the persistent surface and sizes its BufferQueue to the plan
     * by briefly starting a transient encoder against it. The codec is
     * released before returning; the surface keeps its geometry for the
     * camera session configure that follows. Returns null on any failure
     * (the caller falls back to the engine-owned session).
     */
    fun create(plan: RecordingPlan): Surface? {
        var surface: Surface? = null
        var codec: MediaCodec? = null
        return try {
            surface = MediaCodec.createPersistentInputSurface()
            codec = MediaCodec.createEncoderByType(plan.mime)
            codec.configure(
                videoFormat(plan),
                null,
                null,
                MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            codec.setInputSurface(surface)
            // Starting the transient codec applies the format's dimensions
            // to the persistent surface's BufferQueue, which Camera2 reads
            // when it configures the stream.
            codec.start()
            surface
        } catch (e: Exception) {
            Log.status("MotionPhoto", "persistent encoder surface setup failed", e)
            runCatching { surface?.release() }
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }
}

/**
 * What a stop request should do to a Motion Photo take, derived from its
 * phase so stop-during-start discards instead of saving a partial clip and
 * a second stop is a no-op.
 */
internal enum class MotionPhotoStopAction {
    CANCEL_START,
    WAIT_FOR_START,
    STOP_STREAMING,
    NONE,
}

/** Pure phase machine for one in-session Motion Photo take. */
internal class MotionPhotoTakeLifecycle {
    enum class Phase { IDLE, STARTING, STREAMING, STOPPING, FINISHED }

    var phase: Phase = Phase.IDLE
        private set
    var stopRequested: Boolean = false
        private set

    /** Claims the take before encoder/session setup; false after a stop or finish. */
    fun beginStart(): Boolean {
        if (phase != Phase.IDLE || stopRequested) return false
        phase = Phase.STARTING
        return true
    }

    /** Marks the request as streaming; false when a stop arrived first. */
    fun markStreaming(): Boolean {
        if (phase != Phase.STARTING || stopRequested) return false
        phase = Phase.STREAMING
        return true
    }

    /** Records a stop and reports what the caller must do. */
    fun requestStop(): MotionPhotoStopAction {
        if (phase == Phase.FINISHED) return MotionPhotoStopAction.NONE
        if (stopRequested) return MotionPhotoStopAction.NONE
        stopRequested = true
        return when (phase) {
            Phase.IDLE -> MotionPhotoStopAction.CANCEL_START
            Phase.STARTING -> MotionPhotoStopAction.WAIT_FOR_START
            Phase.STREAMING -> {
                phase = Phase.STOPPING
                MotionPhotoStopAction.STOP_STREAMING
            }
            Phase.STOPPING, Phase.FINISHED -> MotionPhotoStopAction.NONE
        }
    }

    /** Terminal transition; false when already finished. */
    fun markFinished(): Boolean {
        if (phase == Phase.FINISHED) return false
        phase = Phase.FINISHED
        return true
    }
}

/**
 * One Motion Photo take running inside the already-streaming preview
 * session. [start] (background) sets up the encoder and muxer, attaches the
 * codec to the session's persistent input surface and asks the session to
 * add the target. [stop] either discards a take that never streamed, or
 * drops the target and finalizes/evaluates the MP4 off the main thread.
 *
 * The take never calls [Camera2RecordingCore] with an engine-owned session:
 * the preview session stays open and streaming throughout.
 */
internal class SessionMotionPhotoRecorder(
    internal val session: Camera2Session,
    private val inputSurface: Surface,
    private val config: CustomRecordingConfig,
    private val outputFile: File,
    private val initialBitrateBps: Int,
    private val onStreaming: () -> Unit,
    private val onFinalized: (VideoRecordingOutcome) -> Unit,
    private val onDiscarded: () -> Unit,
    private val onRetryLegacy: () -> Unit,
    /** The idle pre-roll encoder, when Motion Photo is buffering before the press. */
    private val preRoll: MotionPreRollSource? = null,
) {
    private val lock = Any()
    private val lifecycle = MotionPhotoTakeLifecycle()
    /** False once the preview session is gone; a retry must not reopen it. */
    internal val sessionUsable: Boolean get() = session.state != SessionState.CLOSED
    private val core = Camera2RecordingCore(
        config = config,
        initialBitrateBps = { initialBitrateBps },
        ownership = RecordingSessionOwnership.EXTERNALLY_OWNED,
        persistentInputSurface = inputSurface,
    )

    /** The muxer fed from the pre-roll ring, when this take started buffered. */
    @Volatile private var preRollTake: MotionPreRollTake? = null

    /**
     * True when this take begins in the pre-roll ring, so only the part after
     * the press still has to be recorded.
     */
    val bufferedBeforePress: Boolean get() = preRollTake?.bufferedBeforePress == true

    /** Completes when the take's first frame is muxed (see [awaitFirstVideoSample]). */
    private val firstVideoSample = kotlinx.coroutines.CompletableDeferred<Unit>()

    init {
        core.onFirstVideoSample = { firstVideoSample.complete(Unit) }
    }

    /**
     * Suspends until the take has muxed its first frame, or [timeoutMillis]
     * passes. False means nothing was encoded (the take is then discarded).
     */
    suspend fun awaitFirstVideoSample(timeoutMillis: Long): Boolean =
        preRollTake?.awaitFirstSample(timeoutMillis)
            ?: (kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) {
                firstVideoSample.await()
            } != null)

    /** Runs on a background dispatcher. */
    fun start() {
        val proceed = synchronized(lock) { lifecycle.beginStart() }
        if (!proceed) {
            finishDiscarded()
            return
        }
        // Pre-roll: the frames before the press are already encoded, so the
        // take only opens a muxer on the ring and keeps the same encoder
        // feeding it. The session's encoder target is already attached.
        preRoll?.takeOver(outputFile, config.orientationDegrees)?.let { buffered ->
            startPreRollTake(buffered)
            return
        }
        try {
            val prepared = core.prepareEncoderSurface()
                ?: error("encoder surface unavailable")
            check(prepared === inputSurface) { "encoder did not attach to the session surface" }
            core.setupMuxerAndAudio(outputFile, config.orientationDegrees)
            core.startVideoCodec()
            core.startDrain()
        } catch (e: Exception) {
            if (synchronized(lock) { lifecycle.stopRequested }) {
                finishDiscarded()
            } else {
                finishWithFallback(e)
            }
            return
        }
        if (synchronized(lock) { lifecycle.stopRequested }) {
            finishDiscarded()
            return
        }
        session.startMotionPhotoRecording(
            onStreaming = {
                val streaming = synchronized(lock) { lifecycle.markStreaming() }
                if (streaming) {
                    core.markSessionStreaming()
                    onStreaming()
                } else {
                    session.stopMotionPhotoRecording { finishDiscarded() }
                }
            },
            onFailed = { message ->
                if (synchronized(lock) { lifecycle.stopRequested }) {
                    finishDiscarded()
                } else {
                    finishWithFallback(IllegalStateException(message))
                }
            },
        )
    }

    private fun startPreRollTake(buffered: MotionPreRollTake) {
        preRollTake = buffered
        if (synchronized(lock) { lifecycle.stopRequested }) {
            finishDiscarded()
            return
        }
        session.startMotionPhotoRecording(
            onStreaming = {
                val streaming = synchronized(lock) { lifecycle.markStreaming() }
                if (streaming) {
                    onStreaming()
                } else {
                    finishDiscarded()
                }
            },
            onFailed = { message ->
                if (synchronized(lock) { lifecycle.stopRequested }) {
                    finishDiscarded()
                } else {
                    finishWithFallback(IllegalStateException(message))
                }
            },
        )
    }

    /** Safe from the main thread at any point; idempotent. */
    fun stop() {
        val action = synchronized(lock) { lifecycle.requestStop() }
        when (action) {
            MotionPhotoStopAction.CANCEL_START -> finishDiscarded()
            MotionPhotoStopAction.WAIT_FOR_START -> Unit
            MotionPhotoStopAction.STOP_STREAMING ->
                if (preRollTake != null) {
                    finalizePreRollTake()
                } else {
                    session.stopMotionPhotoRecording { finalizeStreaming() }
                }
            MotionPhotoStopAction.NONE -> Unit
        }
    }

    private fun finalizePreRollTake() {
        val buffered = preRollTake ?: return
        Thread({
            val file = buffered.finish()
            val validation = file?.let { Camera2VideoRecordingEngine.validateOutput(it) }
            val error =
                when {
                    file == null || validation == null ->
                        IllegalStateException("pre-roll take wrote no frames")
                    validation.readable && validation.hasVideoTrack -> null
                    else ->
                        IllegalStateException(
                            "pre-roll clip invalid (tracks=${validation.trackCount} " +
                                "video=${validation.hasVideoTrack} durationUs=${validation.durationUs})",
                        )
                }
            if (!synchronized(lock) { lifecycle.markFinished() }) return@Thread
            if (error != null) {
                outputFile.delete()
                Log.error("MotionPhoto", "pre-roll motion photo finalize failed", error)
            } else {
                Log.status(
                    "MotionPhoto",
                    "pre-roll clip samples=${buffered.writtenSamples} " +
                        "durationUs=${validation?.durationUs}",
                )
            }
            onFinalized(VideoRecordingOutcome(outputFile, error))
        }, "MotionPhotoPreRollFinalize").start()
    }

    private fun finalizeStreaming() {
        Thread({
            val error = try {
                core.signalVideoEos()
                core.joinDrainAndAudio()
                core.finishMuxer()
                if (core.writtenVideoSamples == 0) {
                    IllegalStateException("motion photo clip has no frames")
                } else {
                    val validation = Camera2VideoRecordingEngine.validateOutput(outputFile)
                    if (validation.readable && validation.hasVideoTrack) {
                        null
                    } else {
                        IllegalStateException(
                            "motion photo clip invalid (tracks=${validation.trackCount} " +
                                "video=${validation.hasVideoTrack} durationUs=${validation.durationUs})",
                        )
                    }
                }
            } catch (e: Exception) {
                e
            }
            if (!synchronized(lock) { lifecycle.markFinished() }) return@Thread
            runCatching { core.release() }
            if (error != null && core.writtenVideoSamples == 0) {
                // Stopped before the encoder produced a frame (mode switch,
                // back press): an empty take is a discard, not a failure.
                outputFile.delete()
                onDiscarded()
                return@Thread
            }
            if (error != null) {
                outputFile.delete()
                Log.error("MotionPhoto", "in-session motion photo finalize failed", error)
            }
            onFinalized(VideoRecordingOutcome(outputFile, error))
        }, "MotionPhotoFinalize").start()
    }

    private fun finishWithFallback(error: Exception) {
        if (!synchronized(lock) { lifecycle.markFinished() }) return
        val buffered = preRollTake
        Thread({
            buffered?.discard()
            Log.status("MotionPhoto", "in-session recording unavailable, retrying engine path", error)
            runCatching { core.release() }
            outputFile.delete()
            onRetryLegacy()
        }, "MotionPhotoFallback").start()
    }

    private fun finishDiscarded() {
        if (!synchronized(lock) { lifecycle.markFinished() }) return
        val buffered = preRollTake
        Thread({
            if (buffered != null) {
                runCatching { buffered.discard() }
            } else {
                runCatching { core.release() }
            }
            outputFile.delete()
            onDiscarded()
        }, "MotionPhotoDiscard").start()
    }
}
