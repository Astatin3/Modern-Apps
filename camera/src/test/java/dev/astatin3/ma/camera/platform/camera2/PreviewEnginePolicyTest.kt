package dev.astatin3.ma.camera.platform.camera2

import dev.astatin3.ma.camera.platform.CameraMode
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class PreviewEnginePolicyTest {

    @Test fun supportedModesIsAllModes() {
        assertEquals(CameraMode.entries.toSet(), PreviewEnginePolicy.supportedModes)
    }

    @Test fun everyModeUsesCamera2() {
        // No off switch exists: every mode previews through Camera2.
        for (mode in CameraMode.entries) {
            assertTrue(PreviewEnginePolicy.usesCamera2(mode), "$mode must use Camera2")
            assertNull(PreviewEnginePolicy.exclusionReason(mode), "$mode")
        }
    }

    @Test fun ringGatesDefaultOn() {
        assertTrue(ReprocessRingGate.ENABLED)
        assertTrue(RawRingGate.ENABLED)
    }

    @Test fun bindKeyIsLensPlusMode() {
        assertEquals("0:PHOTO", Camera2BindKey.bindKey("0", CameraMode.PHOTO))
        assertEquals("cam9:VIDEO", Camera2BindKey.bindKey("cam9", CameraMode.VIDEO))
    }
}
