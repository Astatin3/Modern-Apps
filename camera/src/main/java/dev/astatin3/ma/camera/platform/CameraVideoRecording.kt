package dev.astatin3.ma.camera.platform

import com.vayunmathur.library.log.Log
import androidx.lifecycle.viewModelScope
import dev.astatin3.ma.camera.data.MediaStoreSaver
import dev.astatin3.ma.camera.data.saveProcessedStill
import dev.astatin3.ma.camera.data.saveStillBytes
import dev.astatin3.ma.camera.data.saveVideoStaged
import dev.astatin3.ma.camera.data.scanSafDoc
import dev.astatin3.ma.camera.data.setLastCaptureUri
import dev.astatin3.ma.camera.data.updateLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@android.annotation.SuppressLint("MissingPermission")
fun CameraViewModel.toggleHighSpeedRecording() {
    // Cancel countdown if active
    if (timerCountdownMutable.value > 0) {
        timerCountdownJob?.cancel()
        timerCountdownJob = null
        timerCountdownMutable.value = 0
        return
    }

    if (isRecordingMutable.value) {
        if (camera2RecordingState.sloMoControl != null) {
            stopCamera2SloMoRecording()
        } else {
            // Recording state without a live slo-mo control: nothing owns
            // the camera, so just clear the recording UI state.
            stopRecordingTimer()
            isRecordingMutable.value = false
        }
        return
    }

    val timer = timerDurationMutable.value
    if (timer.seconds > 0) {
        // Start countdown before recording
        timerCountdownJob = viewModelScope.launch {
            for (i in timer.seconds downTo 1) {
                timerCountdownMutable.value = i
                delay(COUNTDOWN_TICK_MS)
            }
            timerCountdownMutable.value = 0
            timerCountdownJob = null
            startSloMoRecordingRouted()
        }
        return
    }

    startSloMoRecordingRouted()
}

/** Slo-mo record press: Camera2 or an honest error (there is no other engine). */
private fun CameraViewModel.startSloMoRecordingRouted() {
    if (camera2RecordingState.sloMoControl != null) {
        startCamera2SloMoRecording()
    } else {
        Log.error("SloMo", "No Camera2 slo-mo session live; recording not started")
        com.vayunmathur.library.util.AppMessages.show(
            app.getString(dev.astatin3.ma.camera.R.string.camera_recording_failed)
        )
    }
}

/** Shutter/video countdown tick and timelapse speed-up factor. */
private const val COUNTDOWN_TICK_MS = 1000L
private const val TIMELAPSE_SPEED_FACTOR = 8f

/** Settle pause between teardown and rebind for an adaptive-bitrate record press. */
private const val ADAPTIVE_REBIND_SETTLE_MS = 40L

/** Settle pause for the preview session to release the camera before the engine opens it. */
private const val RECORDING_SETTLE_MS = 350L

@android.annotation.SuppressLint("MissingPermission")
fun CameraViewModel.toggleRecording() {
    // Cancel countdown if active
    if (timerCountdownMutable.value > 0) {
        timerCountdownJob?.cancel()
        timerCountdownJob = null
        timerCountdownMutable.value = 0
        return
    }

    if (isRecordingMutable.value || camera2RecordingMutable.value) {
        stopCamera2Recording()
        return
    }

    val timer = timerDurationMutable.value
    if (timer.seconds > 0) {
        // Start countdown before recording
        timerCountdownJob = viewModelScope.launch {
            for (i in timer.seconds downTo 1) {
                timerCountdownMutable.value = i
                delay(COUNTDOWN_TICK_MS)
            }
            timerCountdownMutable.value = 0
            timerCountdownJob = null
            startRecording()
        }
        return
    }

    startRecording()
}

