package dev.astatin3.ma.camera.ui

import android.content.Context
import android.hardware.camera2.CameraManager
import android.view.TextureView
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.domain.LensFacing
import dev.astatin3.ma.camera.platform.camera2.AndroidCamera2Driver
import dev.astatin3.ma.camera.platform.camera2.Camera2Executor
import dev.astatin3.ma.camera.platform.camera2.Camera2IdResolution
import dev.astatin3.ma.camera.platform.camera2.Camera2IdResolver
import dev.astatin3.ma.camera.platform.camera2.Camera2Session
import dev.astatin3.ma.camera.platform.camera2.CharacteristicsFacade
import dev.astatin3.ma.camera.platform.camera2.FrameSize
import dev.astatin3.ma.camera.platform.camera2.PreviewSurfaceBridge
import dev.astatin3.ma.camera.platform.camera2.PreviewSurfaceEvent
import dev.astatin3.ma.camera.platform.camera2.RawRingConfig
import dev.astatin3.ma.camera.platform.camera2.RawRingGate
import dev.astatin3.ma.camera.platform.camera2.ReprocessRingConfig
import dev.astatin3.ma.camera.platform.camera2.ReprocessRingGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

/**
 * Executor + bridge + session for one resolved Camera2 id; built once,
 * rebuilt on demand, closed once. Build never throws: a facing with no
 * `cameraIdList` match, or a guarded characteristics read that fails,
 * leaves [session] null and the owner's backoff ladder retries.
 *
 * A session that dies after binding pushes its message onto [failures], so
 * the owner's loop (parked on [awaitFailure]) wakes and rebuilds. Output
 * profiles degrade one rung per failure and the last rung keeps retrying —
 * there is no error report and no terminal state while composed.
 */
