package dev.astatin3.ma.camera.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavKey
import dev.astatin3.ma.camera.data.setMotionPhotoDuration
import dev.astatin3.ma.camera.platform.CameraViewModel
import dev.astatin3.ma.camera.platform.MotionPhotoDuration
import dev.astatin3.ma.camera.platform.motionPhotoEligible
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.serialization.Serializable
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Cov-c2: SettingsPage interactions (dropdowns, switches, post-processing). */
@RunWith(AndroidJUnit4::class)
class CameraCovC2SettingsTest {

    @get:Rule val rule = createComposeRule()

    @Serializable
    private sealed interface TestRoute : NavKey {
        @Serializable data object Home : TestRoute
    }

    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun str(id: Int): String = context.getString(id)

    @Test fun settingsPageTogglesMirrorAndPostProcessing() {
        val viewModel = vm()
        val backStack = NavBackStack<TestRoute>(arrayOf(TestRoute.Home))
        rule.setContent { SettingsPage(backStack, viewModel) }
        rule.onNodeWithText(str(dev.astatin3.ma.camera.R.string.settings_mirror_front)).assertIsDisplayed()
        val mirrorBefore = viewModel.mirrorFront.value
        // Toggleable nodes are the switches; the first is Selfie mirroring.
        rule.onAllNodes(isToggleable())[0].performClick()
        assertEquals(!mirrorBefore, viewModel.mirrorFront.value)
    }

    @Test fun settingsPageSelectsAudioInputDevice() {
        // The picker lists only real physical devices (none under
        // Robolectric, which has no input hardware), never a synthetic
        // default row or AudioSource-type labels like "Camcorder".
        val viewModel = vm()
        val backStack = NavBackStack<TestRoute>(arrayOf(TestRoute.Home))
        rule.setContent { SettingsPage(backStack, viewModel) }
        rule.onNode(hasScrollAction()).performScrollToNode(
            hasText(str(dev.astatin3.ma.camera.R.string.settings_audio_input_device))
        )
        assertEquals(
            dev.astatin3.ma.camera.platform.camera2.AudioInputDeviceSelection.AUTO,
            viewModel.audioInputDevice.value,
        )
        assertTrue(
            rule.onAllNodesWithText("Camcorder", substring = true).fetchSemanticsNodes().isEmpty(),
            "Settings must not offer AudioSource-type choices",
        )
        // No synthetic row: with no real devices the button shows the
        // record-time system-route placeholder, and opening it offers no
        // "Auto" (or any other synthetic) entry to pick.
        assertTrue(
            rule.onAllNodesWithText("Auto", substring = true).fetchSemanticsNodes().isEmpty(),
            "Settings must not offer a synthetic Auto audio device",
        )
        rule.onNodeWithText(
            str(dev.astatin3.ma.camera.R.string.settings_audio_input_device_unselected),
            substring = true,
        ).performClick()
        rule.waitForIdle()
        assertTrue(
            rule.onAllNodesWithText("Auto", substring = true).fetchSemanticsNodes().isEmpty(),
            "Audio dropdown must contain only real devices",
        )
        assertEquals(
            dev.astatin3.ma.camera.platform.camera2.AudioInputDeviceSelection.AUTO,
            viewModel.audioInputDevice.value,
        )
    }

    @Test fun settingsPageHasNoAudioCodecRow() {
        // Opus-only: audio encoding is not selectable, so Settings must
        // not offer an audio-codec row (the audio input device row stays).
        val viewModel = vm()
        val backStack = NavBackStack<TestRoute>(arrayOf(TestRoute.Home))
        rule.setContent { SettingsPage(backStack, viewModel) }
        rule.onNode(hasScrollAction()).performScrollToNode(
            hasText(str(dev.astatin3.ma.camera.R.string.settings_audio_input_device))
        )
        assertTrue(
            rule.onAllNodesWithText("Audio codec", substring = true).fetchSemanticsNodes().isEmpty(),
            "Settings must not show an audio-codec picker (Opus is the only option)",
        )
    }

