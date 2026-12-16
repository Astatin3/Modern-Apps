package dev.astatin3.ma.camera.ui

import android.content.Context
import android.hardware.camera2.CameraManager
import android.view.TextureView
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.domain.LensFacing
import dev.astatin3.ma.camera.platform.Camera2RecordingCore
import dev.astatin3.ma.camera.platform.camera2.AndroidCamera2Driver
import dev.astatin3.ma.camera.platform.camera2.Camera2Executor
import dev.astatin3.ma.camera.platform.camera2.Camera2HighSpeedSession
import dev.astatin3.ma.camera.platform.camera2.Camera2IdResolution
import dev.astatin3.ma.camera.platform.camera2.Camera2IdResolver
import dev.astatin3.ma.camera.platform.camera2.CharacteristicsFacade
import dev.astatin3.ma.camera.platform.camera2.HighSpeedPlanner
import dev.astatin3.ma.camera.platform.camera2.PreviewSurfaceBridge
import dev.astatin3.ma.camera.platform.camera2.PreviewSurfaceEvent
import dev.astatin3.ma.camera.platform.camera2.RecordingSessionOwnership
import dev.astatin3.ma.camera.platform.toCustomRecordingConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

/**
 * Shared core + high-speed executor + bridge for one slo-mo preview bind,
 * built once, rebuilt on demand, closed once. Mirrors
 * [Camera2PreviewSession]: build failures leave [session] null for the
 * owner's backoff ladder, a session failure wakes the owner's loop through
 * [failures], and a rebuild opens the fresh session on the live preview
 * surface with preview draining again. [close] closes the session and
 * releases the core (which stops any preview drain) before shutting the
 * executor down.
 */