@android.annotation.SuppressLint("MissingPermission")
internal fun CameraViewModel.startRecording(
    timedMillis: Int? = null,
    forceLegacyMotion: Boolean = false,
) {
    if (isRecordingMutable.value || camera2RecordingMutable.value) return
    val recordingMode = cameraModeMutable.value
    // A timed Motion Photo capture is a PHOTO-mode shot on the video pipeline:
    // always silent, whatever the mic state, and never the recording UI's
    // stop/pause flow.
    val timed = timedMillis != null

    // Only cheap reads happen on the record path: the codec/lens/tier probes
    // live in RecordingPlan and run off the main thread, so the viewfinder
    // keeps rendering instead of freezing while the camera is prepared.
    val settings = bindTimeSettings.value
    val selection = videoQualitySelectionMutable.value
    val facing = selectedLensMutable.value?.facing ?: currentLensFacing()
    // A timed Motion Photo take honours the motion-photo frame rate (the
    // video menu's 30/60 stays the recording choice); the plan clamps it.
    val quality = if (timed) {
        dev.astatin3.ma.camera.domain.motionPhotoQualityOption(
            selection,
            motionPhotoFrameRateMutable.value,
            motionQualityOptionsMutable.value,
        ) ?: selection
    } else {
        selection
    }
    if (timedMillis != null && !forceLegacyMotion) {
        val session = activeCamera2Session
        val plan = session?.motionPhotoPlan
        if (
            session != null && plan != null &&
            session.motionPhotoRecordingAvailable &&
            session.motionPhotoEncoderSurface != null &&
            plan.matches(facing, settings.videoCodec, quality)
        ) {
            startSessionMotionPhoto(session, plan, timedMillis)
            return
        }
    }
    val timestamp = MediaStoreSaver.timestamp()
    val displayName = "${recordingPrefix(recordingMode)}_$timestamp"
    val cacheFile = java.io.File(app.cacheDir, "VID_$timestamp.mp4")
    val audioEnabled = !timed &&
        (recordingMode == CameraMode.VIDEO || recordingMode == CameraMode.CINEMATIC) &&
        !micMutedMutable.value

    // Release the preview session BEFORE arming the recording: teardownSession()
    // stops any live engine, and an armed-but-pending recording is stopped by it
    // too (it deletes the output file).
    teardownSession()
    val state = camera2RecordingState
    state.outputFile = cacheFile
    state.displayName = displayName
    state.mode = recordingMode
    state.timestamp = timestamp
    state.pendingAudioEnabled = audioEnabled
    state.startPending = true
    state.startLaunched = false
    state.startInFlight = false
    state.startCancelled = false
    state.timedCaptureStopJob?.cancel()
    state.timedCaptureStopJob = null
    state.timedCaptureMillis = timedMillis
    // The engine owns the camera device: the preview session (Camera2 or
    // any transitional binding) must release it first. Flipping the
    // recording flag switches the viewfinder to the recording preview;
    // that preview's TextureView publishes its own surface, and only
    // then does the engine open the camera against it (see
    // registerRecordingPreviewSurface) — the session's preview target
    // and the on-screen view are the same surface by construction.
    camera2RecordingMutable.value = true
    // teardownSession() above cleared isCapturing; a timed capture keeps the
    // shutter busy until its clip has been finalized.
    if (timed) isCapturingMutable.value = true

    // Resolve the plan and build the engine off the main thread. The
    // recording preview's surface may arrive before or after this completes;
    // both paths call startRecordingEngineIfReady().
    state.startJob = viewModelScope.launch {
        val plan = recordingPlanFor(facing, settings.videoCodec, quality)
        if (!isActive) return@launch
        if (plan == null) {
            Log.error("Camera2Recorder", "No Camera2 id for facing $facing; recording not started")
            abortPendingStart()
            com.vayunmathur.library.util.AppMessages.show(
                app.getString(dev.astatin3.ma.camera.R.string.camera_recording_failed)
            )
            return@launch
        }
        // A stop may have cancelled this start while the plan was probed.
        if (!camera2RecordingMutable.value || !state.startPending) return@launch
        recordingWithAv1 = plan.useAv1
        recordingWithHevc = plan.useHevc
        boundVideoQualityTier = plan.tier

        val decision = computeAdaptiveBitrateDecision(plan.tier, boostAllowed = plan.boostAllowed)
        boundVideoBitrateBps = decision.bitrateBps
        if (decision.forcedReduction) {
            // The one user-visible adaptive note, and only for a forced cut:
            // scene-only savings stay silent by design.
            val noteRes = if (
                dev.astatin3.ma.camera.domain.AdaptiveReduction.LOW_STORAGE in decision.reductions
            ) {
                dev.astatin3.ma.camera.R.string.lower_bitrate_low_storage
            } else {
                dev.astatin3.ma.camera.R.string.lower_bitrate_thermal
            }
            com.vayunmathur.library.util.AppMessages.show(app.getString(noteRes))
        }

        val config = CustomRecordingConfig(
            width = plan.tier.width,
            height = plan.tier.height,
            fps = plan.fps,
            videoMime = plan.mime,
            audioEnabled = audioEnabled,
            // Physical mic from the bind-time snapshot (held during a take).
            audioInputDevice = settings.audioInputDevice,
            // Rotation decided at record start from this lens's sensor
            // orientation + the physical display rotation.
            orientationDegrees = captureRotationDegrees(
                plan.sensorOrientationDegrees,
                plan.snapshotLensFacing,
            ),
            // Framing decided at record start: the zoom the user framed the
            // preview with. The engine owns a different session than the
            // preview (torn down above), so this is the only way the saved
            // video keeps that framing instead of snapping back to 1x.
            zoomRatio = effectiveZoomRatioForMode(recordingMode, zoomRatioMutable.value),
        )
        val controller = dev.astatin3.ma.camera.domain.LiveBitrateController(decision)
        val engine = Camera2VideoRecordingEngine(
            context = app,
            config = config,
            controller = controller,
            motionSupplier = { sceneMotionEstimator.lastClassification },
            onMotionSample = { sample -> onSceneMotionSample(sample) },
            onError = { e -> onVideoEngineError(e) },
            onStreaming = { onRecordingStreaming() },
        )
        if (!camera2RecordingMutable.value || !state.startPending) return@launch
        state.engine = engine
        state.pendingCameraId = plan.cameraId
        state.previewStreamSize =
            dev.astatin3.ma.camera.platform.camera2.FrameSize(
                minOf(plan.tier.width, RECORDING_PREVIEW_MAX_WIDTH),
                minOf(plan.tier.height, RECORDING_PREVIEW_MAX_HEIGHT),
            )
        state.previewSensorOrientationDegrees = plan.sensorOrientationDegrees
        state.previewLensFacing = plan.snapshotLensFacing
        state.startJob = null
        startRecordingEngineIfReady()
    }
    // A pending start whose recording preview never publishes a surface would
    // latch recordingActive forever, leaving the record button dead (presses only
    // cancel the pending start). Abort it back to the live preview instead.
    viewModelScope.launch {
        delay(PENDING_START_TIMEOUT_MS)
        val pending = camera2RecordingState
        // A stop, or a newer press, superseded this start: its own timeout
        // (or the stop) owns the current state.
        if (pending.outputFile !== cacheFile) return@launch
        if (pending.startPending && !pending.startLaunched) {
            Log.error("Camera2Recorder", "Recording preview published no surface; aborting start")
            stopCamera2Recording()
            com.vayunmathur.library.util.AppMessages.show(
                app.getString(dev.astatin3.ma.camera.R.string.camera_recording_failed),
            )
        }
    }
}

