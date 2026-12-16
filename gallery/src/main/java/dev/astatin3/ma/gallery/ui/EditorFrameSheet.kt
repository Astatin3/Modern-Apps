package dev.astatin3.ma.gallery.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.platform.FrameExtract
import dev.astatin3.ma.gallery.platform.MotionClip
import kotlinx.coroutines.delay
import kotlin.math.roundToLong

/** Longest side of the frame decode the slider previews while dragging. */
private const val PREVIEW_MAX_EDGE = 480

/** Quiet time before a slider move decodes its preview frame. */
private const val PREVIEW_SETTLE_MS = 60L

/**
 * Key-frame picker for a motion clip: one slider across the clip's full
 * timeline with the frame at the slider's position previewed above it.
 *
 * Moving the slider reports the time in milliseconds through [onSelect] when
 * the drag ends (and when the sheet is dismissed after a move, so a drag that
 * is closed still lands); the editor then draws that frame as its image and
 * remembers the time for the saved motion photo's presentation timestamp.
 * [selectedMs] starts the slider on the current key frame.
 *
 * The preview is decoded with [FrameExtract.scaledFrameAt] on `Dispatchers.IO`
 * after the slider settles, never on the main thread, and the sheet degrades to
 * a hint when the clip has no readable duration.
 */
@Composable
internal fun EditorFrameSheet(
    clip: MotionClip,
    selectedMs: Long?,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val uri = remember(clip) { clip.uri }
    val durationMs = clip.durationMs.coerceAtLeast(0L)
    var sliderMs by remember(clip) {
        mutableLongStateOf((selectedMs ?: 0L).coerceIn(0L, durationMs))
    }
    var preview by remember(clip) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(clip, sliderMs) {
        if (durationMs <= 0) return@LaunchedEffect
        // Settle before decoding so a drag does not queue a decode per tick.
        delay(PREVIEW_SETTLE_MS)
        FrameExtract.scaledFrameAt(context, uri, sliderMs, PREVIEW_MAX_EDGE)?.let { preview = it }
    }
    val timeText =
        stringResource(
            R.string.scrubber_time_of,
            formatClipTime(sliderMs),
            formatClipTime(durationMs),
        )
    val dismiss = {
        if (sliderMs != selectedMs) onSelect(sliderMs)
        onDismiss()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = dismiss,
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
                    IconButton(onClick = dismiss) {
                        IconClose()
                    }
                }
                if (durationMs <= 0) {
                    Text(
                        text = stringResource(R.string.editor_key_frame_empty),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val frame = preview
                        if (frame != null) {
                            Image(
                                bitmap = frame.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit,
                            )
                        }
                    }
                    Slider(
                        value = sliderMs.toFloat(),
                        onValueChange = { value ->
                            sliderMs = value.roundToLong().coerceIn(0L, durationMs)
                        },
                        onValueChangeFinished = {
                            if (sliderMs != selectedMs) onSelect(sliderMs)
                        },
                        valueRange = 0f..durationMs.toFloat(),
                        modifier = Modifier.fillMaxWidth(),
                        valueFormatter = { value ->
                            context.getString(
                                R.string.scrubber_time_of,
                                formatClipTime(value.roundToLong()),
                                formatClipTime(durationMs),
                            )
                        },
                    )
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