internal class Camera2SloMoPreviewSession(
    private val context: Context,
    private val lensFacing: LensFacing?,
) {
    val executor = Camera2Executor("Camera2SloMoPreview-${lensFacing?.name ?: "unknown"}")

    @Volatile
    var session: Camera2HighSpeedSession? = null
        private set

    @Volatile
    private var core: Camera2RecordingCore? = null

    @Volatile
    private var resolvedCameraId: String? = null

    @Volatile
    private var selection: dev.astatin3.ma.camera.platform.camera2.HighSpeedSelection? = null

    /** Characteristics of the lens the current [selection] was planned for. */
    @Volatile
    private var previewSnapshot: dev.astatin3.ma.camera.platform.camera2.LensCharacteristicsSnapshot? = null

    /** Muxer orientation hint for the next recording, set at record press. */
    @Volatile
    private var orientationDegrees: Int = 0

    @Volatile
    private var lastPreviewSurface: android.view.Surface? = null

    @Volatile
    private var recordingFile: java.io.File? = null

    @Volatile
    private var recordCallback: ((java.io.File, Boolean) -> Unit)? = null

    @Volatile
    private var recordStartedAtMs: Long = 0L

    @Volatile
    private var closed = false

    /** True while the current session has been opened on the bridge's surface. */
    private var surfaceOpen = false

    /** Session failures, conflated: the owner only needs to know it should rebuild. */
    private val failures = Channel<String>(Channel.CONFLATED)

    val bridge: PreviewSurfaceBridge =
        PreviewSurfaceBridge { event ->
            when (event) {
                is PreviewSurfaceEvent.Available -> {
                    lastPreviewSurface = event.surface
                    // Constrained high-speed sessions reject outputs outside
                    // the HFR size list: pin the preview texture's buffers
                    // to the selection size before configuring, and install
                    // the centre-crop FILL transform for it (the HFR size is
                    // fixed, so the 3:4 box would otherwise stretch it).
                    pinPreviewStream()
                    openOnSurface(event.surface)
                }
                is PreviewSurfaceEvent.SizeChanged -> {
                    lastPreviewSurface = event.surface
                    // No resize API on the high-speed session: reopen at the
                    // new size so the stream is re-validated up front.
                    session?.close()
                    surfaceOpen = false
                    pinPreviewStream()
                    openOnSurface(event.surface)
                }
                is PreviewSurfaceEvent.Destroyed -> {
                    surfaceOpen = false
                    session?.close()
                }
            }
        }

    /**
     * Pins the bridge to the HFR selection size and applies its fill
     * transform. No-op until the selection and its characteristics exist.
     */
    private fun pinPreviewStream() {
        val live = selection ?: return
        val snapshot = previewSnapshot ?: return
        bridge.setPreviewStream(
            live.size,
            snapshot.sensorOrientationDegrees,
            lensFacing ?: snapshot.lensFacing,
        )
    }

    /**
     * Prepares the encoder surface and opens the current session on
     * [surface] once. A missing encoder surface is a failure the owner
     * retries, never a user-visible error.
     */
    private fun openOnSurface(surface: android.view.Surface) {
        val liveSession = session ?: return
        val liveCameraId = resolvedCameraId ?: return
        val liveCore = core ?: return
        if (surfaceOpen) return
        val encoderSurface = liveCore.prepareEncoderSurface()
        if (encoderSurface == null) {
            val message = "slo-mo encoder surface unavailable"
            Log.status("Camera2SloMoPreview", message)
            failures.trySend(message)
            return
        }
        // The codec must consume the HFR frames during preview; otherwise
        // its input queue fills and the HAL freezes.
        liveCore.startPreviewDrain()
        surfaceOpen = true
        liveSession.open(liveCameraId, encoderSurface, surface)
    }

    suspend fun build() {
        if (session != null || closed) return
        var built: Camera2HighSpeedSession? = null
        var builtCore: Camera2RecordingCore? = null
        try {
            withContext(Dispatchers.Default) {
                val manager =
                    context.getSystemService(CameraManager::class.java)
                        ?: throw IllegalStateException("no CameraManager")
                when (
                    val resolution =
                        Camera2IdResolver.resolve(
                            lensFacing,
                            CharacteristicsFacade.cameraIdFacings(manager),
                        )
                ) {
                    is Camera2IdResolution.Unavailable ->
                        Log.status("Camera2SloMoPreview", resolution.reason)
                    is Camera2IdResolution.Resolved -> {
                        resolvedCameraId = resolution.cameraId
                        val facade =
                            CharacteristicsFacade.tryFromCameraManager(
                                manager,
                                resolution.cameraId,
                            ) ?: throw IllegalArgumentException(
                                "getCameraCharacteristics failed for Camera2 id ${resolution.cameraId}",
                            )
                        val selection = HighSpeedPlanner.select(facade.snapshot)
                        if (selection == null) {
                            Log.status(
                                "Camera2SloMoPreview",
                                "no constrained high-speed slo-mo point " +
                                    "(id=${resolution.cameraId} facing=$lensFacing " +
                                    "snapshotFacing=${facade.snapshot.lensFacing} " +
                                    "constrained=${facade.snapshot.supportsConstrainedHighSpeedVideo})",
                            )
                            return@withContext
                        }
                        this@Camera2SloMoPreviewSession.selection = selection
                        previewSnapshot = facade.snapshot
                        val driver =
                            AndroidCamera2Driver(
                                manager,
                                android.os.Handler(executor.looper),
                            )
                        builtCore =
                            Camera2RecordingCore(
                                config =
                                    selection
                                        .toCustomRecordingConfig()
                                        .copy(audioEnabled = false),
                                initialBitrateBps = { SLOMO_PREVIEW_BITRATE_BPS },
                                ownership = RecordingSessionOwnership.EXTERNALLY_OWNED,
                            )
                        built =
                            Camera2HighSpeedSession(
                                driver = driver,
                                executor = executor,
                                snapshot = facade.snapshot,
                                listener =
                                    object : Camera2HighSpeedSession.Listener {
                                        override fun onError(message: String) {
                                            Log.status("Camera2SloMoPreview", message)
                                            failures.trySend(message)
                                        }
                                    },
                            )
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // A session-key change / disposal cancelled the bind: never
            // swallow it into a "retry later" path.
            throw e
        } catch (e: RuntimeException) {
            Log.status(
                "Camera2SloMoPreview",
                "slo-mo preview build failed for facing $lensFacing: ${e.message}",
            )
        }
        if (closed) {
            built?.close()
            builtCore?.release()
            return
        }
        session = built
        core = builtCore
        if (closed) {
            // close() raced the install: release the late session/core;
            // close() is total, so teardown still runs inline after the
            // holder shut the executor.
            session = null
            core = null
            built?.close()
            builtCore?.release()
            return
        }
        // A rebuild keeps the existing TextureView, so no Available event
        // will arrive: open on the live surface now. The first bind has no
        // view yet and opens from the bridge's Available event.
        val surface = bridge.state.surface
        if (built != null && surface != null) {
            openOnSurface(surface)
        }
    }

    /**
     * Drops a dead session/core so the owner's ladder can rebuild. A
     * recording in flight is abandoned with the session (a dead camera
     * cannot finish it).
     */
    fun discardSession() {
        if (closed) return
        surfaceOpen = false
        session?.close()
        session = null
        core?.release()
        core = null
    }

    /** Parks the owner's retry loop until the current session fails. */
    suspend fun awaitFailure(): String? = failures.receiveCatching().getOrNull()

    /** The record control the ViewModel drives; session/core stay owned here. */
    fun recordingControl(): dev.astatin3.ma.camera.platform.SloMoRecordingControl =
        dev.astatin3.ma.camera.platform.SloMoRecordingControl(
            start = { file, callback -> startRecording(file, callback) },
            stop = { stopRecording() },
            setOrientationDegrees = { orientationDegrees = it },
        )

    private fun startRecording(
        file: java.io.File,
        callback: (java.io.File, Boolean) -> Unit,
    ) {
        val liveSession = session
        val liveCore = core
        if (liveSession == null || liveCore == null || closed) {
            callback(file, false)
            return
        }
        recordingFile = file
        recordCallback = callback
        recordStartedAtMs = android.os.SystemClock.elapsedRealtime()
        try {
            liveCore.setupMuxerAndAudio(file, orientationDegrees)
            liveCore.startVideoCodec()
            liveCore.markSessionStreaming()
            liveCore.startDrain()
        } catch (e: Exception) {
            Log.error("Camera2SloMoPreview", "slo-mo recording failed to start", e)
            recordingFile = null
            recordCallback = null
            callback(file, false)
        }
    }

    private fun stopRecording() {
        val liveSession = session
        val liveCore = core
        val file = recordingFile
        val callback = recordCallback
        val wallMs = android.os.SystemClock.elapsedRealtime() - recordStartedAtMs
        recordingFile = null
        recordCallback = null
        if (liveSession == null || liveCore == null || file == null || callback == null) return
        // Drain/muxer finalization blocks; run it off every UI/executor thread.
        Thread({
            var ok = false
            try {
                liveSession.stopRecording { liveCore.signalVideoEos() }
                liveCore.joinDrainAndAudio()
                liveCore.finishMuxer()
                val validation =
                    dev.astatin3.ma.camera.platform.Camera2VideoRecordingEngine
                        .validateOutput(file)
                ok = validation.readable && sloMoOutputStretched(file, wallMs)
                Log.debug(
                    "Camera2SloMoPreview",
                    "slo-mo finalized readable=${validation.readable} stretchedOk=$ok wallMs=$wallMs",
                )
            } catch (e: Exception) {
                Log.error("Camera2SloMoPreview", "slo-mo finalize failed", e)
            } finally {
                rebuildCoreForNextRecording()
                callback(file, ok)
            }
        }, "Camera2SloMoFinalize").start()
    }

    /**
     * Piece-6 read-back: walk the muxed video samples and prove the
     * output is slow (playback-rate spacing over a stretched span),
     * not realtime — see [dev.astatin3.ma.camera.platform.camera2.SloMoStretchMath].
     */
    private fun sloMoOutputStretched(
        file: java.io.File,
        wallMs: Long,
    ): Boolean {
        val sel = selection ?: return false
        val extractor = android.media.MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var videoTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime =
                    extractor
                        .getTrackFormat(i)
                        .getString(android.media.MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    videoTrack = i
                    break
                }
            }
            if (videoTrack < 0) return false
            extractor.selectTrack(videoTrack)
            var frames = 0
            var firstPtsUs = -1L
            var lastPtsUs = -1L
            while (true) {
                val pts = extractor.sampleTime
                if (pts < 0) break
                if (firstPtsUs < 0) firstPtsUs = pts
                lastPtsUs = pts
                frames++
                if (!extractor.advance()) break
            }
            val stretched =
                dev.astatin3.ma.camera.platform.camera2.SloMoStretchMath.isStretched(
                    frameCount = frames,
                    firstPtsUs = firstPtsUs,
                    lastPtsUs = lastPtsUs,
                    playbackFps = sel.playbackFps,
                    wallDurationMs = wallMs,
                )
            Log.debug(
                "Camera2SloMoPreview",
                "read-back frames=$frames firstPtsUs=$firstPtsUs lastPtsUs=$lastPtsUs " +
                    "spanUs=${lastPtsUs - firstPtsUs} effectiveFps=" +
                    dev.astatin3.ma.camera.platform.camera2.SloMoStretchMath
                        .effectiveFps(frames, firstPtsUs, lastPtsUs) +
                    " capture=${sel.captureFps} playback=${sel.playbackFps} wallMs=$wallMs -> $stretched",
            )
            stretched
        } catch (e: Exception) {
            Log.error("Camera2SloMoPreview", "slo-mo read-back failed", e)
            false
        } finally {
            extractor.release()
        }
    }

    /**
     * The shared core is spent after one recording (its lifecycle is
     * terminal at FINALIZED): release it, build a fresh one for the
     * same selection, and reopen the session onto the last preview
     * surface so the viewfinder and the next recording work.
     */
    private fun rebuildCoreForNextRecording() {
        val sel = selection ?: return
        try {
            core?.release()
        } catch (_: Exception) {
        }
        val fresh =
            Camera2RecordingCore(
                config = sel.toCustomRecordingConfig().copy(audioEnabled = false),
                initialBitrateBps = { SLOMO_PREVIEW_BITRATE_BPS },
                ownership = RecordingSessionOwnership.EXTERNALLY_OWNED,
            )
        core = fresh
        val liveSession = session
        val cameraId = resolvedCameraId
        val previewSurface = lastPreviewSurface
        if (liveSession != null && cameraId != null && previewSurface != null && !closed) {
            liveSession.close()
            surfaceOpen = false
            val encoderSurface = fresh.prepareEncoderSurface()
            if (encoderSurface != null) {
                fresh.startPreviewDrain()
                surfaceOpen = true
                liveSession.open(cameraId, encoderSurface, previewSurface)
            }
        }
    }

    fun close() {
        closed = true
        surfaceOpen = false
        session?.close()
        session = null
        core?.release()
        core = null
        failures.close()
        // Disposal runs on the main thread; the queued teardown finishes on
        // the executor itself, so never join it here.
        executor.shutdown(timeoutMs = 0)
    }

    private companion object {
        const val SLOMO_PREVIEW_BITRATE_BPS = 20_000_000
    }
}
