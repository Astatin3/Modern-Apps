package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCrop
import com.vayunmathur.library.ui.IconFlip
import com.vayunmathur.library.ui.IconPlayCircle
import com.vayunmathur.library.ui.IconRotateLeft
import com.vayunmathur.library.ui.IconRotateRight
import com.vayunmathur.library.ui.IconTune
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.EditAdjustments

/**
 * Bottom control bar for the photo editor: rotate left/right, horizontal flip,
 * the adjustment-panel toggle and the crop toggle, with the brightness,
 * contrast and saturation sliders shown above the row while [adjusting].
 *
 * [onKeyFrame] is non-null only for classic XMP motion photos; it adds the
 * key-frame picker button that chooses which clip frame becomes the still.
 *
 * Every button reports its action to the caller; the bar owns no edit state.
 * The bar is a scaffold `bottomBar`, so it applies the navigation-bar inset
 * itself.
 */
@Composable
internal fun EditorControls(
    adjustments: EditAdjustments,
    adjusting: Boolean,
    cropMode: Boolean,
    onAdjustments: (EditAdjustments) -> Unit,
    onRotate: (Int) -> Unit,
    onFlip: () -> Unit,
    onToggleAdjust: () -> Unit,
    onToggleCrop: () -> Unit,
    onKeyFrame: (() -> Unit)? = null,
) {
    val rotateLeft = stringResource(R.string.editor_rotate_left)
    val rotateRight = stringResource(R.string.editor_rotate_right)
    val flip = stringResource(R.string.editor_flip)
    val adjust = stringResource(R.string.editor_adjust)
    val crop = stringResource(R.string.editor_crop)
    val keyFrame = stringResource(R.string.editor_key_frame)
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color.Black)
            .navigationBarsPadding(),
    ) {
        if (adjusting) {
            AdjustmentSlider(
                label = stringResource(R.string.editor_brightness),
                value = adjustments.brightness,
                range = EditAdjustments.MIN_BRIGHTNESS..EditAdjustments.MAX_BRIGHTNESS,
                onValueChange = { onAdjustments(adjustments.copy(brightness = it).normalized()) },
            )
            AdjustmentSlider(
                label = stringResource(R.string.editor_contrast),
                value = adjustments.contrast,
                range = EditAdjustments.MIN_CONTRAST..EditAdjustments.MAX_CONTRAST,
                onValueChange = { onAdjustments(adjustments.copy(contrast = it).normalized()) },
            )
            AdjustmentSlider(
                label = stringResource(R.string.editor_saturation),
                value = adjustments.saturation,
                range = EditAdjustments.MIN_SATURATION..EditAdjustments.MAX_SATURATION,
                onValueChange = { onAdjustments(adjustments.copy(saturation = it).normalized()) },
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { onRotate(-1) }) {
                IconRotateLeft(
                    modifier = Modifier.clearAndSetSemantics { contentDescription = rotateLeft },
                    tint = Color.White,
                )
            }
            IconButton(onClick = { onRotate(1) }) {
                IconRotateRight(
                    modifier = Modifier.clearAndSetSemantics { contentDescription = rotateRight },
                    tint = Color.White,
                )
            }
            IconButton(onClick = onFlip) {
                IconFlip(
                    modifier = Modifier.clearAndSetSemantics { contentDescription = flip },
                    tint = Color.White,
                )
            }
            IconButton(onClick = onToggleAdjust) {
                IconTune(
                    modifier = Modifier.clearAndSetSemantics { contentDescription = adjust },
                    tint = if (adjusting) MaterialTheme.colorScheme.primary else Color.White,
                )
            }
            IconButton(onClick = onToggleCrop) {
                IconCrop(
                    modifier = Modifier.clearAndSetSemantics { contentDescription = crop },
                    tint = if (cropMode) MaterialTheme.colorScheme.primary else Color.White,
                )
            }
            if (onKeyFrame != null) {
                IconButton(onClick = onKeyFrame) {
                    IconPlayCircle(
                        modifier = Modifier.clearAndSetSemantics { contentDescription = keyFrame },
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

/** One labelled slider row in the adjustment panel. */
@Composable
private fun AdjustmentSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(88.dp),
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
    }
}
