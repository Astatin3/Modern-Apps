package dev.astatin3.ma.camera.ui

import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.astatin3.ma.camera.platform.CameraViewModel
import dev.astatin3.ma.camera.platform.camera2.PreviewSurfaceBridge
import dev.astatin3.ma.camera.platform.camera2.PreviewSurfaceEvent
import dev.astatin3.ma.camera.platform.registerRecordingPreviewSurface

/**
 * Viewfinder while a Camera2 recording owns the camera.
 *
 * The TextureView is unremarkable on purpose: it creates and owns its
 * own SurfaceTexture exactly like every other (working) preview in
 * this UI, and the [PreviewSurfaceBridge] publishes the view's own
 * Surface to the ViewModel. The recording engine is started against
 * that surface, so its preview target and the on-screen view are the
 * same surface by construction.
 *
 * The previous wiring did the inverse — the engine created a detached
 * `SurfaceTexture`, the HAL wrote preview frames into a `Surface`
 * wrapping it, and this composable adopted that foreign texture via
 * `TextureView.setSurfaceTexture`. A TextureView renders the texture
 * it owns; the adopted texture was never the view's own surface, so
 * the viewfinder stayed black for the whole recording while the
 * encoder kept recording. Do not reintroduce an engine-owned texture
 * here.
 */
@Composable
internal fun Camera2RecordingPreview(
    viewModel: CameraViewModel,
    modifier: Modifier = Modifier,
) {
    // The bridge callback needs the bridge itself (to pin the buffer
    // size before the surface is registered, hence before the engine
    // configures its session against it); events only fire after
    // attachTo below, by which time the assignment has happened.
    lateinit var bridge: PreviewSurfaceBridge
    fun pinRecordingStream() {
        val state = viewModel.camera2RecordingState
        val size = state.previewStreamSize ?: return
        // Same treatment as the live preview: pin the recording stream's
        // buffer and install the centre-crop FILL transform. The recording
        // stream is the recording tier (e.g. 1920x1080) while the view box is
        // the mode's box (3:4), so without this the TextureView stretches the
        // stream to the box and the whole recording viewfinder is squished.
        bridge.setPreviewStream(
            size,
            state.previewSensorOrientationDegrees,
            state.previewLensFacing,
        )
    }
    bridge = remember(viewModel) {
        PreviewSurfaceBridge { event ->
            when (event) {
                is PreviewSurfaceEvent.Available -> {
                    pinRecordingStream()
                    viewModel.registerRecordingPreviewSurface(event.surface)
                }
                is PreviewSurfaceEvent.SizeChanged -> {
                    pinRecordingStream()
                    viewModel.registerRecordingPreviewSurface(event.surface)
                }
                is PreviewSurfaceEvent.Destroyed ->
                    viewModel.registerRecordingPreviewSurface(null)
            }
        }
    }
    DisposableEffect(bridge) {
        onDispose { viewModel.registerRecordingPreviewSurface(null) }
    }
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { view -> bridge.attachTo(view) }
        },
        modifier = modifier,
    )
}
