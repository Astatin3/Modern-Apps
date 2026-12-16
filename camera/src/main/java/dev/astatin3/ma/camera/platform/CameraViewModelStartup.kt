package dev.astatin3.ma.camera.platform

import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import dev.astatin3.ma.camera.data.loadSettings
import dev.astatin3.ma.camera.data.setLastCaptureUri
import dev.astatin3.ma.camera.domain.LensFacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Startup sequencing for [CameraViewModel]: the synchronous startup-lens
 * seed plus the background enrichment launches, moved verbatim from the
 * ViewModel's `init` block as extensions (the gate state and flows
 * themselves stay on the ViewModel). Behaviour is unchanged.
 */

/** Records the first Camera2 bind request (from the preview composable). */
fun CameraViewModel.noteCamera2BindRequested() {
    if (startupOrder.recordBindRequested()) {
        Log.dev("CameraStartup", "camera2 bind requested (probes may still be running)")
    }
}

/**
 * Runs the ViewModel's startup sequence: seed first, persisted settings
 * second, and every CameraX-dependent probe in the background so the
 * Camera2 preview never waits on them.
 */
internal fun CameraViewModel.runStartupSequence() {
    // Fast path first: seed the persisted lens synchronously so the
    // Camera2 preview gate holds on frame one (see seedStartupLens).
    // Nothing below may gate that bind.
    seedStartupLens()
    loadSettings()
    panoramaEngine.onSweepComplete = { finishPanoramaSweep() }
    viewModelScope.launch {
        lastCaptureUriMutable.collect { uri ->
            // A save path that already published this capture's bitmap wins: skip
            // the platform thumbnail round trip that delays the tile.
            if (uri != null && uri == publishedThumbnailUri) return@collect
            val generation = thumbnailGeneration.get()
            val loaded = loadLastCaptureThumbnail(uri)
            // The load can take seconds; apply it only if nothing superseded it
            // meanwhile (a save published a tile, or a newer capture was saved).
            if (generation != thumbnailGeneration.get()) return@collect
            if (uri != lastCaptureUriMutable.value) return@collect
            _galleryThumbnail.value = loaded?.bitmap
            // A vanished last capture resolves to the newest gallery item; point
            // the tile's click target (and persisted value) at what it shows.
            if (loaded != null && loaded.uri != uri) setLastCaptureUri(loaded.uri)
        }
    }
    // Background enrichment AFTER first frame: CameraManager lens
    // enumeration (per-lens Characteristics reads) refines the seeded
    // placeholder. The Camera2 preview never waits on this: it opens
    // via CameraManager + facing directly.
    viewModelScope.launch(Dispatchers.Default) {
        try {
            ensureLensesEnumerated()
        } catch (e: IllegalStateException) {
            Log.status("CameraStartup", "background lens enrichment failed", e)
        } catch (e: IllegalArgumentException) {
            Log.status("CameraStartup", "background lens enrichment failed", e)
        }
        if (startupOrder.recordProbeCompleted()) {
            Log.dev(
                "CameraStartup",
                "background probes complete; " +
                    "bindRequestedBeforeProbe=${startupOrder.bindRequestedBeforeProbeCompleted()}",
            )
        }
    }
    // Probe Slo-Mo capability once (back camera only). UI hides Slo-Mo if unsupported.
    // Deferred off the startup path — irrelevant to the PHOTO first frame.
    viewModelScope.launch {
        sloMoSupportedMutable.value = probeSloMoSupport()
    }
    // Cache the MediaCodecList AVIF-encoder probe once, off the capture
    // path: StillEncoder only reads the verdict at shot time.
    viewModelScope.launch(Dispatchers.Default) {
        AvifCodecProbe.warmUp()
    }
    // Keep the record-start plan (Camera2 id, encoder mime, quality tier and
    // adaptive-boost probe) warm off the main thread: the shutter press must
    // not enumerate encoders or read HAL characteristics while the viewfinder
    // is live. Rebuilt whenever the facing or the selected codec changes.
    viewModelScope.launch {
        combine(
            selectedLensMutable,
            lensFacingMutable,
            bindTimeSettings,
            videoQualitySelectionMutable,
        ) { lens, facingRaw, settings, quality ->
            val facing = lens?.facing ?: if (
                facingRaw == android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT
            ) {
                LensFacing.FRONT
            } else {
                LensFacing.BACK
            }
            Triple(facing, settings.videoCodec, quality)
        }
            .distinctUntilChanged()
            .collectLatest { (facing, codec, quality) ->
                val manager = app.getSystemService(android.hardware.camera2.CameraManager::class.java)
                    ?: return@collectLatest
                withContext(Dispatchers.Default) {
                    // Codec changes can leave the preview session bound;
                    // refresh the encoder-dependent video menu here so it
                    // never advertises options for the previous codec.
                    activeCamera2Session?.characteristics?.let { snapshot ->
                        videoQualityOptionsMutable.value =
                            supportedVideoQualityOptions(snapshot, codec)
                        motionQualityOptionsMutable.value = supportedVideoQualityOptions(
                            snapshot,
                            codec,
                            frameRates = MOTION_FRAME_RATE_OPTIONS,
                        )
                    }
                    buildRecordingPlan(manager, facing, codec, quality)
                }?.let { cachedRecordingPlan = it }
            }
    }
    // DEBUG: Night mode resolution question – extension uses default resolution vs max-res,
    // may be lower so can't take full quality?
    startDebugLogging()
}