    @Test fun postProcessingSettingsToggleAndDuration() {
        var noise = true
        var edge = false
        var duration = MotionPhotoDuration.ONE
        rule.setContent {
            CameraPostProcessingSettings(
                noiseReductionEnabled = noise, edgeSharpeningEnabled = edge,
                motionPhotoDuration = duration,
                motionPhotoBlockedByAvif = false,
                onNoiseReductionChange = { noise = it },
                onEdgeSharpeningChange = { edge = it },
                onMotionDurationChange = { duration = it },
            )
        }
        rule.onAllNodes(isToggleable())[0].performClick()
        assertEquals(false, noise)
        rule.onAllNodes(isToggleable())[1].performClick()
        assertEquals(true, edge)
        // Single dropdown: open and pick a different entry.
        rule.onNodeWithText("1 second", substring = true).performClick()
        rule.waitForIdle()
        val target = MotionPhotoDuration.entries.first { it != duration && it.isEnabled }
        rule.onAllNodes(hasText("${target.seconds}", substring = true))[0].performClick()
        assertNotEquals(MotionPhotoDuration.ONE, duration)
    }

    @Test fun motionPhotoSingleDropdownOffersOffAndLengths() {
        var duration = MotionPhotoDuration.THREE
        rule.setContent {
            CameraPostProcessingSettings(
                noiseReductionEnabled = true, edgeSharpeningEnabled = true,
                motionPhotoDuration = duration,
                motionPhotoBlockedByAvif = false,
                onNoiseReductionChange = {}, onEdgeSharpeningChange = {},
                onMotionDurationChange = { duration = it },
            )
        }
        // One control only: no Motion Photo toggle remains.
        assertEquals(2, rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        // The dropdown offers Off alongside the lengths; picking Off lands.
        rule.onNodeWithText("3 seconds", substring = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(dev.astatin3.ma.camera.R.string.settings_motion_photo_off))
            .performClick()
        assertEquals(MotionPhotoDuration.OFF, duration)
    }

    @Test fun motionPhotoAvifKeepsStoredDurationAndOffSelectable() {
        var duration = MotionPhotoDuration.THREE
        rule.setContent {
            CameraPostProcessingSettings(
                noiseReductionEnabled = true, edgeSharpeningEnabled = true,
                motionPhotoDuration = duration,
                motionPhotoBlockedByAvif = true,
                onNoiseReductionChange = {}, onEdgeSharpeningChange = {},
                onMotionDurationChange = { duration = it },
            )
        }
        // The control shows the stored value, not a fabricated Off, and stays usable.
        rule.onNodeWithText("3 seconds", substring = true)
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(dev.astatin3.ma.camera.R.string.settings_motion_photo_off))
            .performClick()
        assertEquals(MotionPhotoDuration.OFF, duration)
    }

    @Test fun motionPhotoAvifDisablesClipLengths() {
        var duration = MotionPhotoDuration.THREE
        rule.setContent {
            CameraPostProcessingSettings(
                noiseReductionEnabled = true, edgeSharpeningEnabled = true,
                motionPhotoDuration = duration,
                motionPhotoBlockedByAvif = true,
                onNoiseReductionChange = {}, onEdgeSharpeningChange = {},
                onMotionDurationChange = { duration = it },
            )
        }
        rule.onNodeWithText("3 seconds", substring = true).performClick()
        rule.waitForIdle()
        // Off stays available; every clip length is disabled.
        rule.onNode(hasText("1 second") and isNotEnabled()).assertExists()
        rule.onNode(hasText("3 seconds") and isNotEnabled()).assertExists()
        rule.onNode(hasText("5 seconds") and isNotEnabled()).assertExists()
        assertEquals(MotionPhotoDuration.THREE, duration, "disabled entries must not alter the setting")
    }

    @Test fun motionPhotoOffShownAndCapturePathOffOnJpeg() {
        rule.setContent {
            CameraPostProcessingSettings(
                noiseReductionEnabled = true, edgeSharpeningEnabled = true,
                motionPhotoDuration = MotionPhotoDuration.OFF,
                motionPhotoBlockedByAvif = false,
                onNoiseReductionChange = {}, onEdgeSharpeningChange = {},
                onMotionDurationChange = {},
            )
        }
        rule.onNodeWithText(str(dev.astatin3.ma.camera.R.string.settings_motion_photo_off))
            .assertIsDisplayed()
            .assertIsEnabled()

        val viewModel = vm()
        assertTrue(viewModel.motionPhotoEligible(), "default 3s setting must be motion-eligible")
        viewModel.setMotionPhotoDuration(MotionPhotoDuration.OFF)
        assertFalse(viewModel.motionPhotoEligible(), "stored Off must report motion capture off")
    }
}