/** How long an armed recording waits for its preview surface before aborting. */
private const val PENDING_START_TIMEOUT_MS = 3_000L

/** Recording preview buffer cap (the encoder, not the viewfinder, owns full tier resolution). */
private const val RECORDING_PREVIEW_MAX_WIDTH = 1920
private const val RECORDING_PREVIEW_MAX_HEIGHT = 1080

/**
 * Registers the recording preview viewfinder's own surface (null when
 * that view's surface is destroyed). A live surface completes a
 * pending record start; a destroyed surface only unregisters — it
 * never stops or restarts a recording already under way.
 */
internal fun CameraViewModel.registerRecordingPreviewSurface(surface: android.view.Surface?) {
    camera2RecordingState.previewSurface = surface
    if (surface == null) return
    startRecordingEngineIfReady()
}

/** Aborts an armed start that never reached a running engine. */
private fun CameraViewModel.abortPendingStart() {
    val state = camera2RecordingState
    state.engine = null
    state.startJob = null
    state.startPending = false
    state.startLaunched = false
    state.startInFlight = false
    state.startCancelled = false
    state.outputFile?.delete()
    state.outputFile = null
    state.previewSurface = null
    state.previewStreamSize = null
    state.pendingCameraId = null
    state.displayName = null
    state.mode = null
    state.timestamp = null
    state.timedCaptureStopJob?.cancel()
    state.timedCaptureStopJob = null
    state.timedCaptureMillis = null
    camera2RecordingMutable.value = false
    isCapturingMutable.value = false
}

/**
 * Launches the armed recording's engine once its preview surface is
 * published — and only once, however many surface events arrive. The
 * engine creates MediaCodec and opens the camera on a background thread;
 * the ViewModel state is written back on Main when it returns.
 */
