package dev.astatin3.ma.camera.platform

import android.net.Uri
import com.vayunmathur.library.log.Log
import androidx.lifecycle.viewModelScope
import dev.astatin3.ma.camera.data.saveProcessedStill
import dev.astatin3.ma.camera.data.saveStillBytes
import dev.astatin3.ma.camera.data.setLastCaptureUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Shutter-timer countdown tick (1s). */
internal const val TIMER_TICK_MS = 1000L

/** Poll step while waiting for AE to converge before a ZSL capture. */
private const val AE_CONVERGENCE_POLL_MS = 50L

/**
 * Longest the shutter waits for AE convergence before a ZSL capture. AE normally
 * reconverges in a few hundred ms after a lighting change; past this the shot is
 * taken anyway (a slightly-off exposure beats a dead shutter, e.g. under flickering
 * light where AE keeps searching).
 */
private const val AE_CONVERGENCE_TIMEOUT_MS = 1200L

/**
 * Whether [state] (a CameraMetadata.CONTROL_AE_STATE_*) means the newest ZSL-buffered
 * frame is exposed for the current scene. CONVERGED is the steady state; LOCKED is the
 * user's own AE lock, whose exposure is intentional. A null state (the HAL hasn't
 * reported yet, so the ring buffer can't hold a stale frame either) doesn't gate.
 * SEARCHING / PRECAPTURE / FLASH_REQUIRED mean AE hasn't settled on this scene yet:
 * the buffer's newest converged frame still carries the previous scene's exposure,
 * which is the intermittent strong overexposure seen in auto mode.
 */
internal fun aeStateReadyForCapture(state: Int?): Boolean = when (state) {
    null,
    android.hardware.camera2.CameraMetadata.CONTROL_AE_STATE_CONVERGED,
    android.hardware.camera2.CameraMetadata.CONTROL_AE_STATE_LOCKED -> true
    else -> false
}

/** True when the preview's AE has converged (or never reported) for this scene. */
internal fun CameraViewModel.isAeConvergedForCapture(): Boolean = aeStateReadyForCapture(lastAeState)

/**
 * Waits until AE reports convergence, bounded by [timeoutMs]. Only meaningful for a
 * ZSL-bound still capture: the regular pipeline runs its own precapture convergence,
 * so it never waits. Returns false on timeout (the caller captures anyway).
 */
internal suspend fun CameraViewModel.awaitAeConvergence(timeoutMs: Long = AE_CONVERGENCE_TIMEOUT_MS): Boolean {
    if (!stillCaptureIsZsl() || isAeConvergedForCapture()) return true
    return withTimeoutOrNull(timeoutMs) {
        while (!isAeConvergedForCapture()) delay(AE_CONVERGENCE_POLL_MS)
        true
    } ?: false
}

fun CameraViewModel.takePhoto() {
    // Second tap cancels an armed timer, mirroring toggleRecording().
    if (timerCountdownMutable.value > 0) {
        cancelTimerCountdown()
        return
    }
    if (isCapturingMutable.value || burstActiveMutable.value) return
    val timer = timerDurationMutable.value
    if (timer.seconds > 0) {
        timerCountdownJob = viewModelScope.launch {
            for (i in timer.seconds downTo 1) {
                timerCountdownMutable.value = i
                kotlinx.coroutines.delay(TIMER_TICK_MS)
            }
            timerCountdownMutable.value = 0
            timerCountdownJob = null
            capturePhoto()
        }
    } else {
        capturePhoto()
    }
}

internal fun CameraViewModel.capturePhoto() {
    if (isCapturingMutable.value || burstActiveMutable.value) return
    val session = activeCamera2Session ?: return
    // Claim in-flight synchronously so a second shutter tap (or a stacked
    // timer firing) can't start a concurrent capture.
    isCapturingMutable.value = true
    val route = routeStillCapture()
    // Motion Photo: a plain PHOTO press records one silent clip through the
    // video engine instead of taking a still. It starts before the still
    // pipeline touches the preview session, and never waits on the ZSL AE
    // gate (there is no reprocessed frame to protect).
    if (route == StillRoute.MOTION_PHOTO) {
        captureMotionPhoto()
        return
    }
    // Plain stills take the direct Camera2 route; everything
    // StillEnginePolicy excludes (night/processed/burst/result) routes to
    // its dedicated Camera2 path below.
    if (tryCaptureCamera2Still()) return
    // A ring (ZSL) press reprocesses the newest converged frame. While AE
    // is still searching after a lighting change that frame is exposed
    // for the previous scene, so hold the shutter until AE converges —
    // zero added latency in steady light, where it already has.
    if (stillCaptureIsZsl() && !isAeConvergedForCapture()) {
        viewModelScope.launch {
            awaitAeConvergence()
            // Teardown claims the flag while we wait; a dead session must not capture.
            if (!isCapturingMutable.value || activeCamera2Session !== session) return@launch
            captureStillRoute(route)
        }
    } else {
        captureStillRoute(route)
    }
}

