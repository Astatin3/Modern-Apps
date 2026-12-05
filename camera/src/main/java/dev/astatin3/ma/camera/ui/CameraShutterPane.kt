package dev.astatin3.ma.camera.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.astatin3.ma.camera.R
import dev.astatin3.ma.camera.platform.CameraMode

@Composable
internal fun CameraShutterPane(
    cameraMode: CameraMode,
    isRecording: Boolean,
    isCapturing: Boolean,
    recordingPaused: Boolean,
    videoSnapshotSupported: Boolean,
    galleryBitmap: android.graphics.Bitmap?,
    onCaptureResult: ((android.graphics.Bitmap?) -> Unit)?,
    onBurstStart: () -> Unit,
    onBurstStop: () -> Unit,
    onCapture: () -> Unit,
    onPauseResume: () -> Unit,
    onSnapshot: () -> Unit,
    onFlipCamera: () -> Unit,
    onGallery: () -> Unit,
    iconRotation: Float,
    flipEnabled: Boolean = true,
) {
    ShutterRow(
        cameraMode = cameraMode,
        isRecording = isRecording,
        isCapturing = isCapturing,
        recordingPaused = recordingPaused,
        videoSnapshotSupported = videoSnapshotSupported,
        galleryBitmap = galleryBitmap,
        burstEnabled = cameraMode == CameraMode.PHOTO && onCaptureResult == null,
        onBurstStart = onBurstStart,
        onBurstStop = onBurstStop,
        onCapture = onCapture,
        onPauseResume = onPauseResume,
        onSnapshot = onSnapshot,
        onFlipCamera = onFlipCamera,
        onGallery = onGallery,
        iconRotation = iconRotation,
        flipEnabled = flipEnabled
    )
}
