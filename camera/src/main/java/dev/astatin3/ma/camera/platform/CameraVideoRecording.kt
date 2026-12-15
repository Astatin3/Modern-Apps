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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
internal fun CameraViewModel.startRecording(timedSeconds: Int? = null) {
    if (isRecordingMutable.value || camera2RecordingMutable.value) return
    val recordingMode = cameraModeMutable.value
    // A timed Motion Photo capture is a PHOTO-mode shot on the video pipeline:
    // always silent, whatever the mic state, and never the recording UI's
    // stop/pause flow.
    val timed = timedSeconds != null

    // Codec choice from the bind-time settings snapshot, probed against the
    // platform encoder registry (the Camera2 engine configures MediaCodec
    // directly; an encoder that cannot take the size/rate rejects the tier).
    val selectedCodec = bindTimeSettings.value.videoCodec
    val useAv1 = selectedCodec == VideoCodec.AV1 && CodecSupport.isHardwareAv1EncoderAvailable
    val useHevc = !useAv1 && selectedCodec != VideoCodec.AVC && CodecSupport.isHevcEncoderAvailable
    recordingWithAv1 = useAv1
    recordingWithHevc = useHevc
    val mime = when {
        useAv1 -> android.media.MediaFormat.MIMETYPE_VIDEO_AV1
        useHevc -> android.media.MediaFormat.MIMETYPE_VIDEO_HEVC
        else -> android.media.MediaFormat.MIMETYPE_VIDEO_AVC
    }
    // Tier must also be a stream size this lens advertises (PRIVATE is the
    // honest proxy for the encoder surface): a tier the HAL cannot stream
    // fails the capture-session configure, as UHD on a 1080p front lens does.
    val manager0 = app.getSystemService(android.hardware.camera2.CameraManager::class.java)
    val facing0 = selectedLensMutable.value?.facing ?: currentLensFacing()
    val cameraId0 = manager0?.let {
        dev.astatin3.ma.camera.platform.camera2.CharacteristicsFacade.resolveCamera2Id(it, facing0)
    }
    val snapshot0 = if (manager0 != null && cameraId0 != null) {
        dev.astatin3.ma.camera.platform.camera2.CharacteristicsFacade
            .tryFromCameraManager(manager0, cameraId0)?.snapshot
    } else {
        null
    }
    val privateSizes = snapshot0?.streamConfig
        ?.sizesFor(android.graphics.ImageFormat.PRIVATE).orEmpty()
    val tier = listOf(
        dev.astatin3.ma.camera.domain.VideoQualityTier.UHD,
        dev.astatin3.ma.camera.domain.VideoQualityTier.FHD,
        dev.astatin3.ma.camera.domain.VideoQualityTier.HD,
        dev.astatin3.ma.camera.domain.VideoQualityTier.SD,
    ).firstOrNull { candidate ->
        (privateSizes.isEmpty() || privateSizes.any {
            it.width == candidate.width && it.height == candidate.height
        }) && CodecSupport.supportsVideoBitrate(
            mime, candidate.width, candidate.height, 30, candidate.baseBitrateBps
        )
    } ?: dev.astatin3.ma.camera.domain.VideoQualityTier.FHD
    boundVideoQualityTier = tier

    val decision = computeAdaptiveBitrateDecision(tier, useAv1 = useAv1, useHevc = useHevc)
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

    // Camera2 id for the selected lens (CameraManager ids only, never the
    // lens's logical id — see the slo-mo glue for the same contract).
    val cameraId = cameraId0
    if (cameraId == null) {
        Log.error("Camera2Recorder", "No Camera2 id for facing $facing0; recording not started")
        com.vayunmathur.library.util.AppMessages.show(
            app.getString(dev.astatin3.ma.camera.R.string.camera_recording_failed)
        )
        return
    }

    val timestamp = MediaStoreSaver.timestamp()
    val displayName = "${recordingPrefix(recordingMode)}_$timestamp"
    val cacheFile = java.io.File(app.cacheDir, "VID_$timestamp.mp4")
    val audioEnabled = !timed &&
        (recordingMode == CameraMode.VIDEO || recordingMode == CameraMode.CINEMATIC) &&
        !micMutedMutable.value

    val config = CustomRecordingConfig(
        width = tier.width,
        height = tier.height,
        fps = 30,
        videoMime = mime,
        audioEnabled = audioEnabled,
        // Physical mic from the bind-time snapshot (held during a take).
        audioInputDevice = bindTimeSettings.value.audioInputDevice,
        // Rotation decided at record start from this lens's sensor
        // orientation + the physical display rotation.
        orientationDegrees = snapshot0?.let {
            captureRotationDegrees(it.sensorOrientationDegrees, it.lensFacing)
        } ?: 0,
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
    // Release the preview session BEFORE arming the recording: teardownSession()
    // stops any live engine, and an armed-but-pending recording is stopped by it
    // too (it clears startPending and deletes the output file).
    teardownSession()
    camera2RecordingState.engine = engine
    camera2RecordingState.outputFile = cacheFile
    camera2RecordingState.displayName = displayName
    camera2RecordingState.mode = recordingMode
    camera2RecordingState.timestamp = timestamp

    // The engine owns the camera device: the preview session (Camera2 or
    // any transitional binding) must release it first. Flipping the
    // recording flag switches the viewfinder to the recording preview;
    // that preview's TextureView publishes its own surface, and only
    // then does the engine open the camera against it (see
    // registerRecordingPreviewSurface) — the session's preview target
    // and the on-screen view are the same surface by construction.
    camera2RecordingState.pendingCameraId = cameraId
    camera2RecordingState.pendingAudioEnabled = audioEnabled
    camera2RecordingState.previewStreamSize =
        dev.astatin3.ma.camera.platform.camera2.FrameSize(
            minOf(tier.width, RECORDING_PREVIEW_MAX_WIDTH),
            minOf(tier.height, RECORDING_PREVIEW_MAX_HEIGHT),
        )
    camera2RecordingState.startPending = true
    camera2RecordingState.startLaunched = false
    camera2RecordingState.timedCaptureStopJob?.cancel()
    camera2RecordingState.timedCaptureStopJob = null
    camera2RecordingState.timedCaptureSeconds = timedSeconds
    camera2RecordingMutable.value = true
    // teardownSession() above cleared isCapturing; a timed capture keeps the
    // shutter busy until its clip has been finalized.
    if (timed) isCapturingMutable.value = true
    // A pending start whose recording preview never publishes a surface would
    // latch recordingActive forever, leaving the record button dead (presses only
    // cancel the pending start). Abort it back to the live preview instead.
    viewModelScope.launch {
        delay(PENDING_START_TIMEOUT_MS)
        val state = camera2RecordingState
        if (state.startPending && !state.startLaunched) {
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
    val state = camera2RecordingState
    if (
        !dev.astatin3.ma.camera.platform.camera2.RecordingPreviewPolicy.shouldStartEngine(
            startPending = state.startPending,
            alreadyLaunched = state.startLaunched,
            previewSurfaceAvailable = true,
        )
    ) {
        return
    }
    val engine = state.engine ?: return
    val cacheFile = state.outputFile ?: return
    val cameraId = state.pendingCameraId ?: return
    state.startLaunched = true
    // A short settle lets the previous preview session finish closing
    // before the engine opens the camera device itself.
    viewModelScope.launch {
        delay(RECORDING_SETTLE_MS)
        if (!camera2RecordingMutable.value) { // stopped during settle
            state.startLaunched = false
            return@launch
        }
        try {
            engine.start(
                VideoRecordingRequest(
                    cacheFile,
                    cameraId = cameraId,
                    previewSurface = surface,
                    audioEnabled = state.pendingAudioEnabled,
                )
            ) { outcome ->
                onCamera2RecordingFinalized(outcome)
            }
            state.startPending = false
            // A timed Motion Photo capture never enters the recording UI: no
            // red stop button, no paused snapshot, no duration readout. Its
            // auto-stop is scheduled once the engine streams frames.
            if (state.timedCaptureSeconds == null) {
                isRecordingMutable.value = true
                startRecordingTimer()
            }
        } catch (e: Exception) {
            Log.error("Camera2Recorder", "Camera2 recording failed to start", e)
            state.engine = null
            state.startPending = false
            state.startLaunched = false
            state.previewSurface = null
            state.previewStreamSize = null
            state.pendingCameraId = null
            state.timedCaptureStopJob?.cancel()
            state.timedCaptureStopJob = null
            state.timedCaptureSeconds = null
            camera2RecordingMutable.value = false
            isCapturingMutable.value = false
            cacheFile.delete()
            com.vayunmathur.library.util.AppMessages.show(
                app.getString(dev.astatin3.ma.camera.R.string.camera_recording_failed)
            )
        }
    }
}

/**
 * Starts a timed capture's clock once the engine reports its session is
 * streaming (frames are actually being encoded), then stops the recording
 * after the configured length. Posting to main keeps the stop and the
 * state writes on the same thread as the rest of the recording state.
 */
private fun CameraViewModel.onRecordingStreaming() {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        val state = camera2RecordingState
        val seconds = state.timedCaptureSeconds ?: return@post
        if (!camera2RecordingMutable.value || state.timedCaptureStopJob != null) return@post
        state.timedCaptureStopJob = timedCaptureScope.launch {
            delay(seconds * 1000L)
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
    if (camera2RecordingState.engine == null) return
    stopCamera2Recording()
}

/** Stops the in-flight Camera2 recording (or cancels a pending start). */
fun CameraViewModel.stopCamera2Recording() {
    val engine = camera2RecordingState.engine
    camera2RecordingState.timedCaptureStopJob?.cancel()
    camera2RecordingState.timedCaptureStopJob = null
    stopRecordingTimer()
    isRecordingMutable.value = false
    if (engine == null) {
        camera2RecordingState.timedCaptureSeconds = null
        isCapturingMutable.value = false
        camera2RecordingMutable.value = false
        return
    }
    if (camera2RecordingState.startPending) {
        // Record pressed and stopped again before the preview surface
        // arrived / the settle elapsed: the engine never opened the
        // camera, so there is nothing to drain or finalize — just
        // cancel the pending start and restore the preview state.
        camera2RecordingState.startPending = false
        camera2RecordingState.engine = null
        camera2RecordingState.outputFile?.delete()
        camera2RecordingState.outputFile = null
        camera2RecordingState.previewSurface = null
        camera2RecordingState.previewStreamSize = null
        camera2RecordingState.pendingCameraId = null
        camera2RecordingState.timedCaptureSeconds = null
        camera2RecordingMutable.value = false
        isCapturingMutable.value = false
        return
    }
    // engine.stop() joins its drain threads; run it off the main thread.
    // The outcome callback (save/error + preview restore) fires from there.
    // A timed capture finalizes in its own scope so the clip still lands
    // when the screen is going away (and viewModelScope is cancelled).
    val scope = if (camera2RecordingState.timedCaptureSeconds != null) {
        timedCaptureScope
    } else {
        viewModelScope
    }
    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
        engine.stop()
    }
}

/** Finalize for the Camera2 engine: save the staged file or surface the error. */
private fun CameraViewModel.onCamera2RecordingFinalized(outcome: VideoRecordingOutcome) {
    val cacheFile = outcome.outputFile
    val timed = camera2RecordingState.timedCaptureSeconds != null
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
    camera2RecordingState.timedCaptureStopJob?.cancel()
    camera2RecordingState.timedCaptureStopJob = null
    camera2RecordingState.timedCaptureSeconds = null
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
        saveVideoStaged(displayName, fileToSave)?.let { setLastCaptureUri(it) }
        fileToSave.delete()
    }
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