internal fun CameraViewModel.startRecordingEngineIfReady() {
    val state = camera2RecordingState
    if (
        !dev.astatin3.ma.camera.platform.camera2.RecordingPreviewPolicy.shouldStartEngine(
            startPending = state.startPending,
            alreadyLaunched = state.startLaunched,
            previewSurfaceAvailable = state.previewSurface != null,
        )
    ) {
        return
    }
    val engine = state.engine ?: return
    val cacheFile = state.outputFile ?: return
    val cameraId = state.pendingCameraId ?: return
    val surface = state.previewSurface ?: return
    state.startLaunched = true
    // A short settle lets the previous preview session finish closing
    // before the engine opens the camera device itself.
    viewModelScope.launch {
        delay(RECORDING_SETTLE_MS)
        // A stop — or a stop and a fresh press — supersedes this start during
        // the settle. Leave the newer start's state alone and never open a
        // stale engine.
        if (
            state.engine !== engine ||
            state.outputFile !== cacheFile ||
            !state.startPending
        ) {
            return@launch
        }
        state.startInFlight = true
        state.startCancelled = false
        val started = try {
            withContext(Dispatchers.IO) {
                engine.start(
                    VideoRecordingRequest(
                        cacheFile,
                        cameraId = cameraId,
                        previewSurface = surface,
                        audioEnabled = state.pendingAudioEnabled,
                    )
                ) { outcome ->
                    postRecordingFinalized(engine, outcome)
                }
            }
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            // The scope went away while the engine was opening the camera: it
            // owns the camera now, so stop it before propagating.
            state.startInFlight = false
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { engine.stop() }
            abortPendingStart()
            throw e
        } catch (e: Exception) {
            Log.error("Camera2Recorder", "Camera2 recording failed to start", e)
            false
        }
        state.startInFlight = false
        if (!started) {
            abortPendingStart()
            com.vayunmathur.library.util.AppMessages.show(
                app.getString(dev.astatin3.ma.camera.R.string.camera_recording_failed)
            )
            return@launch
        }
        if (state.startCancelled || !camera2RecordingMutable.value) {
            // A stop arrived while the camera was opening. The engine owns the
            // camera now, so stop it here; detaching it from the state first
            // makes onCamera2RecordingFinalized discard the outcome instead of
            // saving it as a take.
            state.startCancelled = false
            state.engine = null
            withContext(Dispatchers.IO) { engine.stop() }
            abortPendingStart()
            return@launch
        }
        state.startPending = false
        // A timed Motion Photo capture never enters the recording UI: no
        // red stop button, no paused snapshot, no duration readout. Its
        // auto-stop is scheduled once the engine streams frames.
        if (state.timedCaptureMillis == null) {
            isRecordingMutable.value = true
            startRecordingTimer()
        }
    }
}

/** Longest wait for a timed take's first frame before its clock starts anyway. */
private const val MOTION_PHOTO_START_TIMEOUT_MILLIS = 2_000L

/**
 * Starts a timed capture's clock once the engine reports its session is
 * streaming (frames are actually being encoded), then stops the recording
 * after the configured length. Posting to main keeps the stop and the
 * state writes on the same thread as the rest of the recording state.
 */
private fun CameraViewModel.onRecordingStreaming() {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        val state = camera2RecordingState
        val millis = state.timedCaptureMillis ?: return@post
        if (!camera2RecordingMutable.value || state.timedCaptureStopJob != null) return@post
        val engine = state.engine
        state.timedCaptureStopJob = timedCaptureScope.launch {
            // Same rule as the in-session path: count from the first frame.
            engine?.awaitFirstVideoSample(MOTION_PHOTO_START_TIMEOUT_MILLIS)
            delay(millis.toLong())
            if (camera2RecordingMutable.value) stopCamera2Recording()
        }
    }
}

/**
 * Engine error (configure/open/session failure): finalize through the
 * normal stop path so the partial file is validated, discarded on
 * failure, and the recording state/preview are restored — never a
 * stuck "recording" state with no outcome.
 */
private fun CameraViewModel.onVideoEngineError(e: Exception) {
    Log.error("Camera2Recorder", "Camera2 recording engine error", e)
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        if (camera2RecordingState.engine == null) return@post
        stopCamera2Recording()
    }
}

/** Stops the in-flight Camera2 recording (or cancels a pending start). */
fun CameraViewModel.stopCamera2Recording() {
    val state = camera2RecordingState
    state.timedCaptureStopJob?.cancel()
    state.timedCaptureStopJob = null
    stopRecordingTimer()
    isRecordingMutable.value = false
    // A Motion Photo take lives in the preview session: stop the encoder
    // target and finalize its file off-main; the camera itself is untouched.
    // The recorder's discard/finalize callback clears the busy state.
    val motionRecorder = state.motionRecorder
    if (motionRecorder != null) {
        timedCaptureScope.launch(Dispatchers.IO) { motionRecorder.stop() }
        return
    }
    if (state.startInFlight) {
        // The engine is opening the camera off the main thread. Do not race a
        // stop into it: the start coroutine owns that window and discards the
        // take (stops the engine, deletes the file) as soon as start() returns.
        state.startCancelled = true
        return
    }
    state.startJob?.cancel()
    state.startJob = null
    val engine = state.engine
    if (engine == null || state.startPending) {
        // Record pressed and stopped again before the engine was built, or
        // before it opened the camera: there is nothing to drain or finalize,
        // so cancel the pending start and restore the preview state.
        abortPendingStart()
        return
    }
    // engine.stop() joins its drain threads; run it off the main thread.
    // The outcome callback (save/error + preview restore) fires from there.
    // A timed capture finalizes in its own scope so the clip still lands
    // when the screen is going away (and viewModelScope is cancelled).
    val scope = if (state.timedCaptureMillis != null) {
        timedCaptureScope
    } else {
        viewModelScope
    }
    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
        engine.stop()
    }
}

