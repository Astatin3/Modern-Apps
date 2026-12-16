package dev.astatin3.ma.camera.platform.camera2

import android.view.Surface
import com.vayunmathur.library.log.Log

/**
 * Camera2 migration Phase 2: preview session core. Opens a `CameraDevice` on
 * the Phase-0 [Camera2Executor], configures a capture session whose only
 * output is the [PreviewSurfaceBridge] surface, and streams a
 * TEMPLATE_PREVIEW repeating request carrying the resolved controls.
 *
 * Phase 4a adds a JPEG `ImageReader` as a second output (when the lens
 * reports JPEG sizes) and [capture] for plain single stills; see
 * [StillCapturePlanner] and [StillEnginePolicy].
 *
 * The depth phase adds an optional YUV reprocess ring (third output,
 * [ReprocessRingConfig]): while streaming the ring holds the newest
 * already-exposed frames; [captureFromRing] serves a shutter from one
 * of them — reprocessed through `ImageWriter` on a reprocessable
 * session when the facade reports YUV reprocessing, direct-encoded
 * otherwise — with no AE-convergence wait or fresh exposure.
 *
 * The analysis phase adds an optional YUV analysis stream (another
 * output, [analysisConsumer]): when a consumer is supplied, a capped
 * YUV `ImageReader` feeds it plane views (see [AnalysisImageSource])
 * alongside preview/still. This stream is strictly best-effort: if its
 * output cannot be created, or the stream combination fails to
 * configure with it, the session drops the analysis output and
 * (re)configures preview+still without it — analysis never costs the
 * preview (the fallback-latch philosophy, applied per-stream).
 *
 * Threading: every public method posts onto the executor; every driver
 * callback arrives on the executor and is generation-checked through
 * [SessionStateMachine] before it may touch session state, so a callback
 * from a torn-down generation is dropped rather than resurrecting a closed
 * device.
 *
 * Stream selection is validated against the [CharacteristicsFacade] snapshot
 * before the device is opened (see [StreamSelection]): an unsupported
 * preview size fails fast here and never reaches a trial bind.
 *
 * Ownership: whoever constructs this owns it and must call [close] (e.g.
 * from a `DisposableEffect`). [close] is idempotent and terminal.
 */
