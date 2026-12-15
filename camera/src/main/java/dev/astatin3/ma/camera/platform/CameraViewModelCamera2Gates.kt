package dev.astatin3.ma.camera.platform

import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.platform.camera2.Camera2BindKey

/**
 * Camera2 failure handling for [CameraViewModel]. Camera2 is the only
 * preview engine, so a preview bind failure never latches a fallback: the
 * preview composables retry on a backoff ladder until they bind. The one
 * exception is the NIGHT extension probe, whose latch selects the regular
 * preview engine instead of the extension.
 */

/** Registers the live slo-mo high-speed session (null when it leaves composition). */
internal fun CameraViewModel.registerCamera2HighSpeedSession(
    session: dev.astatin3.ma.camera.platform.camera2.Camera2HighSpeedSession?,
) {
    activeCamera2HighSpeedSession = session
}

/**
 * Records a Camera2 NIGHT extension preview configure/open failure for
 * [cameraId]: latches this bind key so the UI stops composing the
 * extension preview and serves the regular Camera2 preview instead.
 * Does NOT write the persisted 7-day failure cache — a probe/configure
 * miss here must not suppress the extension at capture time; only a
 * real capture failure does that (see `tryCaptureCamera2NightExtension`).
 */
fun CameraViewModel.onCamera2NightPreviewFailed(cameraId: String) {
    // Key on the CURRENT selected lens, not the (possibly stale) id the
    // failing composable captured: the startup seed is reconciled to the
    // enumerated lens in the background and the UI builds its key from the
    // current selection, so the latch must agree or it never reads as
    // latched.
    val keyId = selectedLensMutable.value?.logicalCameraId
        ?.takeIf { it.isNotEmpty() } ?: cameraId
    val key = Camera2BindKey
        .bindKey(keyId, cameraModeMutable.value)
    if (camera2NightFallbackBindKeyMutable.value == key) return
    camera2NightFallbackBindKeyMutable.value = key
    Log.status("Camera2Night", "Camera2 extension preview failed for $key; regular preview serves this session")
}

/** Clears the Camera2 night latch (new lens/mode). */
fun CameraViewModel.clearCamera2NightFallback() {
    camera2NightFallbackBindKeyMutable.value = null
}
