package dev.astatin3.ma.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconFlashAuto
import com.vayunmathur.library.ui.IconFlashOff
import com.vayunmathur.library.ui.IconFlashOn
import com.vayunmathur.library.ui.IconFlashlight
import com.vayunmathur.library.ui.IconGrid
import com.vayunmathur.library.ui.IconMic
import com.vayunmathur.library.ui.IconMicOff
import com.vayunmathur.library.ui.IconTimer
import com.vayunmathur.library.ui.IconToolsLevel
import com.vayunmathur.library.ui.SelectableDropdownMenuItem
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.camera.R
import dev.astatin3.ma.camera.domain.VideoQualityOption
import dev.astatin3.ma.camera.platform.AspectRatioOption
import dev.astatin3.ma.camera.platform.FlashMode
import dev.astatin3.ma.camera.platform.TimerDuration
import dev.astatin3.ma.camera.platform.camera2.FrameSize
import dev.astatin3.ma.camera.platform.camera2.StreamSelection

/** Aspect ratios offered by the still-crop picker. 3:2 stays readable in old data, not selectable. */
private val ASPECT_OPTIONS = listOf(
    AspectRatioOption.RATIO_4_3,
    AspectRatioOption.RATIO_16_9,
    AspectRatioOption.RATIO_1_1,
)

