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
 * Decoding one frame of the clip costs a few hundred milliseconds on this class
 * of device, so the preview does not decode per slider tick: opening the sheet
 * prefetches [SAMPLE_COUNT] evenly spaced frames ([FrameExtract.prefetchSamples],
 * in parallel) and a drag repaints from those, which is a cache read. Once the
 * thumb rests for [EXACT_DECODE_DEBOUNCE_MS] the frame at its exact position is
 * decoded and replaces the sample; on a clip short enough for the samples to be
 * closer together than a video frame ([DENSE_STRIP_MS]) the nearest sample is
 * that frame and no decode runs. [initialFrame] (the frame the editor already
 * shows) is painted until the first sample arrives.
 *
 * The sheet degrades to a hint when the clip has no readable duration.
 */
@Composable
internal fun EditorFrameSheet(
    clip: MotionClip,
    selectedMs: Long?,
    initialFrame: Bitmap?,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val uri = remember(clip) { clip.uri }
    val durationMs = clip.durationMs.coerceAtLeast(0L)
    var sliderMs by remember(clip) {
        mutableLongStateOf((selectedMs ?: 0L).coerceIn(0L, durationMs))
    }
    var sampleTimes by remember(clip) { mutableStateOf(LongArray(0)) }
    var displayed by remember(clip) { mutableStateOf(initialFrame) }
    LaunchedEffect(clip) {
        FrameExtract.prefetchSamples(context, uri, durationMs, SAMPLE_EDGE, SAMPLE_COUNT) { time ->
            sampleTimes = sampleTimes + time
        }
    }
    LaunchedEffect(sliderMs, sampleTimes, durationMs) {
        if (durationMs <= 0L) return@LaunchedEffect
        if (sliderMs == selectedMs) {
            // The editor's own frame is the exact frame at the starting position.
            initialFrame?.let { displayed = it }
            return@LaunchedEffect
        }
        // Repaint from the prefetched strip at once; the exact frame is only
        // decoded once the thumb rests, so a drag queues no decodes at all.
        FrameExtract.cachedSample(uri, sliderMs, SAMPLE_EDGE, sampleTimes)?.let { displayed = it }
        if (durationMs <= DENSE_STRIP_MS) return@LaunchedEffect
        delay(EXACT_DECODE_DEBOUNCE_MS)
        FrameExtract.scaledFrameAt(context, uri, sliderMs, SAMPLE_EDGE)?.let { displayed = it }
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
                        val frame = displayed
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

/** Longest edge of the preview frames the scrubber paints. */
private const val SAMPLE_EDGE = 480

/** Sample frames prefetched across the clip for the drag preview. */
private const val SAMPLE_COUNT = 8

/** Quiet time after the last slider move before the exact frame is decoded. */
private const val EXACT_DECODE_DEBOUNCE_MS = 120L

/**
 * Clips no longer than this have samples closer together than a video frame
 * (about 40 ms), so the nearest sample is the frame the thumb is on and the
 * extra decode is skipped.
 */
private const val DENSE_STRIP_MS = SAMPLE_COUNT * 40L
