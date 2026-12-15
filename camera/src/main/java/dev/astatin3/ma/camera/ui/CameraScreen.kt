package dev.astatin3.ma.camera.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Motion
import com.vayunmathur.library.ui.animatedFloat
import com.vayunmathur.library.ui.findActivity
import com.vayunmathur.library.util.NavBackStack
import dev.astatin3.ma.camera.Route
import dev.astatin3.ma.camera.data.cycleAspectRatio
import dev.astatin3.ma.camera.data.setFlashMode
import dev.astatin3.ma.camera.data.setTimerDuration
import dev.astatin3.ma.camera.data.toggleGrid
import dev.astatin3.ma.camera.data.toggleLevel
import dev.astatin3.ma.camera.data.toggleTorch
import dev.astatin3.ma.camera.platform.CameraMode
import dev.astatin3.ma.camera.platform.CameraViewModel
import dev.astatin3.ma.camera.platform.FlashMode
import dev.astatin3.ma.camera.platform.TimerDuration
import dev.astatin3.ma.camera.platform.capturePhotoForResult
import dev.astatin3.ma.camera.platform.setQrResult
import dev.astatin3.ma.camera.platform.startPanorama
import dev.astatin3.ma.camera.platform.startPhotosphere
import dev.astatin3.ma.camera.platform.stopPanorama
import dev.astatin3.ma.camera.platform.stopPhotosphere
import dev.astatin3.ma.camera.platform.takePhoto
import dev.astatin3.ma.camera.platform.toggleHighSpeedRecording
import dev.astatin3.ma.camera.platform.toggleMicMuted
import dev.astatin3.ma.camera.platform.toggleRecording

