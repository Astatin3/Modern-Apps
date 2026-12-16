package dev.astatin3.ma.camera.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.camera.R
import dev.astatin3.ma.camera.platform.MOTION_PHOTO_DEFAULT_FPS
import dev.astatin3.ma.camera.platform.MotionPhotoDuration

/**
 * Post-processing settings rows owned by [SettingsPage]: the noise-reduction and
 * edge-sharpening toggles (issue #662) plus the single Motion Photo dropdown
 * (Off or a clip length, issue #712). Stateless: the caller passes values plus
 * change callbacks.
 */
@Composable
fun CameraPostProcessingSettings(
    noiseReductionEnabled: Boolean,
    edgeSharpeningEnabled: Boolean,
    motionPhotoDuration: MotionPhotoDuration,
    motionPhotoFrameRate: Int = MOTION_PHOTO_DEFAULT_FPS,
    motionFrameRateOptions: List<Int> = listOf(MOTION_PHOTO_DEFAULT_FPS),
    motionPreRoll: Boolean = false,
    onNoiseReductionChange: (Boolean) -> Unit,
    onEdgeSharpeningChange: (Boolean) -> Unit,
    onMotionDurationChange: (MotionPhotoDuration) -> Unit,
    onMotionFrameRateChange: (Int) -> Unit = {},
    onMotionPreRollChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        SettingsSection(title = stringResource(R.string.settings_noise_reduction)) {
            SettingsSwitchRow(
                title = stringResource(R.string.settings_noise_reduction_description),
                checked = noiseReductionEnabled,
                onCheckedChange = onNoiseReductionChange,
            )
        }

        SettingsSection(title = stringResource(R.string.settings_edge_sharpening)) {
            SettingsSwitchRow(
                title = stringResource(R.string.settings_edge_sharpening_description),
                checked = edgeSharpeningEnabled,
                onCheckedChange = onEdgeSharpeningChange,
            )
        }

        SettingsSection(title = stringResource(R.string.settings_motion_photo)) {
            SettingsSwitchRow(
                title = stringResource(R.string.settings_motion_pre_roll),
                checked = motionPreRoll,
                onCheckedChange = onMotionPreRollChange,
            )
            // Built from [OutlinedButton] + [DropdownMenu] like the codec/audio pickers
            // in SettingsPage, rather than the library's `ExposedDropdownMenu` wrapper,
            // which currently recurses into itself.
            // Off is always selectable; an effective AVIF selection only disables the
            // clip lengths, and the control still shows the stored choice honestly.
            var motionExpanded by remember { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                OutlinedButton(
                    onClick = { motionExpanded = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        motionSettingLabel(motionPhotoDuration),
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconArrowDropDown()
                }
                DropdownMenu(
                    expanded = motionExpanded,
                    onDismissRequest = { motionExpanded = false }
                ) {
                    MotionPhotoDuration.entries.forEach { duration ->
                        SelectableDropdownMenuItem(
                            selected = duration == motionPhotoDuration,
                            onClick = {
                                onMotionDurationChange(duration)
                                motionExpanded = false
                            },
                            text = {
                                Text(motionSettingLabel(duration))
                            },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }

            // Frame rate: only rates the lens and encoder really stream are
            // offered, so a device without a high-rate range shows just 30.
            var fpsExpanded by remember { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                OutlinedButton(
                    onClick = { fpsExpanded = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.settings_motion_photo_frame_rate),
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(stringResource(R.string.motion_frame_rate_value, motionPhotoFrameRate))
                    IconArrowDropDown()
                }
                DropdownMenu(
                    expanded = fpsExpanded,
                    onDismissRequest = { fpsExpanded = false }
                ) {
                    motionFrameRateOptions.forEach { fps ->
                        SelectableDropdownMenuItem(
                            selected = fps == motionPhotoFrameRate,
                            onClick = {
                                onMotionFrameRateChange(fps)
                                fpsExpanded = false
                            },
                            text = {
                                Text(stringResource(R.string.motion_frame_rate_value, fps))
                            },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }
        }
    }
}

/** Localized label for one Motion Photo setting ("Off" / "250 ms" / "3 seconds"). */
@Composable
private fun motionSettingLabel(setting: MotionPhotoDuration): String =
    if (!setting.isEnabled) {
        stringResource(R.string.settings_motion_photo_off)
    } else if (setting.millis < MILLIS_PER_SECOND) {
        stringResource(R.string.motion_duration_millis, setting.millis)
    } else {
        val seconds = setting.millis / MILLIS_PER_SECOND
        pluralStringResource(R.plurals.motion_duration, seconds, seconds)
    }

private const val MILLIS_PER_SECOND = 1_000