/** Routes the claimed shutter press to its capture path (see [routeStillCapture]). */
private fun CameraViewModel.captureStillRoute(route: StillRoute) {
    when (route) {
        StillRoute.NIGHT -> captureNightPhoto()
        StillRoute.MOTION_PHOTO -> captureMotionPhoto()
        StillRoute.SINGLE -> captureSinglePhoto()
    }
}

/** Which capture path a shutter press takes; chosen by [routeStillCapture]. */
internal enum class StillRoute { SINGLE, NIGHT, MOTION_PHOTO }

/**
 * Picks the capture path for a shutter press. [StillRoute.MOTION_PHOTO] is a plain
 * PHOTO press with the Motion Photo setting on: one silent clip through the video
 * engine, saved as an ordinary `.mp4` instead of a still.
 */
internal fun CameraViewModel.routeStillCapture(): StillRoute = when {
    // Night Sight mode (or auto-engaged night): the preview is bound with the vendor NIGHT
    // extension, so a plain single capture through that ImageCapture lets the vendor pipeline
    // produce the multi-frame night image.
    nightPreviewActiveMutable.value -> StillRoute.SINGLE
    nightCaptureApplies() -> StillRoute.NIGHT
    // A still with a long manual shutter must lock the full exposure; the
    // preview runs a capped split, so take the single path instead.
    stillExposureOverrideRequired() -> StillRoute.SINGLE
    motionPhotoEligible() -> StillRoute.MOTION_PHOTO
    else -> StillRoute.SINGLE
}

/**
 * Whether a shot takes the night path (multi-frame burst, or the single-frame long-exposure
 * override): night mode active, exposure fully auto and flash off. The night paths lock AE off
 * (CONTROL_AE_MODE_OFF) with a forced long exposure, which breaks flash metering/timing and
 * double-exposes (issue #721); with flash on the shot stays an instant flash photo with no
 * long-exposure countdown overlay. Also requires a non-ZSL ImageCapture: a ZSL capture returns
 * a frame buffered before the AE lock, so a night shot fired in the moment before the session
 * rebinds without ZSL (see [CameraViewModel.zslCompatible]) takes a plain photo instead (#914).
 */
internal fun CameraViewModel.nightCaptureApplies(): Boolean {
    val nightAuto = nightModeActive.value && isExposureAuto()
    return nightAuto && flashModeMutable.value == FlashMode.OFF && !stillCaptureIsZsl()
}

/** True when the live Camera2 session holds a YUV ring (zero-shutter-lag) output. */
internal fun CameraViewModel.stillCaptureIsZsl(): Boolean =
    activeCamera2Session?.hasRingOutput == true

/**
 * Whether a plain PHOTO press takes the Motion Photo path: the setting is on and
 * this is a normal in-app PHOTO capture (not a caller's capture-for-result).
 *
 * The clip is an ordinary silent video, and the still is never written, so the
 * still-only preconditions (AVIF selection, 4:3 native size, no warmth/shadows
 * bake) no longer apply: the selected format and still crop are irrelevant to
 * the recording, and the bake cannot be applied to the video.
 */
internal fun CameraViewModel.motionPhotoEligible(): Boolean =
    motionPhotoDurationMutable.value.isEnabled &&
        cameraModeMutable.value == CameraMode.PHOTO &&
        !captureForResult

/**
 * Starts a press-and-hold burst: standard single-frame captures fired back-to-back (one in
 * flight at a time) with `IMG_<ts>_BURSTn` names, until [stopBurst] or [CameraViewModel.BURST_MAX]
 * is reached. Uses the plain capture path (no night/manual special-casing).
 */