private fun FlashMode.labelRes(): Int = when (this) {
    FlashMode.OFF -> R.string.flash_off
    FlashMode.AUTO -> R.string.flash_auto
    FlashMode.ON -> R.string.flash_on
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CameraTopBar(
    flashMode: FlashMode,
    torchEnabled: Boolean,
    hasFlashUnit: Boolean,
    screenFlashAvailable: Boolean = false,
    gridEnabled: Boolean,
    levelEnabled: Boolean,
    aspectRatio: AspectRatioOption,
    stillCropEnabled: Boolean,
    isPhotoType: Boolean,
    isVideoType: Boolean,
    micMuted: Boolean,
    timerDuration: TimerDuration,
    videoQualityOptions: List<VideoQualityOption>,
    videoQuality: VideoQualityOption?,
    stillSizeOptions: List<FrameSize>,
    stillSize: FrameSize?,
    onFlashChange: (FlashMode) -> Unit,
    onTorchToggle: () -> Unit,
    onGridToggle: () -> Unit,
    onLevelToggle: () -> Unit,
    onAspectChange: (AspectRatioOption) -> Unit,
    onMicToggle: () -> Unit,
    onTimerChange: (TimerDuration) -> Unit,
    onVideoQualityChange: (VideoQualityOption) -> Unit,
    onStillSizeChange: (FrameSize) -> Unit,
    iconRotation: Float
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        // Centred rather than packed left: the control count changes with the mode (level in photo,
        // mic in video), so a left-aligned row shifts its contents around as you switch modes.
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Flash/torch share the same LED: without a flash unit the torch is dead, but a
        // front lens can still flash via the screen (CameraX FLASH_MODE_SCREEN), so the
        // flash picker stays available there and only the torch long-press goes away.
        // With neither a unit nor screen flash the control is dead, so hide it instead
        // of showing a button that does nothing.
        if (hasFlashUnit || screenFlashAvailable) {
            var flashExpanded by remember { mutableStateOf(false) }
            val flashBg = if (torchEnabled || flashMode != FlashMode.OFF) Color(0xFF3C3C3C) else Color.Transparent
            val flashLabel = stringResource(R.string.flash)
            Box {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(flashBg, CircleShape)
                        .semantics { contentDescription = flashLabel }
                        .combinedClickable(
                            onClick = { flashExpanded = true },
                            onLongClick = if (hasFlashUnit) onTorchToggle else null
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val flashIconModifier = Modifier.size(22.dp).rotate(iconRotation)
                    if (torchEnabled) {
                        IconFlashlight(flashIconModifier, Color.White)
                    } else {
                        when (flashMode) {
                            FlashMode.ON -> IconFlashOn(flashIconModifier, Color.White)
                            FlashMode.OFF -> IconFlashOff(flashIconModifier, Color.White)
                            FlashMode.AUTO -> IconFlashAuto(flashIconModifier, Color.White)
                        }
                    }
                }
                DropdownMenu(
                    expanded = flashExpanded,
                    onDismissRequest = { flashExpanded = false }
                ) {
                    listOf(FlashMode.OFF, FlashMode.AUTO, FlashMode.ON).forEach { mode ->
                        SelectableDropdownMenuItem(
                            selected = mode == flashMode,
                            onClick = {
                                onFlashChange(mode)
                                flashExpanded = false
                            },
                            text = { Text(stringResource(mode.labelRes())) },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }
        }

        val gridBg = if (gridEnabled) Color(0xFF3C3C3C) else Color.Transparent
        IconButton(
            onClick = onGridToggle,
            modifier = Modifier
                .size(40.dp)
                .background(gridBg, CircleShape)
        ) {
            IconGrid(Modifier.size(22.dp).rotate(iconRotation), Color.White)
        }

        // The still crop only binds on the photo sessions (PHOTO/PORTRAIT ImageCapture):
        // hide the picker elsewhere so it can't promise a 1:1 video or pano it won't deliver.
        if (stillCropEnabled) {
            var aspectExpanded by remember { mutableStateOf(false) }
            // A legacy 3:2 value cannot be selected again; show it until the
            // next pick, but only the three current options are offered.
            val aspectLabel = stringResource(R.string.settings_aspect_ratio)
            Box {
                IconButton(
                    onClick = { aspectExpanded = true },
                    modifier = Modifier.height(40.dp).widthIn(min = 40.dp)
                ) {
                    Text(
                        aspectRatio.label,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .rotate(iconRotation)
                            .semantics { contentDescription = aspectLabel },
                    )
                }
                DropdownMenu(
                    expanded = aspectExpanded,
                    onDismissRequest = { aspectExpanded = false }
                ) {
                    ASPECT_OPTIONS.forEach { ratio ->
                        SelectableDropdownMenuItem(
                            selected = ratio == aspectRatio,
                            onClick = {
                                onAspectChange(ratio)
                                aspectExpanded = false
                            },
                            text = { Text(ratio.label) },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }
        }

        // One resolution control per mode family: video lists real
        // encoder+HAL size/fps combinations, still modes list JPEG sizes.
        // PANORAMA/PHOTOSPHERE and SLOW_MO deliberately get neither: they
        // do not use the JPEG still size or the fixed normal-frame-rate path.
        if (stillCropEnabled && stillSizeOptions.isNotEmpty() && stillSize != null) {
            var stillExpanded by remember { mutableStateOf(false) }
            val stillLabel = stringResource(R.string.settings_photo_resolution)
            Box {
                IconButton(
                    onClick = { stillExpanded = true },
                    modifier = Modifier.height(40.dp).widthIn(min = 40.dp)
                ) {
                    Text(
                        StreamSelection.megapixelLabel(stillSize),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .rotate(iconRotation)
                            .semantics { contentDescription = stillLabel },
                    )
                }
                DropdownMenu(
                    expanded = stillExpanded,
                    onDismissRequest = { stillExpanded = false }
                ) {
                    stillSizeOptions.forEach { size ->
                        SelectableDropdownMenuItem(
                            selected = size == stillSize,
                            onClick = {
                                onStillSizeChange(size)
                                stillExpanded = false
                            },
                            text = { Text(StreamSelection.megapixelLabel(size)) },
                            supportingText = { Text("${size.width} × ${size.height}") },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }
        } else if (isVideoType && videoQualityOptions.isNotEmpty() && videoQuality != null) {
            var qualityExpanded by remember { mutableStateOf(false) }
            val qualityLabel = stringResource(R.string.settings_video_quality)
            Box {
                IconButton(
                    onClick = { qualityExpanded = true },
                    modifier = Modifier.height(40.dp).widthIn(min = 40.dp)
                ) {
                    Text(
                        videoQuality.label,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .rotate(iconRotation)
                            .semantics { contentDescription = qualityLabel },
                    )
                }
                DropdownMenu(
                    expanded = qualityExpanded,
                    onDismissRequest = { qualityExpanded = false }
                ) {
                    videoQualityOptions.forEach { option ->
                        SelectableDropdownMenuItem(
                            selected = option == videoQuality,
                            onClick = {
                                onVideoQualityChange(option)
                                qualityExpanded = false
                            },
                            text = { Text(option.label) },
                            supportingText = {
                                Text("${option.tier.width} × ${option.tier.height}")
                            },
                            selectedLeadingIcon = { IconCheck() },
                        )
                    }
                }
            }
        }

        if (isPhotoType) {
            val levelBg = if (levelEnabled) Color(0xFF3C3C3C) else Color.Transparent
            IconButton(
                onClick = onLevelToggle,
                modifier = Modifier
                    .size(40.dp)
                    .background(levelBg, CircleShape)
            ) {
                IconToolsLevel(
                    Modifier.size(22.dp).rotate(iconRotation),
                    Color.White
                )
            }
        }

        var timerExpanded by remember { mutableStateOf(false) }
        val timerBg = if (timerDuration != TimerDuration.NONE) Color(0xFF3C3C3C) else Color.Transparent
        Box {
            IconButton(
                onClick = { timerExpanded = true },
                modifier = Modifier
                    .size(40.dp)
                    .background(timerBg, CircleShape)
            ) {
                if (timerDuration == TimerDuration.NONE) {
                    IconTimer(Modifier.size(22.dp).rotate(iconRotation), Color.White)
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconTimer(Modifier.size(14.dp).rotate(iconRotation), Color.White)
                        Text(
                            timerDuration.seconds.toString(),
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 10.sp,
                        )
                    }
                }
            }
            DropdownMenu(
                expanded = timerExpanded,
                onDismissRequest = { timerExpanded = false }
            ) {
                TimerDuration.entries.forEach { duration ->
                    SelectableDropdownMenuItem(
                        selected = duration == timerDuration,
                        onClick = {
                            onTimerChange(duration)
                            timerExpanded = false
                        },
                        text = {
                            Text(
                                if (duration == TimerDuration.NONE) {
                                    stringResource(R.string.timer_off)
                                } else {
                                    stringResource(R.string.timer_seconds, duration.seconds)
                                },
                            )
                        },
                        selectedLeadingIcon = { IconCheck() },
                    )
                }
            }
        }

        if (isVideoType) {
            val micBg = if (micMuted) Color(0xFF3C3C3C) else Color.Transparent
            IconButton(
                onClick = onMicToggle,
                modifier = Modifier
                    .size(40.dp)
                    .background(micBg, CircleShape)
            ) {
                if (micMuted) IconMicOff(Modifier.size(22.dp).rotate(iconRotation), Color.White)
                else IconMic(Modifier.size(22.dp).rotate(iconRotation), Color.White)
            }
        }
    }
}
