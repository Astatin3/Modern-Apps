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
import dev.astatin3.ma.camera.platform.camera2.Camera2HighSpeedSession
import dev.astatin3.ma.camera.platform.runSessionBindWithBackoff

/**
 * Camera2 slo-mo viewfinder (piece 4): a TextureView whose surface feeds
 * a [Camera2HighSpeedSession] as its preview target, alongside the shared
 * core's encoder surface. Mirrors [Camera2Preview]/[Camera2NightPreview].
 *
 * Composed only when `CameraScreenState.useCamera2SloMoPreview` selects
 * it — which requires the slo-mo gate, a high-speed selection, and a ready
 * recording engine.
 *
 * Like the regular preview, binds are self-healing: a failed build enters
 * the unbounded backoff ladder (300 ms, 600 ms, 1200 ms, then every 2 s),
 * a session failure wakes the same loop and rebuilds, and a session-key
 * change or disposal cancels the effect (and any in-flight delay)
 * immediately. There is no error screen.
 *
 * The session opens the id [Camera2IdResolver] maps from [lensFacing].
 */
@Composable
internal fun Camera2SloMoPreview(
    lensFacing: LensFacing?,
    onSessionChanged: (Camera2HighSpeedSession?) -> Unit = {},
    onControlChanged: (dev.astatin3.ma.camera.platform.SloMoRecordingControl?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sessionHolder = remember(lensFacing) {
        Camera2SloMoPreviewSession(context, lensFacing)
    }
    var session by remember(sessionHolder) { mutableStateOf<Camera2HighSpeedSession?>(null) }

    DisposableEffect(sessionHolder) {
        onDispose {
            onControlChanged(null)
            onSessionChanged(null)
            sessionHolder.close()
        }
    }
    LaunchedEffect(sessionHolder) {
        sessionHolder.build()
        sessionHolder.session?.let {
            session = it
            onSessionChanged(it)
            onControlChanged(sessionHolder.recordingControl())
        }
        while (true) {
            if (sessionHolder.session == null) {
                runSessionBindWithBackoff {
                    sessionHolder.build()
                    sessionHolder.session?.let {
                        session = it
                        onSessionChanged(it)
                        onControlChanged(sessionHolder.recordingControl())
                    }
                    sessionHolder.session != null
                }
            }
            sessionHolder.awaitFailure() ?: break
            sessionHolder.discardSession()
        }
    }

    val liveSession = session
    if (liveSession == null) {
        // Binding: a plain black fill. Failures retry silently.
        Box(modifier = modifier.background(Color.Black))
        return
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { view -> sessionHolder.bridge.attachTo(view) }
        },
        modifier = modifier,
    )
}