fun CameraViewModel.startBurst() {
    if (burstActiveMutable.value || isCapturingMutable.value) return
    // A burst is immediate: an armed shutter timer no longer applies.
    cancelTimerCountdown()
    val session = activeCamera2Session ?: return
    // Mark both in-flight: a single capture must not start mid-burst and a burst must not
    // start mid-capture. Releasing the shutter always goes through finishBurst().
    isCapturingMutable.value = true
    burstActiveMutable.value = true
    burstCountMutable.value = 0
    // Long manual shutter: lock the full still exposure for the burst's frames (the
    // live preview otherwise runs the capped split) and restore it when the burst ends.
    val burstSplit = currentExposureSplit()?.takeIf { it.stillOverrideRequired }
    var burstExposureLocked = false

    fun finishBurst() {
        burstActiveMutable.value = false
        isCapturingMutable.value = false
        if (burstExposureLocked) {
            burstExposureLocked = false
            applyManualControls()
        }
    }

    fun shootNext(n: Int) {
        if (!burstActiveMutable.value || n > CameraViewModel.BURST_MAX) {
            finishBurst()
            return
        }
        // Every frame lands through saveCamera2Still, which routes the
        // selected format (AVIF via the processed encoder, JPEG/JPEG_R
        // as bytes) exactly like a plain single.
        session.capture(
            mirrored = mirrorCaptures,
            jpegQuality = jpegQualityMutable.value,
            callback = object : dev.astatin3.ma.camera.platform.camera2.Camera2Session.StillCallback {
                override fun onStillCaptured(still: dev.astatin3.ma.camera.platform.camera2.CapturedStill) {
                    viewModelScope.launch {
                        val uri = kotlinx.coroutines.withContext(Dispatchers.IO) {
                            runCatching { saveCamera2Still(still) }
                                .onFailure { Log.error("CameraViewModel", "Burst frame $n save failed", it) }
                                .getOrNull()
                        }
                        burstCountMutable.value = n
                        uri?.let { setLastCaptureUri(it) }
                        shootNext(n + 1)
                    }
                }

                override fun onStillFailed(message: String) {
                    Log.error("CameraViewModel", "Burst frame $n failed: $message")
                    shootNext(n + 1)
                }
            },
        )
    }

    if (burstSplit != null) {
        session.setManualExposure(burstSplit.stillNanos, burstSplit.stillIso)
        burstExposureLocked = true
    }
    shootNext(1)
}

fun CameraViewModel.stopBurst() {
    // Release path for the press-and-hold gesture: only clears the loop flag. The in-flight
    // frame's save callback finishes the sequence (finishBurst) so a release between frames
    // still lands the shot already exposing.
    burstActiveMutable.value = false
}

/**
 * Captures a Motion Photo: one fixed-length silent clip through the video
 * engine, saved as an ordinary `.mp4` (no JPEG, no trailer). The shutter
 * feedback fires now, and [CameraViewModel.isCapturing] stays claimed until
 * the clip has been finalized.
 */
internal fun CameraViewModel.captureMotionPhoto() {
    emitShutterFeedback()
    startRecording(timedSeconds = motionPhotoDurationMutable.value.seconds)
    // startRecording refuses when it has no camera id (it surfaces the
    // error itself); the shutter must not stay claimed with no clip coming.
    // The in-session take does not set camera2Recording but is owned by its
    // recorder, so keep isCapturing claimed until that recorder reports.
    if (!camera2RecordingMutable.value && camera2RecordingState.motionRecorder == null) {
        isCapturingMutable.value = false
    }
}

/** Signals the UI that the sensor started exposing a still. */
internal fun CameraViewModel.emitShutterFeedback() {
    shutterFeedbackMutable.tryEmit(Unit)
}

/**
 * Routes the night shutter: prefer CameraX Extensions NIGHT (vendor multi-frame processing)
 * when it's usable on this device, otherwise fall back to the custom burst + Rust merge. Uses
 * nightExtensionUsable (the gated/failure-cached value) so a device where the extension can't
 * bind (GrapheneOS/Pixel) goes straight to the working custom path instead of failing.
 */
internal fun CameraViewModel.captureNightPhoto() {
    // Phase 6: a gated, probed, cache-clear Camera2 extension session takes
    // the shot first (ExtensionsEnginePolicy). With the gate on (default)
    // this still needs a live session + probe; a miss routes below unchanged.
    if (tryCaptureCamera2NightExtension()) return
    // Depth Phase 2: explicitly-selected RAW night on the dual ring.
    // Gate-default-on; a policy miss returns false and routing below
    // (extension, then YUV burst) runs exactly as before.
    if (tryCaptureCamera2RawNight()) return
    // Custom burst + Rust merge on the Camera2 session (the CameraX
    // extension route is gone with CameraX).
    captureNightPhotoCustom()
}