@Composable
fun CameraScreen(
    backStack: NavBackStack<Route>,
    viewModel: CameraViewModel,
    onCaptureResult: ((Bitmap?) -> Unit)? = null,
    // Screenshot/preview fake viewfinder provider only. Production default is
    // null and MainActivity never passes it, so on device the live camera
    // surfaces always serve; screenshotTest fixtures pass a deterministic
    // fake scene instead of rendering a black TextureView pane.
    screenshotFakePreview: (@Composable (Modifier) -> Unit)? = null,
) {
    val view = LocalView.current
    val state = rememberCameraScreenState(viewModel)

    // A take must outlive the screen timeout: without keep-screen-on the system
    // disables the camera when the display sleeps (CAMERA_DISABLED), aborting the
    // recording mid-flight. Held for every recording flag, released on stop/dispose.
    val keepScreenOn = state.isRecording || state.camera2Recording || state.isCapturing
    val window = LocalContext.current.findActivity()?.window
    DisposableEffect(keepScreenOn, window) {
        val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (keepScreenOn) window?.addFlags(flag) else window?.clearFlags(flag)
        onDispose { if (keepScreenOn) window?.clearFlags(flag) }
    }

    // The shutter action, shared by the on-screen button and the volume-key (hardware) shutter.
    val performCapture: () -> Unit = {
        // Post to the view's message queue: the hardware-shutter path collects shutterEvents
        // off the composition thread, and performHapticFeedback must run on the UI thread
        // (ThreadConstraint lint). post{} is a no-op hop when already on the UI thread.
        view.post {
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
        if (state.longExposureProgress <= 0f) when {
            state.cameraMode == CameraMode.PHOTOSPHERE -> {
                if (state.panoSweeping) viewModel.stopPhotosphere() else viewModel.startPhotosphere()
            }
            state.cameraMode == CameraMode.PANORAMA -> {
                if (state.panoSweeping) viewModel.stopPanorama() else viewModel.startPanorama()
            }
            state.isSloMo -> viewModel.toggleHighSpeedRecording()
            state.isPhotoType -> {
                if (onCaptureResult != null) {
                    viewModel.capturePhotoForResult(
                        onSaved = { thumbnail -> onCaptureResult(thumbnail) },
                        onError = { /* stay in camera so the user can retry */ }
                    )
                } else {
                    viewModel.takePhoto()
                }
            }
            else -> viewModel.toggleRecording()
        }
    }
    val currentCapture by rememberUpdatedState(performCapture)

    CameraScreenEffects(state = state, viewModel = viewModel, onCapture = { currentCapture() })

    // Tracks physical orientation purely to rotate the on-screen control icons.
    val animatedRotation = animatedFloat(
        target = state.deviceRotation.toFloat(),
        spec = Motion.over(300)
    )

    AppScaffold(
        topBar = {},
        containerColor = Color.Black
    ) { padding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(padding)) {
            // Fractional overlay offsets so pills scale with window height on
            // wide/short desktop windows instead of fixed dp (was 280/60/100dp).
            val qrBottomPadding = maxHeight * 0.3f
            val indicatorTopPadding = maxHeight * 0.07f
            val focusTopPadding = maxHeight * 0.12f
            Column(modifier = Modifier.fillMaxSize()) {
                CameraTopBar(
                    flashMode = state.flashMode,
                    torchEnabled = state.torchEnabled,
                    hasFlashUnit = state.hasFlashUnit,
                    screenFlashAvailable = state.screenFlashAvailable,
                    gridEnabled = state.gridEnabled,
                    levelEnabled = state.levelEnabled,
                    aspectRatio = state.aspectRatio,
                    stillCropEnabled = state.cameraMode == CameraMode.PHOTO || state.cameraMode == CameraMode.PORTRAIT,
                    isPhotoType = state.isPhotoType,
                    isVideoType = state.isVideoType,
                    micMuted = state.micMuted,
                    timerDuration = state.timerDuration,
                    onFlashToggle = {
                        if (state.torchEnabled) {
                            viewModel.toggleTorch()
                        } else {
                            val next = when (state.flashMode) {
                                FlashMode.OFF -> FlashMode.ON
                                FlashMode.ON -> FlashMode.AUTO
                                FlashMode.AUTO -> FlashMode.OFF
                            }
                            viewModel.setFlashMode(next)
                        }
                    },
                    onTorchToggle = { viewModel.toggleTorch() },
                    onGridToggle = { viewModel.toggleGrid() },
                    onLevelToggle = { viewModel.toggleLevel() },
                    onAspectCycle = { viewModel.cycleAspectRatio() },
                    onMicToggle = { viewModel.toggleMicMuted() },
                    onTimerCycle = {
                        val next = when (state.timerDuration) {
                            TimerDuration.NONE -> TimerDuration.ONE
                            TimerDuration.ONE -> TimerDuration.THREE
                            TimerDuration.THREE -> TimerDuration.FIVE
                            TimerDuration.FIVE -> TimerDuration.TEN
                            TimerDuration.TEN -> TimerDuration.NONE
                        }
                        viewModel.setTimerDuration(next)
                    },
                    iconRotation = animatedRotation
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clipToBounds(),
                    contentAlignment = Alignment.Center
                ) {
                    CameraPreviewBox(
                        state = state,
                        viewModel = viewModel,
                        animatedRotation = animatedRotation,
                        screenshotFakePreview = screenshotFakePreview,
                    )
                }

                CameraBottomControls(
                    state = state,
                    viewModel = viewModel,
                    backStack = backStack,
                    onCaptureResult = onCaptureResult,
                    onCapture = { currentCapture() },
                    animatedRotation = animatedRotation,
                )
            }

            CameraStatusIndicators(
                qrResult = state.qrResult,
                onDismissQr = { viewModel.setQrResult(null) },
                context = LocalContext.current,
                qrBottomPadding = qrBottomPadding,
                isRecording = state.isRecording,
                recordingDuration = state.recordingDuration,
                indicatorTopPadding = indicatorTopPadding,
                burstActive = state.burstActive,
                burstCount = state.burstCount,
                focusLocked = state.focusLocked,
                focusTopPadding = focusTopPadding,
            )
        }
    }
}
