package dev.astatin3.ma.gallery.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.platform.FrameExtract
import dev.astatin3.ma.gallery.platform.MotionClip
import kotlinx.coroutines.launch

/** Number of filmstrip frames the key-frame picker decodes. */
private const val FRAME_COUNT = 10

/**
 * Key-frame picker for a classic motion photo's clip: one filmstrip row of
 * [FRAME_COUNT] evenly spaced frames.
 *
 * Tapping a frame reports its time in milliseconds through [onSelect]; the
 * editor then draws that frame as its image and remembers the time for the
 * saved motion photo's presentation timestamp. [selectedMs] marks the current
 * key frame when the sheet is reopened.
 *
 * Frames are decoded with [FrameExtract] on `Dispatchers.IO`, never on the main
 * thread, and the row degrades to a hint when the clip has no readable frames.
 */
@Composable
internal fun EditorFrameSheet(
    clip: MotionClip,
    selectedMs: Long?,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit,
    autoSharpest: Boolean = false,
    onAutoSharpestChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val uri = remember(clip) { clip.uri }
    // Null while the filmstrip decodes: a short clip's frames are decoded on
    // demand, and claiming "no frames" before the decode finishes would hide a
    // picker that is on its way.
    var thumbs by remember(clip) { mutableStateOf<List<Bitmap>?>(null) }
    LaunchedEffect(clip) {
        thumbs =
            if (clip.durationMs > 0) {
                FrameExtract.thumbnails(context, uri, clip.durationMs, FRAME_COUNT)
            } else {
                emptyList()
            }
    }
    // Same spacing FrameExtract.thumbnails uses, so a tile's time matches the
    // frame it paints.
    val times =
        remember(clip.durationMs) {
            val last = (FRAME_COUNT - 1).coerceAtLeast(1)
            (0 until FRAME_COUNT).map { clip.durationMs * it / last }
        }
    val selectedIndex = nearestIndex(selectedMs, times)
    // The sharpest frame is scanned only on request: scoring decodes its own
    // frames, and a clip the user did not ask about should pay nothing.
    var scanning by remember(clip) { mutableStateOf(false) }
    var scanMissed by remember(clip) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    ) {
        Surface(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    // Swallow taps so poking the sheet does not dismiss it.
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) },
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.editor_key_frame),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        IconClose()
                    }
                }
                val frames = thumbs
                if (frames == null) {
                    // Decoding; the row of empty tiles keeps the sheet's height.
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(FRAME_COUNT) {
                            FrameTile(selected = false, onClick = {}, enabled = false) {}
                        }
                    }
                } else if (frames.isEmpty()) {
                    Text(
                        text = stringResource(R.string.editor_key_frame_empty),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text =
                                stringResource(
                                    if (scanMissed) {
                                        R.string.editor_key_frame_no_sharpest
                                    } else {
                                        R.string.editor_key_frame_sharpest
                                    },
                                ),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { onAutoSharpestChange(!autoSharpest) },
                        ) {
                            Text(
                                text =
                                    stringResource(
                                        if (autoSharpest) {
                                            R.string.editor_key_frame_auto_on
                                        } else {
                                            R.string.editor_key_frame_auto_off
                                        },
                                    ),
                            )
                        }
                        TextButton(
                            onClick = {
                                if (scanning) return@TextButton
                                scanning = true
                                scanMissed = false
                                scope.launch {
                                    val best = FrameExtract.sharpestFrameMs(context, uri, clip.durationMs)
                                    scanning = false
                                    if (best != null) {
                                        onSelect(best)
                                    } else {
                                        scanMissed = true
                                    }
                                }
                            },
                            enabled = !scanning,
                        ) {
                            Text(
                                text =
                                    stringResource(
                                        if (scanning) {
                                            R.string.editor_key_frame_scanning
                                        } else {
                                            R.string.editor_key_frame_pick_sharpest
                                        },
                                    ),
                            )
                        }
                    }
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().height(72.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(frames) { index, bitmap ->
                            FrameTile(
                                selected = index == selectedIndex,
                                onClick = { onSelect(times.getOrElse(index) { 0L }) },
                            ) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FrameTile(
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .size(72.dp)
            .clip(shape)
            .then(
                if (selected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                },
            ).background(Color.Black.copy(alpha = 0.25f))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        content()
    }
}

/** Index of the frame at or just after [ms]; -1 when no frame is chosen yet. */
private fun nearestIndex(
    ms: Long?,
    times: List<Long>,
): Int {
    if (ms == null || times.isEmpty()) return -1
    val index = times.indexOfFirst { it >= ms }
    return if (index >= 0) index else times.lastIndex
}