class Camera2Session internal constructor(
    internal val driver: Camera2Driver,
    internal val executor: Camera2Executor,
    internal val snapshot: LensCharacteristicsSnapshot,
    private val stateMachine: SessionStateMachine = SessionStateMachine(),
    internal val listener: Listener? = null,
    internal val ringConfig: ReprocessRingConfig = ReprocessRingConfig.DISABLED,
    internal val rawRingConfig: RawRingConfig = RawRingConfig.DISABLED,
    /** Plane consumer for the analysis stream; null = no analysis output. */
    internal val analysisConsumer: AnalysisConsumer? = null,
    /** Whether the JPEG_R (Ultra HDR) output may be configured at all. */
    internal val ultraHdrEnabled: Boolean = true,
    /**
     * Recording plan for the Motion Photo persistent encoder surface; null
     * when this session was built without one.
     */
    internal val motionPhotoPlan: dev.astatin3.ma.camera.platform.RecordingPlan? = null,
    /**
     * Persistent encoder-input surface configured as an extra session target
     * while Motion Photo is enabled. Idle takes stream nothing to it; a take
     * adds it to the repeating request and stops the encoder off-main. Null
     * before creation or after a configure-combo drop.
     */
    internal var motionPhotoEncoderSurface: Surface? = null,
    /** Stored JPEG still size request; null = largest advertised. */
    internal val requestedStillSize: FrameSize? = null,
    /**
     * Motion Photo clip length that should be buffered before the press; 0
     * leaves the take starting at the press. Requires [motionPhotoPlan].
     */
    internal val motionPreRollWindowMs: Int = 0,
) {

    /**
     * The idle pre-roll encoder, created once the preview streams. Its drain
     * keeps the persistent encoder target in the repeating request, so the
     * viewfinder is untouched by a press and the clip starts before it.
     */
    @Volatile internal var motionPreRoll: dev.astatin3.ma.camera.platform.MotionPreRollEncoder? = null
        private set

    /** Session lifecycle notifications; all fire on the executor thread. */
    interface Listener {
        fun onStateChanged(state: SessionState) {}
        fun onError(message: String) {}
        fun onStreaming(previewSize: FrameSize) {}

        /**
         * The stream combination with the Motion Photo encoder target was
         * rejected; the output was dropped and the session reconfigures
         * without it (preview and stills continue as before).
         */
        fun onMotionSurfaceDropped() {}
    }

    /** One-shot still outcome; fires on the executor thread. */
    interface StillCallback {
        /** The sensor started exposing this still; fires before [onStillCaptured]. */
        fun onCaptureStarted() {}

        fun onStillCaptured(still: CapturedStill)
        fun onStillFailed(message: String)
    }

    /** RAW burst outcome; fires on the executor thread. Caller closes frames. */
    interface RawBurstCallback {
        fun onRawBurst(frames: List<RawHeldFrame>, metas: List<RingFrameMeta>)
        fun onRawBurstFailed(message: String)
    }

    val state: SessionState get() = stateMachine.state
    val generation: Long get() = stateMachine.generation

    /** The facade snapshot this session was built with (RAW metadata source). */
    val characteristics: LensCharacteristicsSnapshot get() = snapshot

    /** Retained preview `CaptureResult` metadata for [timestampNs], or null. */
    fun previewMetadataFor(timestampNs: Long): RawStillMetadata? = previewMetas[timestampNs]

    private var device: DeviceHandle? = null
    internal var captureSession: CaptureSessionHandle? = null
    internal var previewSurface: Surface? = null
    private var previewSize: FrameSize? = null
    internal var stillOutput: StillOutput? = null
    internal var stillSize: FrameSize? = null
    internal var ultraHdrOutput: StillOutput? = null
    internal var ultraHdrSize: FrameSize? = null
    internal var ringOutput: RingOutput? = null
    internal var ringSize: FrameSize? = null
    internal val ring = ReprocessRing<RingHeldFrame>(ringConfig.capacity)
    internal var analysisOutput: AnalysisOutput? = null
    internal var analysisSize: FrameSize? = null
    /** Set once a configure failure has dropped analysis: never re-add it. */
    internal var analysisComboDropped: Boolean = false
    /** Set once a configure failure has dropped the Motion Photo encoder target. */
    internal var motionComboDropped: Boolean = false
    /** True while a Motion Photo take is targeting the encoder surface. */
    internal var motionRecordingActive: Boolean = false
    /** True when the configured session includes the encoder target and is streaming. */
    @Volatile
    internal var motionPhotoRecordingAvailable: Boolean = false
    internal var rawRingOutput: RawRingOutput? = null
    internal var rawRingSize: FrameSize? = null
    internal var rawRingFormat: RingFormat? = null
    internal val rawRing = ReprocessRing<RawHeldFrame>(rawRingConfig.capacity)

    /**
     * Guards both rings. Ring frames are offered from the reader's handler
     * thread (see [onRingFrame]) so an acquired image is owned by the ring
     * before the next delivery can be acquired; capture and teardown read the
     * rings from the session executor, hence the shared lock.
     */
    internal val ringLock = Any()
    internal var latestPreviewTimestampNs: Long? = null
    private val previewMetas = LinkedHashMap<Long, RawStillMetadata>()

    /**
     * Generation of the device whose HAL close [close] initiated and whose
     * real `onClosed` has not been delivered yet, or null. `CameraDevice.close()`
     * only *initiates* teardown — the device stays busy in the camera service
     * until `onClosed` — so an [open] that arrives in this window (the
     * background → resume surface bounce, or close+open on a size change) must
     * not issue `openCamera` yet: it would fail camera-in-use on a device the
     * session itself is still closing. The open is parked in [pendingOpen]
     * and issued from that device's `onClosed` instead. This is why a resume
     * used to fail once and a manual Retry (fresh holder, old device long
     * closed) succeeded.
     */
    private var awaitingDeviceClosedGeneration: Long? = null

    /** Generation captured by the live device's callback, for [awaitingDeviceClosedGeneration]. */
    private var deviceCallbackGeneration: Long? = null

    /** Generation whose real `onClosed` has already been delivered, if any. */
    private var deviceClosedGeneration: Long? = null

    /** An [open] parked until the previous device's `onClosed` lands. */
    private var pendingOpen: PendingOpen? = null

    private class PendingOpen(
        val cameraId: String,
        val surface: Surface,
        val requestedSize: FrameSize,
    )

    @Volatile
    private var latestPreviewMeta: RawStillMetadata? = null
    internal var pendingStill: PendingStill? = null
    internal var displayRotationDegrees: Int = 0

    /**
     * Physical display rotation (0/90/180/270) captures and analysis
     * frames are oriented by. The window rotation in
     * [displayRotationDegrees] is always 0 in the portrait-locked
     * activity and only describes the preview surface; this separate
     * value tracks how the user holds the phone (fed from the
     * `OrientationEventListener` via the ViewModel, see
     * `CaptureRotation`). Written from the main thread, read on the
     * executor and the analysis thread, hence volatile.
     */
    @Volatile
    internal var captureDisplayRotationDegrees: Int = 0
    internal var controls: Camera2ControlState = Camera2ControlState.DEFAULT

    /** In-flight still: JPEG bytes and result metadata pair up by arrival. */
    internal class PendingStill(
        val params: ResolvedStillParams,
        val callback: StillCallback,
        val tag: StillOutputTag = StillOutputTag.JPEG,
        var rawMetadata: RawStillMetadata? = null,
        var jpegBytes: ByteArray? = null,
        var jpegWidth: Int = 0,
        var jpegHeight: Int = 0,
    )

    /** Current control state (user intent, unresolved). */
    val controlState: Camera2ControlState get() = controls

    /**
     * Opens [cameraId] and starts preview on [surface]. [requestedSize] is
     * validated against the snapshot first; a rejected size reports
     * [Listener.onError] and never opens the device. No-op unless CLOSED.
     */
    fun open(cameraId: String, surface: Surface, requestedSize: FrameSize) {
        executor.execute {
            // Previous device still closing in the HAL (see
            // awaitingDeviceClosedGeneration): park this open and let that
            // device's onClosed issue it, instead of racing openCamera
            // against the close and failing the first resume attempt.
            if (awaitingDeviceClosedGeneration != null) {
                pendingOpen = PendingOpen(cameraId, surface, requestedSize)
                return@execute
            }
            openOnExecutor(cameraId, surface, requestedSize)
        }
    }

    /** The [open] body; must run on the executor thread (or a device callback on it). */
    private fun openOnExecutor(cameraId: String, surface: Surface, requestedSize: FrameSize) {
            if (stateMachine.state != SessionState.CLOSED) return
            // LIMITED guaranteed combinations cap the preview target at
            // 1080p alongside JPEG(MAX)+YUV: never select a larger preview
            // size on such a lens when a capped size exists. The surface
            // pins its buffer to this same selection (see
            // StreamSelection.selectSessionPreviewSize).
            val selected = StreamSelection.selectSessionPreviewSize(
                requestedSize, snapshot, displayRotationDegrees,
            )
            if (selected == null) {
                reportError(
                    "no supported preview sizes for camera $cameraId " +
                        "(requested ${requestedSize.width}x${requestedSize.height})",
                )
                return
            }
            previewSurface = surface
            previewSize = selected
            if (transition(SessionEvent.OPEN_REQUESTED) !is TransitionResult.Applied) {
                return
            }
            val gen = stateMachine.generation
            deviceCallbackGeneration = gen
            runCatching {
                driver.openCamera(cameraId, DeviceCallbackImpl(gen))
            }.onFailure {
                dispatch(gen, SessionEvent.ERROR_OCCURRED)
                reportError("openCamera failed for $cameraId: ${it.message}")
            }
    }

    /** Replaces the whole control state and re-issues the repeating request. */
    fun updateControls(next: Camera2ControlState) {
        executor.execute {
            controls = next
            issueRepeatingRequest()
        }
    }

    /** Applies a zoom ratio (control-bar / pinch), keeping other controls. */
    fun setZoomRatio(ratio: Float) {
        // Mutate on the executor: copying the (executor-owned) state on the
        // caller thread would race with other queued control updates.
        executor.execute {
            // A pinch emits a value per pointer move and the bind-restore
            // pushes the same value again; rebuilding and re-issuing the
            // repeating request for an unchanged ratio is pure binder traffic.
            if (controls.zoomRatio == ratio) return@execute
            controls = controls.copy(zoomRatio = ratio)
            issueRepeatingRequest()
        }
    }

    /** Applies torch on/off, keeping other controls. */
    fun setTorch(on: Boolean) {
        executor.execute {
            if (controls.torchOn == on) return@execute
            controls = controls.copy(torchOn = on)
            issueRepeatingRequest()
        }
    }

    /** Applies exposure compensation in EV stops, keeping other controls. */
    /** Manual exposure pair (both null returns to AE); preview + stills inherit it. */
    fun setManualExposure(exposureTimeNs: Long?, sensitivityIso: Int?) {
        executor.execute {
            controls = controls.copy(
                exposureTimeNs = exposureTimeNs,
                sensitivityIso = sensitivityIso,
            )
            issueRepeatingRequest()
        }
    }

    /** Post-processing toggles (#662); preview + stills inherit them. */
    fun setPostProcessing(noiseReductionHighQuality: Boolean, edgeHighQuality: Boolean) {
        executor.execute {
            controls = controls.copy(
                noiseReductionHighQuality = noiseReductionHighQuality,
                edgeHighQuality = edgeHighQuality,
            )
            issueRepeatingRequest()
        }
    }

    /** Latest AE-converged (exposureNs, iso) from preview results, for manual seeding. */
    fun latestAeSnapshot(): Pair<Long?, Int?> =
        latestPreviewMeta.let { (it?.exposureTimeNs) to (it?.iso) }

    fun setExposureCompEv(ev: Float) {
        executor.execute {
            if (controls.exposureCompEv == ev) return@execute
            controls = controls.copy(exposureCompEv = ev)
            issueRepeatingRequest()
        }
    }

    /**
     * Tap-to-focus: transforms a normalised viewfinder tap into AF + AE
     * metering regions (see [MeteringTransform]) and re-issues the request.
     * [displayRotationDegrees] is the display rotation (0/90/180/270);
     * [mirrored] is true for a mirrored front preview.
     */
    fun tapToFocus(
        tapX: Float,
        tapY: Float,
        displayRotationDegrees: Int = 0,
        mirrored: Boolean = false,
    ) {
        executor.execute {
            val activeArray = Camera2Controls.activeArrayOf(snapshot)
            if (activeArray.width <= 0 || activeArray.height <= 0) return@execute
            val crop = Camera2Controls.currentCropRegion(controls, snapshot)
            val region = MeteringTransform.meteringRegionForTap(
                tapX = tapX,
                tapY = tapY,
                activeArray = activeArray,
                cropRegion = crop,
                sensorOrientationDegrees = snapshot.sensorOrientationDegrees,
                displayRotationDegrees = displayRotationDegrees,
                mirrored = mirrored,
            )
            controls = controls.copy(afRegion = region, aeRegion = region)
            issueRepeatingRequest()
        }
    }

    /** Clears tap metering, returning AF/AE to continuous full-frame. */
    fun clearMetering() {
        executor.execute {
            controls = controls.copy(afRegion = null, aeRegion = null)
            issueRepeatingRequest()
        }
    }

    /** Applies the user's still-flash setting, keeping other controls. */
    fun setFlashSetting(setting: dev.astatin3.ma.camera.domain.FlashSetting) {
        executor.execute {
            if (controls.flashSetting == setting) return@execute
            controls = controls.copy(flashSetting = setting)
            issueRepeatingRequest()
        }
    }

    /** Records the window display rotation preview sizing is computed from. */
    fun setDisplayRotationDegrees(degrees: Int) {
        executor.execute { displayRotationDegrees = degrees }
    }

    /** Records the physical display rotation still/analysis orientation uses. */
    fun setCaptureDisplayRotationDegrees(degrees: Int) {
        captureDisplayRotationDegrees =
            dev.astatin3.ma.camera.domain.CaptureRotation.normalize(degrees)
    }

    /**
     * Starts a Motion Photo take on the already-configured encoder surface:
     * adds the surface to the repeating request (preview keeps streaming) and
     * reports [onStreaming] once the request is issued, or [onFailed] when
     * this session cannot take it. Both callbacks run on the executor thread.
     */
    fun startMotionPhotoRecording(onStreaming: () -> Unit, onFailed: (String) -> Unit) {
        val posted = executor.tryExecute {
            // Pre-roll keeps the encoder target attached between takes, so a
            // press only has to confirm it is still streaming.
            if (motionRecordingActive && motionPreRoll?.isRunning == true) {
                onStreaming()
                return@tryExecute
            }
            if (stateMachine.state != SessionState.STREAMING) {
                onFailed("preview is not streaming")
                return@tryExecute
            }
            val surface = motionPhotoEncoderSurface
            if (surface == null || motionComboDropped || !motionPhotoRecordingAvailable) {
                onFailed("motion photo encoder surface unavailable")
                return@tryExecute
            }
            if (motionRecordingActive) {
                onFailed("motion photo recording already active")
                return@tryExecute
            }
            motionRecordingActive = true
            if (issueRepeatingRequest()) {
                onStreaming()
            } else {
                motionRecordingActive = false
                onFailed("motion photo recording request failed")
            }
        }
        if (!posted) onFailed("session closed")
    }

    /**
     * Ends a Motion Photo take: drops the encoder target from the repeating
     * request so the preview request returns to its exact idle shape, then
     * reports [onStopped]. Safe to call when the session already closed.
     */
    fun stopMotionPhotoRecording(onStopped: () -> Unit) {
        val posted = executor.tryExecute {
            if (motionPreRoll?.isRunning == true) {
                // The pre-roll encoder keeps running between takes; its target
                // stays in the repeating request so the next press is buffered.
                onStopped()
                return@tryExecute
            }
            if (motionRecordingActive) {
                motionRecordingActive = false
                if (!issueRepeatingRequest()) {
                    runCatching { captureSession?.stopRepeating() }
                }
            }
            onStopped()
        }
        if (!posted) onStopped()
    }

    /** The JPEG still size configured at [open], or null when unavailable. */
    fun currentStillSize(): FrameSize? = stillSize

    /** True when a JPEG output exists (see [StillEnginePolicy]). */
    val hasJpegOutput: Boolean get() = stillOutput != null

    /** Facade-reported JPEG_R (Ultra HDR) support for this lens. */
    val ultraHdrSupportedJpegR: Boolean get() = snapshot.supportsJpegR

    /** True when a JPEG_R output is configured (Ultra HDR captures can be served). */
    val hasUltraHdrOutput: Boolean get() = ultraHdrOutput != null

    /** The JPEG_R still size configured at [open], or null when unavailable. */
    fun currentUltraHdrSize(): FrameSize? = ultraHdrSize

    /** True when the YUV analysis output is configured (see AnalysisSourcePolicy). */
    val hasAnalysisOutput: Boolean get() = analysisOutput != null

    /** The analysis size configured at [open], or null when unavailable/dropped. */
    fun currentAnalysisSize(): FrameSize? = analysisSize

    /** True when the YUV ring output is configured (see [StillEnginePolicy]). */
    val hasRingOutput: Boolean get() = ringOutput != null

    /** The ring size configured at [open], or null when unavailable. */
    fun currentRingSize(): FrameSize? = ringSize

    /** Frames currently held in the ring. */
    val ringFrameCount: Int get() = synchronized(ringLock) { ring.size }

    /** Ring frames evicted (oldest dropped) since [open]. */
    val ringEvictedFrames: Long get() = synchronized(ringLock) { ring.evictedFrames }

    /** Facade-reported YUV reprocess support for this lens. */
    val reprocessSupported: Boolean get() = snapshot.supportsYuvRingReprocess

    /** True when the RAW ring output is configured (see [RawNightPolicy]). */
    val hasRawRingOutput: Boolean get() = rawRingOutput != null

    /** The RAW ring size configured at [open], or null when unavailable. */
    fun currentRawRingSize(): FrameSize? = rawRingSize

    /** The RAW ring format configured at [open], or null when unavailable. */
    fun currentRawRingFormat(): RingFormat? = rawRingFormat

    /** Frames currently held in the RAW ring. */
    val rawRingFrameCount: Int get() = synchronized(ringLock) { rawRing.size }

    /** Facade-reported RAW ring support for this lens. */
    val rawSupported: Boolean get() = snapshot.supportsRawRing

    /**
     * Takes one plain still: issues `TEMPLATE_STILL_CAPTURE` carrying the
     * session's current control state plus flash resolution, and delivers
     * the JPEG bytes with mapped `CaptureResult` metadata to [callback]
     * once both halves arrive. Only one still may be in flight; a second
     * call, a non-streaming session, or a session without a JPEG output
     * fails via [StillCallback.onStillFailed] without touching the HAL.
     */
    fun capture(
        callback: StillCallback,
        displayRotationDegrees: Int? = null,
        mirrored: Boolean = false,
        ultraHdrRequested: Boolean = false,
        jpegQuality: Int = dev.astatin3.ma.camera.domain.StillFormatRouting.JPEG_QUALITY,
    ) {
        executor.execute {
            val session = captureSession
            val output = stillOutput
            when {
                stateMachine.state != SessionState.STREAMING || session == null ->
                    callback.onStillFailed("still capture requires a streaming session")
                output == null ->
                    callback.onStillFailed("no JPEG output on this session")
                pendingStill != null ->
                    callback.onStillFailed("a still capture is already in flight")
                else -> startStillCapture(
                    callback,
                    displayRotationDegrees,
                    mirrored,
                    ultraHdrRequested,
                    jpegQuality,
                )
            }
        }
    }

    /** Regular TEMPLATE_STILL_CAPTURE path (capture + ring-miss fallback). */
    internal fun startStillCapture(
        callback: StillCallback,
        displayRotationDegrees: Int?,
        mirrored: Boolean,
        ultraHdrRequested: Boolean = false,
        jpegQuality: Int = dev.astatin3.ma.camera.domain.StillFormatRouting.JPEG_QUALITY,
    ) {
        val session = captureSession ?: run {
            callback.onStillFailed("still capture requires a streaming session")
            return
        }
        val jpegOutput = stillOutput ?: run {
            callback.onStillFailed("no JPEG output on this session")
            return
        }
        if (pendingStill != null) {
            callback.onStillFailed("a still capture is already in flight")
            return
        }
        // JPEG_R only when requested and a JPEG_R output was configured;
        // every other case is the plain JPEG output (graceful fallback,
        // never a failed capture because Ultra HDR was requested).
        val tag = StillOutputRouter.select(ultraHdrRequested, ultraHdrOutput != null)
        val output = if (tag == StillOutputTag.ULTRA_HDR_JPEG_R) {
            ultraHdrOutput ?: jpegOutput
        } else {
            jpegOutput
        }
        val params = StillCapturePlanner.resolve(
            state = controls,
            snapshot = snapshot,
            displayRotationDegrees = displayRotationDegrees
                ?: this@Camera2Session.captureDisplayRotationDegrees,
            mirrored = mirrored,
            jpegQuality = jpegQuality,
        )
        val pending = PendingStill(params, callback, tag)
        pendingStill = pending
        runCatching {
            session.captureStill(params, output.surface, object : StillResultCallback {
                override fun onCaptureStarted() {
                    pending.callback.onCaptureStarted()
                }

                override fun onCompleted(metadata: RawStillMetadata) {
                    onStillResult(pending, metadata)
                }

                override fun onFailed(message: String) {
                    failPending(pending, message)
                }
            })
        }.onFailure { failPending(pending, "captureStill failed: ${it.message}") }
    }

    // Still byte/result pairing + delivery lives in Camera2SessionStillDelivery.kt.

    /**
     * Offers a freshly acquired YUV ring image to the ring on the reader's
     * handler thread, never through the executor: the image must be owned by
     * the ring (or closed) before the reader delivers the next frame, or the
     * reader's pool stays exhausted and `acquireLatestImage()` throws
     * `maxImages has already been acquired` until it wedges the preview.
     */
    internal fun onRingFrame(frame: RingHeldFrame) {
        val evicted = synchronized(ringLock) { ring.offer(frame.meta, frame) }
        evicted?.close()
        // The preview result may have arrived before this image.
        executor.tryExecute {
            synchronized(ringLock) {
                previewMetas[frame.meta.sensorTimestampNs]?.let { raw ->
                    ring.attachMetadata(
                        frame.meta.sensorTimestampNs, raw.exposureTimeNs,
                        raw.frameNumber, raw.aeState, raw.iso,
                    )
                }
            }
        }
    }

    /** RAW counterpart of [onRingFrame]: same ownership rule, same thread. */
    internal fun onRawRingFrame(frame: RawHeldFrame) {
        val evicted = synchronized(ringLock) { rawRing.offer(frame.meta, frame) }
        evicted?.close()
        executor.tryExecute {
            synchronized(ringLock) {
                previewMetas[frame.meta.sensorTimestampNs]?.let { raw ->
                    rawRing.attachMetadata(
                        frame.meta.sensorTimestampNs, raw.exposureTimeNs,
                        raw.frameNumber, raw.aeState, raw.iso,
                    )
                }
            }
        }
    }

    private fun onPreviewResult(raw: RawStillMetadata) {
        val timestamp = raw.sensorTimestampNs ?: return
        latestPreviewTimestampNs = timestamp
        latestPreviewMeta = raw
        previewMetas[timestamp] = raw
        while (previewMetas.size > PREVIEW_META_CAP) {
            previewMetas.remove(previewMetas.keys.first())
        }
        synchronized(ringLock) {
            ring.attachMetadata(timestamp, raw.exposureTimeNs, raw.frameNumber, raw.aeState, raw.iso)
            rawRing.attachMetadata(timestamp, raw.exposureTimeNs, raw.frameNumber, raw.aeState, raw.iso)
        }
    }


    /** The preview size chosen at [open], or null before a successful open. */
    fun currentPreviewSize(): FrameSize? = previewSize

    /**
     * Tears the session down: bumps the generation first (so callbacks
     * already in flight go stale), then closes the capture session and the
     * device. Idempotent, and total: when the executor is already shut down
     * the same teardown runs inline rather than throwing.
     */
    fun close() {
        if (!executor.tryExecute { teardown() }) {
            // A holder can shut the executor down before a session built off
            // the main thread is handed to close(), or a late surface event
            // can close an opened session after its holder released the
            // executor (issue 0020). The teardown must still run, or the
            // capture session, outputs and device would leak: run the same
            // body inline. It is generation-guarded and idempotent, so a
            // teardown already run makes this a no-op.
            teardown()
        }
    }

    private fun teardown() {
        // A parked reopen is cancelled by any later teardown (the
        // surface went away again before the old device finished
        // closing); it must not resurrect the camera afterwards.
        pendingOpen = null
        if (stateMachine.state == SessionState.CLOSED) return
        val gen = stateMachine.beginTeardown()
        pendingStill?.let { pending ->
            pendingStill = null
            runCatching { pending.callback.onStillFailed("session closed during capture") }
        }
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { stillOutput?.close() }
        stillOutput = null
        stillSize = null
        runCatching { ultraHdrOutput?.close() }
        ultraHdrOutput = null
        ultraHdrSize = null
        runCatching { ringOutput?.close() }
        ringOutput = null
        ringSize = null
        synchronized(ringLock) { ring.drainAll() }.forEach { runCatching { it.close() } }
        runCatching { analysisOutput?.close() }
        analysisOutput = null
        analysisSize = null
        runCatching { rawRingOutput?.close() }
        rawRingOutput = null
        rawRingSize = null
        rawRingFormat = null
        synchronized(ringLock) { rawRing.drainAll() }.forEach { runCatching { it.close() } }
        previewMetas.clear()
        // The session reports CLOSED below so its own bookkeeping can
        // proceed, but the HAL device is only closing: record which
        // generation's real onClosed completes the teardown so a
        // following open waits for it (see pendingOpen).
        val closingDevice = device
        if (closingDevice != null) {
            // Only await a close that has not already been signalled
            // (a device that errored/disconnected may have delivered
            // its onClosed before this teardown ran).
            awaitingDeviceClosedGeneration =
                deviceCallbackGeneration?.takeIf { it != deviceClosedGeneration }
            runCatching { closingDevice.close() }
                .onFailure { awaitingDeviceClosedGeneration = null }
        }
        device = null
        previewSurface = null
        motionRecordingActive = false
        motionPhotoRecordingAvailable = false
        stopMotionPreRoll()
        dispatch(gen, SessionEvent.DEVICE_CLOSED)
        if (stateMachine.state == SessionState.CLOSING) {
            stateMachine.completeTeardown()
        }
        notifyState()
    }

    /**
     * Starts buffering the clip before the press when Motion Photo is enabled
     * with a pre-roll window, the plan allows it and the device has headroom.
     * Failure is not fatal: the take then starts at the press as before.
     */
    private fun startMotionPreRoll() {
        val plan = motionPhotoPlan ?: return
        val surface = motionPhotoEncoderSurface ?: return
        if (motionPreRollWindowMs <= 0 || motionComboDropped || motionPreRoll != null) return
        if (stateMachine.state != SessionState.STREAMING) return
        if (!dev.astatin3.ma.camera.platform.MotionPreRollPolicy.buffersBeforePress(motionPreRollWindowMs)) {
            return
        }
        val runtime = Runtime.getRuntime()
        val available = runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()
        val required =
            dev.astatin3.ma.camera.platform.MotionPreRollEncoder.estimateBytes(
                plan,
                motionPreRollWindowMs,
            ).toLong()
        if (!dev.astatin3.ma.camera.platform.MotionPreRollPolicy.hasHeadroom(available, required)) {
            Log.status(
                "MotionPreRoll",
                "not enough free memory for a $motionPreRollWindowMs ms pre-roll " +
                    "(need $required, have $available)",
            )
            return
        }
        val encoder =
            dev.astatin3.ma.camera.platform.MotionPreRollEncoder(
                surface = surface,
                plan = plan,
                windowMs = motionPreRollWindowMs,
                orientationDegrees = plan.sensorOrientationDegrees,
            )
        if (!encoder.start()) return
        motionPreRoll = encoder
        motionRecordingActive = true
        if (!issueRepeatingRequest()) {
            stopMotionPreRoll()
        }
    }

    private fun stopMotionPreRoll() {
        val encoder = motionPreRoll ?: return
        motionPreRoll = null
        motionRecordingActive = false
        encoder.release()
    }

    // -- internals (executor thread only) ------------------------------------

    private fun issueRepeatingRequest(): Boolean {
        val session = captureSession ?: return false
        val surface = previewSurface ?: return false
        if (stateMachine.state != SessionState.STREAMING) return false
        val params = Camera2Controls.resolve(controls, snapshot)
        val targets = listOfNotNull(
            surface, ringOutput?.surface, rawRingOutput?.surface, analysisOutput?.surface,
            motionPhotoEncoderSurface?.takeIf { motionRecordingActive },
        )
        return runCatching {
            session.setRepeatingStreaming(params, targets, PreviewResultCallback { raw ->
                try {
                    executor.execute { onPreviewResult(raw) }
                } catch (e: java.util.concurrent.RejectedExecutionException) {
                    // Session is gone; preview metadata no longer matters.
                }
            })
        }.fold(
            onSuccess = { true },
            onFailure = {
                reportError("setRepeatingPreview failed: ${it.message}")
                false
            },
        )
    }

    // Session configuration (outputs + capture-session creation) lives in
    // Camera2SessionConfigure.kt.
    internal fun transition(event: SessionEvent): TransitionResult {
        val result = stateMachine.transition(event)
        if (result is TransitionResult.Applied) notifyState()
        return result
    }

    internal fun dispatch(gen: Long, event: SessionEvent): TransitionResult {
        val result = stateMachine.dispatch(gen, event)
        if (result is TransitionResult.Applied) notifyState()
        return result
    }

    private fun notifyState() {
        listener?.onStateChanged(stateMachine.state)
    }

    internal fun reportError(message: String) {
        listener?.onError(message)
    }

    private companion object {
        const val PREVIEW_META_CAP: Int = 16
    }

    private inner class DeviceCallbackImpl(
        private val gen: Long,
    ) : DeviceCallback {
        override fun onOpened(device: DeviceHandle) {
            if (!stateMachine.isCurrent(gen)) {
                // Stale open completing after teardown: drop the handle.
                runCatching { device.close() }
                return
            }
            if (dispatch(gen, SessionEvent.DEVICE_OPENED) !is TransitionResult.Applied) {
                runCatching { device.close() }
                return
            }
            this@Camera2Session.device = device
            configureSession(device, gen)
        }

        override fun onClosed() {
            deviceClosedGeneration = gen
            if (awaitingDeviceClosedGeneration == gen) {
                // The real HAL close this session's close() initiated has
                // completed. The state machine already reached CLOSED via
                // close()'s synthetic dispatch (this callback's generation
                // is stale by design), so only the parked reopen is left:
                // issue it now, on this callback, never before.
                awaitingDeviceClosedGeneration = null
                val pending = pendingOpen
                pendingOpen = null
                if (pending != null && stateMachine.state == SessionState.CLOSED) {
                    openOnExecutor(pending.cameraId, pending.surface, pending.requestedSize)
                }
                return
            }
            dispatch(gen, SessionEvent.DEVICE_CLOSED)
        }

        override fun onDisconnected() {
            if (!stateMachine.isCurrent(gen)) return
            dispatch(gen, SessionEvent.ERROR_OCCURRED)
            reportError("camera disconnected")
        }

        override fun onError(errorCode: Int) {
            if (!stateMachine.isCurrent(gen)) return
            dispatch(gen, SessionEvent.ERROR_OCCURRED)
            reportError("camera open error $errorCode")
        }
    }

    internal inner class SessionCallbackImpl(
        private val gen: Long,
    ) : CaptureSessionCallback {
        override fun onConfigured(session: CaptureSessionHandle) {
            if (!stateMachine.isCurrent(gen)) {
                runCatching { session.close() }
                return
            }
            if (dispatch(gen, SessionEvent.SESSION_CONFIGURED) !is TransitionResult.Applied) {
                runCatching { session.close() }
                return
            }
            captureSession = session
            motionPhotoRecordingAvailable = motionPhotoEncoderSurface != null && !motionComboDropped
            issueRepeatingRequest()
            startMotionPreRoll()
            previewSize?.let { listener?.onStreaming(it) }
        }

        override fun onConfigureFailed() {
            if (!stateMachine.isCurrent(gen)) return
            // Stream-combo degrade: drop the optional outputs in order
            // (Motion Photo encoder target first, then the YUV analysis
            // surface) and reconfigure once. Only a failure without either
            // is a real configure failure.
            val opened = device
            if (opened != null && dropNextOptionalOutput()) {
                dispatch(gen, SessionEvent.CONFIGURE_FAILED)
                configureSession(opened, gen, reuseOutputs = true)
                return
            }
            dispatch(gen, SessionEvent.CONFIGURE_FAILED)
            reportError("capture session configure failed")
        }

        override fun onClosed() {
            // Session close is a consequence of device teardown; the device
            // callback drives the machine to CLOSED.
        }
    }
}