/** Hops the engine's stop outcome to Main before touching recording state. */
private fun CameraViewModel.postRecordingFinalized(
    engine: Camera2VideoRecordingEngine,
    outcome: VideoRecordingOutcome,
) {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        onCamera2RecordingFinalized(engine, outcome)
    }
}

/** Finalize for the Camera2 engine: save the staged file or surface the error. */
private fun CameraViewModel.onCamera2RecordingFinalized(
    engine: Camera2VideoRecordingEngine,
    outcome: VideoRecordingOutcome,
) {
    if (camera2RecordingState.engine !== engine) {
        // A cancelled start already detached this engine; its staged file is
        // not a take the user asked to keep.
        outcome.outputFile.delete()
        return
    }
    val cacheFile = outcome.outputFile
    val timed = camera2RecordingState.timedCaptureMillis != null
    val displayName = camera2RecordingState.displayName ?: cacheFile.nameWithoutExtension
    val recordingMode = camera2RecordingState.mode ?: CameraMode.VIDEO
    val timestamp = camera2RecordingState.timestamp ?: ""
    camera2RecordingState.engine = null
    camera2RecordingState.outputFile = null
    camera2RecordingState.previewSurface = null
    camera2RecordingState.previewStreamSize = null
    camera2RecordingState.pendingCameraId = null
    camera2RecordingState.startPending = false
    camera2RecordingState.startLaunched = false
    camera2RecordingState.startJob = null
    camera2RecordingState.startInFlight = false
    camera2RecordingState.startCancelled = false
    camera2RecordingState.timedCaptureStopJob?.cancel()
    camera2RecordingState.timedCaptureStopJob = null
    camera2RecordingState.timedCaptureMillis = null
    camera2RecordingMutable.value = false
    if (timed) isCapturingMutable.value = false
    if (outcome.error != null) {
        Log.error("Camera2Recorder", "Recording failed; discarding ${cacheFile.name}", outcome.error)
        cacheFile.delete()
        com.vayunmathur.library.util.AppMessages.show(
            app.getString(dev.astatin3.ma.camera.R.string.camera_recording_failed)
        )
        return
    }
    val saveScope = if (timed) timedCaptureScope else viewModelScope
    saveScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        if (!cacheFile.exists()) return@launch
        val fileToSave = if (recordingMode == CameraMode.TIMELAPSE) {
            remuxTimelapse(cacheFile, timestamp)
        } else {
            cacheFile
        }
        saveVideoStaged(displayName, fileToSave, motionPhoto = timed)
            ?.let { setLastCaptureUri(it) }
        fileToSave.delete()
    }
}

/**
 * Starts a Motion Photo take on the live preview session: no teardown, no
 * recording viewfinder, no engine. Encoder/muxer setup runs off-main; the
 * session adds its persistent encoder target to the repeating request and
 * the preview keeps streaming. Falls back to the engine-owned path on any
 * pre-stream failure (and on a session without the encoder target).
 */
