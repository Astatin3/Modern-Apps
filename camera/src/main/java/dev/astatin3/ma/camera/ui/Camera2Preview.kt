package dev.astatin3.ma.camera.ui

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import dev.astatin3.ma.camera.domain.LensFacing
import dev.astatin3.ma.camera.domain.VideoQualityOption
import dev.astatin3.ma.camera.platform.VideoCodec
import dev.astatin3.ma.camera.platform.camera2.Camera2Session
import dev.astatin3.ma.camera.platform.camera2.FrameSize
import dev.astatin3.ma.camera.platform.runSessionBindWithBackoff

/**
 * Camera2 (Phase 2) viewfinder: a TextureView whose surface feeds a
 * [Camera2Session]. Camera2 is the only preview engine, so this is the
 * regular viewfinder for every mode.
 *
 * Binds are self-healing: a failed build enters an unbounded backoff ladder
 * (300 ms, 600 ms, 1200 ms, then every 2 s) and keeps retrying while this
 * composition lives. A session failure after binding wakes the same loop
 * and rebuilds with the next, smaller output profile. Nothing is ever
 * surfaced as an error screen, and a session-key change
 * (mode/lens/lifecycle/settings rebind) or disposal cancels the effect —
 * and any in-flight delay — immediately.
 *
 * The [modifier] carries the same graphicsLayer RenderEffects / clipping as
 * the CameraX preview, so warmth/bokeh grading composites identically over
 * this TextureView (EMBEDDED-style texture rendering under the overlay tree).
 *
 * Ownership: this composition owns the executor and the session; both are
 * torn down when it leaves composition (mode switch, lens flip, gate off).
 *
 * Startup ordering: the holder is keyed on [lensFacing] only, so the
 * background lens enumeration reconciling the startup-seeded lens (same
 * facing, corrected id) does NOT rebuild the session. The session itself is
 * built off the main thread ([Camera2PreviewSession.build] on
 * `Dispatchers.Default`): `cameraIdList`, per-id `LENS_FACING` reads and the
 * full characteristics snapshot are HAL binder calls and must not run
 * during composition on main, and nothing here waits on CameraX
 * (`ProcessCameraProvider`) initialisation at all.
 */
@Composable
internal fun Camera2Preview(
    lensFacing: LensFacing?,
    zoomRatio: Float,
    torchOn: Boolean,
    flashSetting: dev.astatin3.ma.camera.domain.FlashSetting =
        dev.astatin3.ma.camera.domain.FlashSetting.OFF,
    onSessionChanged: (Camera2Session?) -> Unit = {},
    /** Called once when the bind is first requested (startup ordering log). */
    onBindRequested: () -> Unit = {},
    /** Plane consumer for the analysis stream; null = no analysis output. */
    analysisConsumer: dev.astatin3.ma.camera.platform.camera2.AnalysisConsumer? = null,
    /** True only in PHOTO mode while Motion Photo is enabled. */
    motionPhotoEnabled: Boolean = false,
    /** Codec for the Motion Photo encoder surface; null = no in-session recording. */
    videoCodec: VideoCodec? = null,
    /**
     * Resolution/fps the Motion Photo encoder surface records at: the video
     * menu's tier at the motion-photo frame rate, clamped to the supported
     * set (see `motionPhotoQualityOption`).
     */
    videoQuality: VideoQualityOption? = null,
    /** Stored still JPEG size; session rebinds when it changes. */
    requestedStillSize: FrameSize? = null,
    /** Clip length buffered before the press; 0 records from the press. */
    motionPreRollWindowMs: Int = 0,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val motionRequest = remember(motionPhotoEnabled, videoCodec, videoQuality, motionPreRollWindowMs) {
        if (motionPhotoEnabled && videoCodec != null) {
            MotionPhotoSessionRequest(videoCodec, videoQuality, motionPreRollWindowMs)
        } else {
            null
        }
    }
    val sessionHolder = remember(lensFacing, motionRequest, requestedStillSize) {
        Camera2PreviewSession(
            context,
            lensFacing,
            analysisConsumer,
            motionRequest,
            requestedStillSize,
        )
    }
    var session by remember(sessionHolder) { mutableStateOf<Camera2Session?>(null) }

    DisposableEffect(sessionHolder) {
        onDispose {
            onSessionChanged(null)
            sessionHolder.close()
        }
    }
    // Build the session off-main, then publish it. The first attempt is
    // immediate; failures run the backoff ladder. Once bound, the loop
    // parks on the session's failure channel (no polling) and rebuilds
    // after the next failure. Cancelling this effect (key change, disposal)
    // cancels the ladder and its pending delay.
    LaunchedEffect(sessionHolder) {
        onBindRequested()
        sessionHolder.build()
        sessionHolder.session?.let {
            session = it
            onSessionChanged(it)
        }
        while (true) {
            if (sessionHolder.session == null) {
                runSessionBindWithBackoff {
                    sessionHolder.build()
                    sessionHolder.session?.let {
                        session = it
                        onSessionChanged(it)
                    }
                    sessionHolder.session != null
                }
            }
            sessionHolder.awaitFailure() ?: break
            sessionHolder.discardSession()
        }
    }
    // Bind-time restore, then live updates: the zoom/torch/flash pushes are
    // idempotent (the session drops an unchanged value), so this is the
    // restore path and the view model's own re-apply is the backstop. The
    // exposure value is deliberately NOT pushed from here: it is the
    // normalised slider position, and `applyExposureCompensation` owns the
    // normalised -> EV mapping — a second push of the raw position raced it
    // and could leave the session at a fraction of the requested EV.
    LaunchedEffect(session, zoomRatio) { session?.setZoomRatio(zoomRatio) }
    LaunchedEffect(session, torchOn) { session?.setTorch(torchOn) }
    LaunchedEffect(session, flashSetting) {
        session?.setFlashSetting(flashSetting)
    }

    val liveSession = session
    if (liveSession == null) {
        // Binding: a plain black fill. Failures retry silently; there is no
        // bind-failure screen.
        Box(modifier = modifier.background(Color.Black))
        return
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { view ->
                liveSession.setDisplayRotationDegrees(
                    (view.display?.rotation ?: 0) * 90,
                )
                sessionHolder.bridge.attachTo(view)
            }
        },
        modifier = modifier,
    )
}
