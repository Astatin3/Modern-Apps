package dev.astatin3.ma.camera.platform

import com.vayunmathur.library.log.Log
import kotlinx.coroutines.delay

/** First pause of the session-bind backoff ladder. */
internal const val SESSION_BIND_RETRY_INITIAL_DELAY_MS = 300L

/** Ceiling of the session-bind backoff ladder. */
internal const val SESSION_BIND_RETRY_MAX_DELAY_MS = 2_000L

/** Next rung of the backoff ladder: double the pause, capped at [maxDelayMs]. */
internal fun nextSessionBindRetryDelay(
    currentMs: Long,
    maxDelayMs: Long = SESSION_BIND_RETRY_MAX_DELAY_MS,
): Long = (currentMs * 2).coerceAtMost(maxDelayMs)

/**
 * Retries [bind] on an unbounded backoff ladder (300 ms, 600 ms, 1200 ms,
 * then every 2 s) until it succeeds. The pause comes before each attempt, so
 * a caller that already tried once keeps the ladder's first rung. There is no
 * attempt cap: the viewfinder keeps retrying for as long as its owner lives.
 *
 * Cancellation is never swallowed: a
 * [kotlinx.coroutines.CancellationException] from [bind] or [delayFn]
 * propagates, so a session-key change (mode/lens/lifecycle/settings rebind)
 * or the screen's disposal cancels an in-flight ladder immediately.
 */
internal suspend fun runSessionBindWithBackoff(
    initialDelayMs: Long = SESSION_BIND_RETRY_INITIAL_DELAY_MS,
    maxDelayMs: Long = SESSION_BIND_RETRY_MAX_DELAY_MS,
    delayFn: suspend (Long) -> Unit = { delay(it) },
    bind: suspend () -> Boolean,
) {
    var delayMs = initialDelayMs
    while (true) {
        delayFn(delayMs)
        if (bind()) return
        delayMs = nextSessionBindRetryDelay(delayMs, maxDelayMs)
    }
}

/**
 * Tears down the transient capture/recording state for a rebind. The
 * Camera2 sessions themselves are owned by their preview composables
 * (Camera2Preview / Camera2NightPreview / Camera2SloMoPreview), whose
 * disposal closes them; this only resets the shared ViewModel state a
 * dead session must not leave behind (phantom recording indicators,
 * stuck capturing flags, timers, motion frames).
 */
fun CameraViewModel.teardownSession() {
    sessionTeardownCount++
    // Stop any in-flight Camera2 recordings: a rebind across a live
    // recording would otherwise leave its engine owning a closed camera.
    // An armed-but-not-yet-started recording is cancelled too.
    if (
        camera2RecordingState.engine != null ||
        camera2RecordingState.startPending ||
        camera2RecordingState.motionRecorder != null
    ) {
        stopCamera2Recording()
    }
    if (camera2RecordingState.sloMoControl != null && isRecordingMutable.value) {
        stopCamera2SloMoRecording()
    }
    recordingTimerJob?.cancel()
    recordingTimerJob = null
    timerCountdownJob?.cancel()
    timerCountdownJob = null
    isRecordingMutable.value = false
    recordingPausedMutable.value = false
    recordingDurationSecMutable.value = 0
    timerCountdownMutable.value = 0
    // A Motion Photo clip still finalizing on its own scope owns the
    // shutter-busy flag until it reports; clearing it here would let a new
    // capture overwrite its state mid-finalize.
    if (camera2RecordingState.motionRecorder == null) {
        isCapturingMutable.value = false
    }
    stopLongExposureCountdown()
    photoSessionActiveMutable.value = false
    analysisStreamActiveMutable.value = false
    nightPreviewActiveMutable.value = false
    highSpeedActiveMutable.value = false
    videoSessionActiveMutable.value = false
    videoSnapshotSupportedMutable.value = false
    focusLockedMutable.value = false
    // Note: night-mode detection is intentionally NOT reset here. Teardown
    // runs on every night<->normal preview rebind, and resetting would clear
    // nightModeActive mid-swap and thrash the session. Explicit resets live in
    // switchCameraMode / flipCamera instead.
    //
    // Manual shutter/ISO are likewise NOT reset: applyManualControls()
    // pushes them onto the live Camera2 session and readManualControlRanges()
    // re-asserts them after a rebind. Resetting silently wiped the user's pro
    // settings on every mode switch.
    Log.dev("CameraSessions", "teardownSession() #${sessionTeardownCount}")
}

/** The pure lens-facing model for the currently selected facing. */
internal fun CameraViewModel.currentLensFacing(): dev.astatin3.ma.camera.domain.LensFacing =
    if (lensFacingMutable.value == android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT) {
        dev.astatin3.ma.camera.domain.LensFacing.FRONT
    } else {
        dev.astatin3.ma.camera.domain.LensFacing.BACK
    }

private fun FlashMode.toFlashSetting(): dev.astatin3.ma.camera.domain.FlashSetting = when (this) {
    FlashMode.ON -> dev.astatin3.ma.camera.domain.FlashSetting.ON
    FlashMode.OFF -> dev.astatin3.ma.camera.domain.FlashSetting.OFF
    FlashMode.AUTO -> dev.astatin3.ma.camera.domain.FlashSetting.AUTO
}

/** How the next still will be illuminated for the bound lens + user setting. */
internal fun CameraViewModel.currentFlashResolution(): dev.astatin3.ma.camera.domain.FlashResolution =
    dev.astatin3.ma.camera.domain.FlashModePolicy.resolve(
        currentLensFacing(),
        hasFlashUnitMutable.value,
        flashModeMutable.value.toFlashSetting(),
    )
