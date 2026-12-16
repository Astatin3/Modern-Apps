package dev.astatin3.ma.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.platform.CameraViewModel
import dev.astatin3.ma.camera.platform.camera2AnalysisConsumer
import dev.astatin3.ma.camera.platform.noteCamera2BindRequested
import dev.astatin3.ma.camera.platform.onCamera2NightPreviewFailed
import dev.astatin3.ma.camera.platform.onViewfinderZoomRatio
import dev.astatin3.ma.camera.platform.registerCamera2ExtensionSession
import dev.astatin3.ma.camera.platform.registerCamera2HighSpeedSession
import dev.astatin3.ma.camera.platform.registerCamera2Session
import dev.astatin3.ma.camera.platform.registerCamera2SloMoControl

/**
 * The viewfinder surface itself: the Camera2 preview (regular, NIGHT
 * extension, or slo-mo) behind its policy gate, otherwise a plain black
 * fill while the next bind settles. There is no bind-failure error surface:
 * a failed bind retries with backoff behind the black fill. Extracted from
 * [CameraPreviewBox]; overlays, effects and gestures stay with the caller.
 *
 * [screenshotFakePreview] is the screenshot/preview fake-provider seam: when
 * non-null it is drawn instead of every live surface and no Camera2 session
 * is touched. It defaults to null and no production caller passes it —
 * only `src/screenshotTest` fixtures (and Studio previews) may supply a
 * deterministic fake scene, so a fake frame can never appear on device.
 */
@Composable
internal fun CameraPreviewSurface(
    state: CameraScreenState,
    viewModel: CameraViewModel,
    previewModifier: Modifier,
    screenshotFakePreview: (@Composable (Modifier) -> Unit)? = null,
) {
    if (screenshotFakePreview != null) {
        screenshotFakePreview(previewModifier)
        return
    }
    val useCamera2Preview = state.useCamera2Preview
    val useCamera2NightPreview = state.useCamera2NightPreview
    val useCamera2SloMoPreview = state.useCamera2SloMoPreview

    if (
        dev.astatin3.ma.camera.platform.camera2.RecordingPreviewPolicy
            .viewfinder(state.camera2Recording) ==
        dev.astatin3.ma.camera.platform.camera2.RecordingViewfinder.RECORDING
    ) {
        // The recording engine owns the camera; the recording preview's
        // own TextureView surface is the engine's preview target.
        Camera2RecordingPreview(viewModel = viewModel, modifier = previewModifier)
        return
    }

    if (useCamera2SloMoPreview) {
        // Camera2 slo-mo preview: a failed bind retries behind the black
        // fill; it never surfaces an error screen.
        Camera2SloMoPreview(
            lensFacing = state.selectedLens?.facing,
            onSessionChanged = { session ->
                viewModel.registerCamera2HighSpeedSession(session)
            },
            onControlChanged = { control ->
                viewModel.registerCamera2SloMoControl(control)
            },
            modifier = previewModifier,
        )
    }

    if (useCamera2NightPreview) {
        // Camera2 NIGHT extension preview: registers the live extension
        // session so the night shutter can serve from Camera2. Takes
        // precedence over both regular previews; a probe/configure
        // failure latches the bind and the branch below serves instead.
        val nightCamera2Id = state.selectedLens?.logicalCameraId.orEmpty()
        if (nightCamera2Id.isNotEmpty()) {
            Camera2NightPreview(
                cameraId = nightCamera2Id,
                lensFacing = state.selectedLens?.facing,
                stillSize = state.stillSizeSelection,
                onSessionChanged = { session ->
                    viewModel.registerCamera2ExtensionSession(session)
                },
                onError = { viewModel.onCamera2NightPreviewFailed(nightCamera2Id) },
                modifier = previewModifier,
            )
        } else {
            Box(modifier = previewModifier.background(Color.Black))
        }
    }
    if (useCamera2Preview && !useCamera2NightPreview && !useCamera2SloMoPreview) {
        // Camera2 preview: TextureView-backed, same overlay tree /
        // RenderEffects below. The gate guarantees a resolved lens id.
        val motionPhotoDuration by viewModel.motionPhotoDuration.collectAsState()
        val motionPreRoll by viewModel.motionPreRoll.collectAsState()
        val motionFrameRate by viewModel.motionPhotoFrameRate.collectAsState()
        val motionQualityOptions by viewModel.motionQualityOptions.collectAsState()
        // Timed takes record at the motion-photo frame rate; the session's
        // motion plan is built from the same option so the in-session path
        // keeps matching after the rate changes.
        val motionQuality = dev.astatin3.ma.camera.domain.motionPhotoQualityOption(
            state.videoQualitySelection,
            motionFrameRate,
            motionQualityOptions,
        )
        val motionPhotoEnabled =
            state.cameraMode == dev.astatin3.ma.camera.platform.CameraMode.PHOTO &&
                motionPhotoDuration.isEnabled
        Camera2Preview(
            lensFacing = state.selectedLens?.facing,
            zoomRatio = state.zoomRatio,
            torchOn = state.torchEnabled,
            exposureCompEv = state.exposureComp,
            flashSetting = when (state.flashMode) {
                dev.astatin3.ma.camera.platform.FlashMode.ON ->
                    dev.astatin3.ma.camera.domain.FlashSetting.ON
                dev.astatin3.ma.camera.platform.FlashMode.AUTO ->
                    dev.astatin3.ma.camera.domain.FlashSetting.AUTO
                dev.astatin3.ma.camera.platform.FlashMode.OFF ->
                    dev.astatin3.ma.camera.domain.FlashSetting.OFF
            },
            onSessionChanged = { session ->
                viewModel.registerCamera2Session(session)
            },
            // Analysis wiring: the stable dispatching consumer;
            // the per-mode sink behind it (luma/QR/motion, bokeh,
            // panorama, video motion) is installed by the screen
            // effects — see Camera2AnalysisGlue.
            analysisConsumer = viewModel.camera2AnalysisConsumer(),
            motionPhotoEnabled = motionPhotoEnabled,
            videoCodec = state.videoCodec,
            videoQuality = motionQuality,
            requestedStillSize = state.stillSizeSelection,
            motionPreRollWindowMs =
                if (motionPhotoEnabled && motionPreRoll) motionPhotoDuration.millis else 0,
            onBindRequested = { viewModel.noteCamera2BindRequested() },
            modifier = previewModifier,
        )
    }
    if (!useCamera2Preview && !useCamera2NightPreview && !useCamera2SloMoPreview) {
        // Brief gap between a mode's teardown and the next session's first frame
        // (or a bind still retrying). A plain black fill, never an error surface.
        Box(modifier = previewModifier.background(Color.Black))
    }
}