@android.annotation.SuppressLint("MissingPermission")
private fun CameraViewModel.startSessionMotionPhoto(
    session: dev.astatin3.ma.camera.platform.camera2.Camera2Session,
    plan: RecordingPlan,
    millis: Int,
) {
    val inputSurface = session.motionPhotoEncoderSurface
    if (inputSurface == null) {
        startRecording(timedMillis = millis, forceLegacyMotion = true)
        return
    }
    val state = camera2RecordingState
    val timestamp = MediaStoreSaver.timestamp()
    val cacheFile = java.io.File(app.cacheDir, "VID_$timestamp.mp4")
    val recordingMode = cameraModeMutable.value
    state.outputFile = cacheFile
    state.displayName = "VID_$timestamp"
    state.mode = recordingMode
    state.timestamp = timestamp
    state.pendingAudioEnabled = false
    state.startPending = true
    state.startLaunched = false
    state.startInFlight = false
    state.startCancelled = false
    state.timedCaptureStopJob?.cancel()
    state.timedCaptureStopJob = null
    state.timedCaptureMillis = millis
    // Deliberately NOT camera2RecordingMutable: the live preview keeps the
    // viewfinder and the take never enters the recording UI.
    isCapturingMutable.value = true

    recordingWithAv1 = plan.useAv1
    recordingWithHevc = plan.useHevc
    boundVideoQualityTier = plan.tier
    val decision = computeAdaptiveBitrateDecision(plan.tier, boostAllowed = plan.boostAllowed)
    boundVideoBitrateBps = decision.bitrateBps
    if (decision.forcedReduction) {
        val noteRes = if (
            dev.astatin3.ma.camera.domain.AdaptiveReduction.LOW_STORAGE in decision.reductions
        ) {
            dev.astatin3.ma.camera.R.string.lower_bitrate_low_storage
        } else {
            dev.astatin3.ma.camera.R.string.lower_bitrate_thermal
        }
        com.vayunmathur.library.util.AppMessages.show(app.getString(noteRes))
    }
    val config = CustomRecordingConfig(
        width = plan.tier.width,
        height = plan.tier.height,
        fps = plan.fps,
        videoMime = plan.mime,
        audioEnabled = false,
        orientationDegrees = captureRotationDegrees(
            plan.sensorOrientationDegrees,
            plan.snapshotLensFacing,
        ),
        zoomRatio = effectiveZoomRatioForMode(recordingMode, zoomRatioMutable.value),
    )
    lateinit var recorder: SessionMotionPhotoRecorder
    recorder = SessionMotionPhotoRecorder(
        session = session,
        inputSurface = inputSurface,
        config = config,
        outputFile = cacheFile,
        initialBitrateBps = decision.bitrateBps,
        onStreaming = { onSessionMotionPhotoStreaming(recorder) },
        onFinalized = { outcome -> postSessionMotionPhotoFinalized(recorder, outcome) },
        onDiscarded = { postSessionMotionPhotoDiscarded(recorder) },
        onRetryLegacy = { postSessionMotionPhotoRetry(recorder) },
        preRoll = session.motionPreRoll,
    )
    state.motionRecorder = recorder
    state.startJob = viewModelScope.launch(Dispatchers.IO) { recorder.start() }
}

/** Starts the timed auto-stop once the take's encoder target is streaming. */
private fun CameraViewModel.onSessionMotionPhotoStreaming(recorder: SessionMotionPhotoRecorder) {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        val state = camera2RecordingState
        if (state.motionRecorder !== recorder || !state.startPending) return@post
        state.startPending = false
        val millis = state.timedCaptureMillis ?: return@post
        state.timedCaptureStopJob = timedCaptureScope.launch {
            // The clock starts at the first encoded frame: session setup and
            // encoder latency would otherwise swallow a sub-second window.
            recorder.awaitFirstVideoSample(MOTION_PHOTO_START_TIMEOUT_MILLIS)
            // A pre-rolled take already holds the clip's first half, so only
            // the part after the press still has to be recorded.
            val remaining =
                if (recorder.bufferedBeforePress) MotionPreRollPolicy.postRollMs(millis) else millis
            delay(remaining.toLong())
            if (camera2RecordingState.motionRecorder === recorder) stopCamera2Recording()
        }
    }
}

private fun CameraViewModel.postSessionMotionPhotoFinalized(
    recorder: SessionMotionPhotoRecorder,
    outcome: VideoRecordingOutcome,
) {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        onSessionMotionPhotoFinalized(recorder, outcome)
    }
}

private fun CameraViewModel.postSessionMotionPhotoDiscarded(recorder: SessionMotionPhotoRecorder) {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        val state = camera2RecordingState
        if (state.motionRecorder !== recorder) return@post
        state.motionRecorder = null
        clearSessionMotionState(state)
        isCapturingMutable.value = false
    }
}

private fun CameraViewModel.postSessionMotionPhotoRetry(recorder: SessionMotionPhotoRecorder) {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        val state = camera2RecordingState
        if (state.motionRecorder !== recorder) return@post
        val millis = state.timedCaptureMillis
        state.motionRecorder = null
        clearSessionMotionState(state)
        val stillEligible =
            cameraModeMutable.value == CameraMode.PHOTO &&
                motionPhotoDurationMutable.value.isEnabled &&
                activeCamera2Session === recorder.session &&
                recorder.sessionUsable
        if (millis != null && stillEligible) {
            startRecording(timedMillis = millis, forceLegacyMotion = true)
        } else {
            // The user left PHOTO/Motion Photo or the preview session is
            // already closing: never reopen the camera for a take whose
            // session no longer exists.
            isCapturingMutable.value = false
        }
    }
}