internal class Camera2PreviewSession(
    private val context: Context,
    private val lensFacing: LensFacing?,
    private val analysisConsumer: dev.astatin3.ma.camera.platform.camera2.AnalysisConsumer? = null,
) {
    val executor = Camera2Executor("Camera2Preview-${lensFacing?.name ?: "unknown"}")

    @Volatile
    var session: Camera2Session? = null
        private set

    @Volatile
    private var resolvedCameraId: String? = null

    @Volatile
    private var closed = false

    /** Output-profile rung; advances on failures until the last rung, then repeats. */
    @Volatile
    private var profileIndex = 0

    private var facadeSnapshot: dev.astatin3.ma.camera.platform.camera2.LensCharacteristicsSnapshot? = null

    /** True while the current session has been opened on the bridge's surface. */
    private var surfaceOpen = false

    /** Sessions failures, conflated: the owner only needs to know it should rebuild. */
    private val failures = Channel<String>(Channel.CONFLATED)

    val bridge: PreviewSurfaceBridge = PreviewSurfaceBridge { event ->
        when (event) {
            is PreviewSurfaceEvent.Available -> {
                pinPreviewStream(FrameSize(event.width, event.height))
                openOnSurface(event.surface, FrameSize(event.width, event.height))
            }
            is PreviewSurfaceEvent.SizeChanged -> {
                // No resize API on the Phase-2 session: reopen at the new
                // size so the stream is re-validated up front.
                pinPreviewStream(FrameSize(event.width, event.height))
                session?.close()
                surfaceOpen = false
                openOnSurface(event.surface, FrameSize(event.width, event.height))
            }
            is PreviewSurfaceEvent.Destroyed -> {
                surfaceOpen = false
                session?.close()
            }
        }
    }

    /**
     * Pins the bridge's buffer to the size the session will select for
     * [requested] and installs its fill transform. Must run before
     * `open`: the HAL reads the buffer size at configure time, so pinning
     * after streaming starts would leave the stream at the view size and
     * the transform describing a different buffer than the one streaming.
     */
    private fun pinPreviewStream(requested: FrameSize) {
        val snapshot = facadeSnapshot ?: return
        val selected = dev.astatin3.ma.camera.platform.camera2.StreamSelection
            .selectSessionPreviewSize(requested, snapshot, bridge.displayRotationDegrees)
            ?: return
        bridge.setPreviewStream(selected, snapshot.sensorOrientationDegrees, lensFacing)
    }

    /**
     * Opens the current session on [surface] once. Bridge callbacks and the
     * build coroutine both reach this; the guard keeps a rebuild from
     * opening twice when the surface already existed.
     */
    private fun openOnSurface(surface: android.view.Surface, requested: FrameSize) {
        val liveSession = session ?: return
        val cameraId = resolvedCameraId ?: return
        if (surfaceOpen) return
        surfaceOpen = true
        liveSession.open(
            cameraId = cameraId,
            surface = surface,
            requestedSize = requested,
        )
    }

    /**
     * Resolves the Camera2 id from [lensFacing] over `CameraManager` and
     * reads the characteristics snapshot — all HAL binder work, so it runs
     * on `Dispatchers.Default`, never on the composition/main thread, and
     * never awaits CameraX initialisation. Safe to call again after a
     * failed or discarded bind.
     */
    suspend fun build() {
        if (session != null || closed) return
        var built: Camera2Session? = null
        try {
            withContext(Dispatchers.Default) {
                val manager = context.getSystemService(CameraManager::class.java)
                    ?: throw IllegalStateException("no CameraManager")
                when (
                    val resolution = Camera2IdResolver.resolve(
                        lensFacing,
                        CharacteristicsFacade.cameraIdFacings(manager),
                    )
                ) {
                    is Camera2IdResolution.Unavailable ->
                        Log.status("Camera2Preview", resolution.reason)
                    is Camera2IdResolution.Resolved -> {
                        resolvedCameraId = resolution.cameraId
                        val facade = CharacteristicsFacade.tryFromCameraManager(
                            manager, resolution.cameraId,
                        ) ?: throw IllegalArgumentException(
                            "getCameraCharacteristics failed for Camera2 id ${resolution.cameraId}",
                        )
                        facadeSnapshot = facade.snapshot
                        built = buildSessionForProfile(facade.snapshot, manager)
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // A session-key change / disposal cancelled the bind: never
            // swallow it into a "retry later" path.
            throw e
        } catch (e: RuntimeException) {
            // Any characteristics-fetch failure — an unknown-device error
            // or a HAL binder failure — leaves the session unbound; the
            // owner's backoff ladder retries. It must never escape
            // composition as a thrown exception.
            Log.status(
                "Camera2Preview",
                "Camera2 preview build failed for facing $lensFacing: ${e.message}",
            )
        }
        if (closed) {
            built?.close()
            return
        }
        session = built
        if (closed) {
            // close() raced the install between the check above and the
            // assignment: release the late session; close() is total, so
            // teardown still runs inline after the holder shut the executor.
            session = null
            built?.close()
            return
        }
        // A rebuild keeps the existing TextureView, so no Available event
        // will arrive: open the new session on the live surface now. The
        // first bind has no view yet (the composable shows black until a
        // session exists) and opens from the bridge's Available event.
        val surface = bridge.state.surface
        if (built != null && surface != null) {
            val size = FrameSize(bridge.state.width, bridge.state.height)
            pinPreviewStream(size)
            openOnSurface(surface, size)
        }
    }

    /**
     * Builds one session for the current output profile. Optional
     * outputs are shed rung by rung (JPEG_R + RAW ring, then the YUV
     * ring, then analysis): some HALs refuse the full combination at
     * configure time (a max-res JPEG_R or RAW stream beside the max-res
     * JPEG), and a degraded live preview beats a dead one — the still
     * routes re-check what the session actually configured.
     */
    private fun buildSessionForProfile(
        snapshot: dev.astatin3.ma.camera.platform.camera2.LensCharacteristicsSnapshot,
        manager: CameraManager,
    ): Camera2Session {
        val driver = AndroidCamera2Driver(
            manager,
            android.os.Handler(executor.looper),
        )
        return Camera2Session(
            driver = driver,
            executor = executor,
            snapshot = snapshot,
            ringConfig = ReprocessRingConfig(enabled = profileIndex < 2 && ReprocessRingGate.ENABLED),
            rawRingConfig = RawRingConfig(enabled = profileIndex < 1 && RawRingGate.ENABLED),
            analysisConsumer = if (profileIndex < 3) analysisConsumer else null,
            ultraHdrEnabled = profileIndex < 1,
            listener = object : Camera2Session.Listener {
                override fun onStreaming(previewSize: dev.astatin3.ma.camera.platform.camera2.FrameSize) {
                    // Re-assert the streamed size: same size as pinned, so
                    // this only (re)applies the transform for it.
                    facadeSnapshot?.let { snapshot ->
                        bridge.setPreviewStream(
                            previewSize, snapshot.sensorOrientationDegrees, lensFacing,
                        )
                    }
                }

                override fun onError(message: String) {
                    Log.status("Camera2Preview", message)
                    failures.trySend(message)
                }
            },
        )
    }

    /**
     * Drops a dead session so the owner's ladder can rebuild. The output
     * profile advances one rung per failure (last rung repeats).
     */
    fun discardSession() {
        if (closed) return
        surfaceOpen = false
        session?.close()
        session = null
        if (profileIndex < MAX_PROFILE_INDEX) profileIndex++
    }

    /**
     * Parks the owner's retry loop until the current session fails; null
     * once the holder is closed. A failure recorded before the call is
     * retained by the conflated channel.
     */
    suspend fun awaitFailure(): String? = failures.receiveCatching().getOrNull()

    fun close() {
        closed = true
        surfaceOpen = false
        session?.close()
        session = null
        failures.close()
        // Runs from the preview's disposal on the main thread: teardown is
        // already queued on the executor, so quit it without joining. Joining
        // here blocked the UI for the camera close (~200 ms) and froze the
        // viewfinder on every mode/recording switch.
        executor.shutdown(timeoutMs = 0)
    }

    private companion object {
        /** Last degrade rung (preview + JPEG only). */
        const val MAX_PROFILE_INDEX = 3
    }
}
