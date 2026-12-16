package dev.astatin3.ma.camera.ui

import androidx.compose.foundation.layout.Column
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
            Column {
                CameraProcessingSettings(
                    noiseReductionEnabled = noise, edgeSharpeningEnabled = edge,
                    onNoiseReductionChange = { noise = it },
                    onEdgeSharpeningChange = { edge = it },
                )
                CameraMotionPhotoSettings(
                    motionPhotoDuration = duration,
                    onMotionDurationChange = { duration = it },
                )
            }
        }
        rule.onAllNodes(isToggleable())[0].performClick()
        assertEquals(false, noise)
        rule.onAllNodes(isToggleable())[1].performClick()
        assertEquals(true, edge)
        // Single dropdown: open and pick a different entry.
        rule.onNodeWithText("1 second", substring = true).performClick()
        rule.waitForIdle()
        // Pick a sub-second entry so the ms label is exercised too.
        rule.onAllNodes(hasText("500 ms", substring = true))[0].performClick()
        assertEquals(MotionPhotoDuration.MS500, duration)
    }

    @Test fun motionPhotoSingleDropdownOffersOffAndLengths() {
        var duration = MotionPhotoDuration.THREE
        rule.setContent {
            Column {
                CameraProcessingSettings(
                    noiseReductionEnabled = true, edgeSharpeningEnabled = true,
                    onNoiseReductionChange = {}, onEdgeSharpeningChange = {},
                )
                CameraMotionPhotoSettings(
                    motionPhotoDuration = duration,
                    onMotionDurationChange = { duration = it },
                )
            }
        }
        // The clip length stays a dropdown: the only toggles are the two
        // post-processing switches plus the pre-roll buffer switch.
        assertEquals(3, rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
        // The dropdown offers Off alongside the lengths; picking Off lands.
        rule.onNodeWithText("3 seconds", substring = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(dev.astatin3.ma.camera.R.string.settings_motion_photo_off))
            .performClick()
        assertEquals(MotionPhotoDuration.OFF, duration)
    }

    @Test fun motionPhotoOffShownAndCapturePathOffOnJpeg() {
        rule.setContent {
            Column {
                CameraProcessingSettings(
                    noiseReductionEnabled = true, edgeSharpeningEnabled = true,
                    onNoiseReductionChange = {}, onEdgeSharpeningChange = {},
                )
                CameraMotionPhotoSettings(
                    motionPhotoDuration = MotionPhotoDuration.OFF,
                    onMotionDurationChange = {},
                )
            }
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