private fun CameraViewModel.onSessionMotionPhotoFinalized(
    recorder: SessionMotionPhotoRecorder,
    outcome: VideoRecordingOutcome,
) {
    val state = camera2RecordingState
    if (state.motionRecorder !== recorder) {
        // A stop/discard already detached this take; its staged file is not
        // one the user asked to keep.
        outcome.outputFile.delete()
        return
    }
    val cacheFile = outcome.outputFile
    val displayName = state.displayName ?: cacheFile.nameWithoutExtension
    state.motionRecorder = null
    clearSessionMotionState(state)
    isCapturingMutable.value = false
    if (outcome.error != null) {
        Log.error("MotionPhoto", "Recording failed; discarding ${cacheFile.name}", outcome.error)
        cacheFile.delete()
        com.vayunmathur.library.util.AppMessages.show(
            app.getString(dev.astatin3.ma.camera.R.string.camera_recording_failed)
        )
        return
    }
    timedCaptureScope.launch(Dispatchers.IO) {
        if (!cacheFile.exists()) return@launch
        // A motion take is always a PHOTO-mode recording: tag the clip so the
        // gallery presents it as a photo (issue 0033).
        saveVideoStaged(displayName, cacheFile, motionPhoto = true)
            ?.let { setLastCaptureUri(it) }
        cacheFile.delete()
    }
}

private fun CameraViewModel.clearSessionMotionState(state: Camera2RecordingState) {
    state.outputFile = null
    state.displayName = null
    state.mode = null
    state.timestamp = null
    state.pendingAudioEnabled = false
    state.pendingCameraId = null
    state.previewSurface = null
    state.previewStreamSize = null
    state.startPending = false
    state.startLaunched = false
    state.startJob = null
    state.startInFlight = false
    state.startCancelled = false
    state.timedCaptureStopJob?.cancel()
    state.timedCaptureStopJob = null
    state.timedCaptureMillis = null
}

/** Filename prefix per recording mode. */
private fun recordingPrefix(recordingMode: CameraMode): String {
    return when (recordingMode) {
        CameraMode.TIMELAPSE -> "TL"
        CameraMode.CINEMATIC -> "CINE"
        else -> "VID"
    }
}

/** (Removed: the CameraX finalize handler; Camera2 finalize is [onCamera2RecordingFinalized].) */

/** Speeds the timelapse cache file up; falls back to the raw file on remux failure. */
internal fun remuxTimelapse(cacheFile: java.io.File, timestamp: String): java.io.File {
    val processed = java.io.File(cacheFile.parent, "TL_$timestamp.mp4")
    return try {
        VideoProcessor.adjustSpeed(cacheFile, processed, TIMELAPSE_SPEED_FACTOR)
        // Only trade the raw recording for the remux once the output is
        // known-good; a missing/empty output keeps the raw file.
        if (!processed.exists() || processed.length() == 0L) {
            throw java.io.IOException("Timelapse remux produced no output")
        }
        cacheFile.delete()
        processed
    } catch (e: java.io.IOException) {
        // MediaMuxer can reject an av01 track (or an oversized keyframe)
        // on some devices; keep the raw recording rather than crash.
        Log.error("CameraViewModel", "Timelapse remux failed; saving unprocessed", e)
        processed.delete()
        cacheFile
    } catch (e: IllegalStateException) {
        // MediaMuxer can reject an av01 track (or an oversized keyframe)
        // on some devices; keep the raw recording rather than crash.
        Log.error("CameraViewModel", "Timelapse remux failed; saving unprocessed", e)
        processed.delete()
        cacheFile
    } catch (e: IllegalArgumentException) {
        // Extractor/muxer argument failures (e.g. a sample that still
        // exceeds the buffer) must not crash the finalize coroutine or
        // lose the recording; keep the raw recording.
        Log.error("CameraViewModel", "Timelapse remux failed; saving unprocessed", e)
        processed.delete()
        cacheFile
    } catch (e: java.nio.BufferOverflowException) {
        // Same fallback as above for an oversized sample write.
        Log.error("CameraViewModel", "Timelapse remux failed; saving unprocessed", e)
        processed.delete()
        cacheFile
    }
}

/**
 * Pauses or resumes the active recording. The MediaCodec engine has no
 * pause primitive (dropping frames would tear the muxed timeline), so
 * pause is unavailable on the Camera2 path: the toggle is a no-op that
 * leaves the recording running, and the UI hides the affordance while
 * a Camera2 recording is active.
 */
fun CameraViewModel.togglePauseRecording() {
    if (camera2RecordingState.engine != null) {
        Log.status("CameraViewModel", "Pause is unavailable on the Camera2 recording path")
        return
    }
}

/**
 * Toggles mic mute. On the Camera2 path mute is a record-start decision
 * (`audioEnabled` when the engine is built); a mid-recording toggle is
 * persisted and applies to the next recording.
 */
fun CameraViewModel.toggleMicMuted() {
    micMutedMutable.value = !micMutedMutable.value
    if (camera2RecordingState.engine != null) {
        Log.status("CameraViewModel", "Mic mute applies from the next recording on the Camera2 path")
    }
    viewModelScope.launch { ds.setString("camera_mic_muted", micMutedMutable.value.toString()) }
}

