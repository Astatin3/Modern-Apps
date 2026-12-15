package dev.astatin3.ma.camera.platform.camera2

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.astatin3.ma.camera.domain.LensFacing
import dev.astatin3.ma.camera.platform.CameraMode
import dev.astatin3.ma.camera.platform.CameraViewModel
import dev.astatin3.ma.camera.platform.STARTUP_UNRESOLVED_LENS_ID
import dev.astatin3.ma.camera.platform.clearCamera2NightFallback
import dev.astatin3.ma.camera.platform.onCamera2NightPreviewFailed
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Camera2-only contract: there is no engine off switch anywhere. Policies
 * answer Camera2 for every supported condition, unsupported conditions
 * yield UNSUPPORTED / a dedicated route with a reason, and the night
 * extension's one-shot latch selects the regular preview engine for that
 * bind.
 */
@RunWith(AndroidJUnit4::class)
class Camera2GateDefaultsTest {

    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())

    @Test fun previewHasNoOffSwitch() {
        assertEquals(CameraMode.entries.toSet(), PreviewEnginePolicy.supportedModes)
        for (mode in CameraMode.entries) {
            assertTrue(PreviewEnginePolicy.usesCamera2(mode), "$mode")
            assertNull(PreviewEnginePolicy.exclusionReason(mode), "$mode")
        }
    }

    @Test fun stillHasNoOffSwitch() {
        val plain = StillEngineInput(mode = CameraMode.PHOTO, hasJpegOutput = true)
        assertEquals(StillEngine.CAMERA2, StillEnginePolicy.select(plain))
        assertTrue(StillEnginePolicy.usesCamera2(plain))
        // Unsupported-for-plain conditions route within Camera2, never out of it.
        assertEquals(
            StillEngine.CAMERA2_ROUTED,
            StillEnginePolicy.select(plain.copy(nightRoute = true)),
        )
    }

    @Test fun sloMoRecordingEngineIsReadyWithNoOffSwitch() {
        assertTrue(SloMoRecordingReadiness.recordingEngineReady)
        assertEquals(emptyList<String>(), SloMoRecordingReadiness.remainingPieces())
        val ready = SloMoEngineInput(
            mode = CameraMode.SLOW_MO, lensFacing = LensFacing.BACK,
            hasConstrainedHighSpeed = true, hasSelection = true,
            encoderSupportsCaptureRate = true,
            recordingEngineReady = SloMoRecordingReadiness.recordingEngineReady,
        )
        assertEquals(SloMoEngine.CAMERA2, SloMoEnginePolicy.select(ready))
        assertEquals(
            SloMoEngine.UNSUPPORTED,
            SloMoEnginePolicy.select(ready.copy(hasConstrainedHighSpeed = false)),
        )
    }

    @Test fun nightExtensionHasNoOffSwitch() {
        val ready = ExtensionsEngineInput(
            mode = CameraMode.PHOTO, camera2ProbeOk = true, failureCacheClear = true,
        )
        assertEquals(NightEngine.CAMERA2_EXTENSION, ExtensionsEnginePolicy.select(ready))
        assertEquals(
            NightEngine.OWN_BURST,
            ExtensionsEnginePolicy.select(ready.copy(camera2ProbeOk = false)),
        )
    }

    @Test fun viewModelNightFallbackLatchFollowsCurrentSelection() {
        val v = vm()
        // The night latch keys on the current (startup-unresolved)
        // selection, not the stale id the failing composable captured.
        v.onCamera2NightPreviewFailed("0")
        assertEquals(
            Camera2BindKey.bindKey(STARTUP_UNRESOLVED_LENS_ID, CameraMode.PHOTO),
            v.camera2NightFallbackBindKey.value,
        )
        v.onCamera2NightPreviewFailed("0")
        assertEquals(
            Camera2BindKey.bindKey(STARTUP_UNRESOLVED_LENS_ID, CameraMode.PHOTO),
            v.camera2NightFallbackBindKey.value,
        )
        v.clearCamera2NightFallback()
        assertEquals(null, v.camera2NightFallbackBindKey.value)
    }
}
