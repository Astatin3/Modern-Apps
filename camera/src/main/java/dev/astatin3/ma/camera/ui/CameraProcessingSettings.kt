package dev.astatin3.ma.camera.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.SettingsSwitchRow
import dev.astatin3.ma.camera.R

/**
 * Post-processing rows owned by [SettingsPage] (issue #662): the noise-reduction
 * and edge-sharpening switches. Rows only — the page owns the section.
 * Stateless: the caller passes the values plus change callbacks.
 */
@Composable
fun CameraProcessingSettings(
    noiseReductionEnabled: Boolean,
    edgeSharpeningEnabled: Boolean,
    onNoiseReductionChange: (Boolean) -> Unit,
    onEdgeSharpeningChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        SettingsSwitchRow(
            title = stringResource(R.string.settings_noise_reduction),
            supportingText = stringResource(R.string.settings_noise_reduction_description),
            checked = noiseReductionEnabled,
            onCheckedChange = onNoiseReductionChange,
        )
        SettingsSwitchRow(
            title = stringResource(R.string.settings_edge_sharpening),
            supportingText = stringResource(R.string.settings_edge_sharpening_description),
            checked = edgeSharpeningEnabled,
            onCheckedChange = onEdgeSharpeningChange,
        )
    }
}