/**
 * Captures a still while previewing in a video mode (video snapshot),
 * on the live Camera2 session. While a recording owns the camera the
 * snapshot affordance is hidden (`videoSnapshotSupported` stays false),
 * so this is a defensive no-op then.
 */
fun CameraViewModel.captureVideoSnapshot() {
    if (isCapturingMutable.value || camera2RecordingState.engine != null) return
    val session = activeCamera2Session ?: return
    session.capture(
        mirrored = mirrorCaptures,
        jpegQuality = jpegQualityMutable.value,
        callback = object : dev.astatin3.ma.camera.platform.camera2.Camera2Session.StillCallback {
            override fun onStillCaptured(still: dev.astatin3.ma.camera.platform.camera2.CapturedStill) {
                onCamera2StillCaptured(still) { uri ->
                    if (uri != null) setLastCaptureUri(uri)
                }
            }

            override fun onStillFailed(message: String) {
                Log.error("CameraViewModel", "Video snapshot failed: $message")
            }
        },
    )
}

/**
 * (horizontal FOV, vertical FOV, focal-over-width) of the upright capture
 * frame for the selected lens, from its 35mm-equivalent focal length; the
 * sphere-typical defaults when the HAL reported no equivalent focal length.
 */
internal fun CameraViewModel.panoLensIntrinsics(): Triple<Float, Float, Float> {
    val eq = selectedLensMutable.value?.focalLengthMm35Eq
    val (hFov, vFov) = if (eq != null && eq > 0f) {
        dev.astatin3.ma.camera.domain.SphereWaypoints.fovFromEq35(eq)
    } else {
        dev.astatin3.ma.camera.domain.SphereWaypoints.DEFAULT_H_FOV_DEG to
            dev.astatin3.ma.camera.domain.SphereWaypoints.DEFAULT_V_FOV_DEG
    }
    return Triple(hFov, vFov, dev.astatin3.ma.camera.domain.SphereWaypoints.focalOverWidth(hFov))
}

fun CameraViewModel.startPanorama() {
    if (panoramaEngine.isSweeping.value || panoramaEngine.isStitching.value || isCapturingMutable.value) return
    // Stitch input must be 1x: re-assert the lock on the session whose
    // analysis stream feeds PanoramaEngine.offerFrame, so no zoomed
    // frame can slip into the sweep even if a zoom change raced the
    // mode entry. (Mode entry already applied 1x; this is the capture-
    // time backstop.)
    activeCamera2Session?.setZoomRatio(ZOOM_LOCK_RATIO)
    val (hFov, vFov, focalOverWidth) = panoLensIntrinsics()
    panoramaEngine.startSweep(hFovDeg = hFov, vFovDeg = vFov, focalOverWidth = focalOverWidth)
}

fun CameraViewModel.stopPanorama() = finishPanoramaSweep()

fun CameraViewModel.startPhotosphere() {
    if (panoramaEngine.isSweeping.value || panoramaEngine.isStitching.value || isCapturingMutable.value) return
    // Same 1x stitch-input lock as startPanorama (see there).
    activeCamera2Session?.setZoomRatio(ZOOM_LOCK_RATIO)
    val (hFov, vFov, focalOverWidth) = panoLensIntrinsics()
    panoramaEngine.startSweep(fullSphere = true, hFovDeg = hFov, vFovDeg = vFov, focalOverWidth = focalOverWidth)
}

fun CameraViewModel.stopPhotosphere() = finishPanoramaSweep()

internal fun CameraViewModel.finishPanoramaSweep() {
    if (isFinishingPano) return
    isFinishingPano = true
    panoramaEngine.stopSweep()
    viewModelScope.launch {
        val result = panoramaEngine.stitch()
        if (result == null) {
            Log.error("CameraViewModel", "Panorama stitch failed – no output (check registration)")
        } else {
            val (jpeg, info) = result
            Log.status("CameraViewModel", "Panorama stitched ${jpeg.size} bytes, saving")
            // Refresh the fix at save time and geotag like every other
            // still; null when the setting is off (bytes stay untouched).
            updateLocation()
            val gpsLocation = if (locationEnabledMutable.value) lastLocation else null
            val uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                panoramaEngine.saveToMediaStore(
                    jpeg,
                    info,
                    saveTargetMutable.value,
                    gpsLocation,
                )
            }
            if (uri != null) {
                Log.status("CameraViewModel", "Panorama saved uri=$uri")
                scanSafDoc(uri)
                setLastCaptureUri(uri)
            } else {
                Log.error("CameraViewModel", "Panorama MediaStore save returned null")
            }
        }
        panoramaEngine.reset()
        isFinishingPano = false
    }
}
