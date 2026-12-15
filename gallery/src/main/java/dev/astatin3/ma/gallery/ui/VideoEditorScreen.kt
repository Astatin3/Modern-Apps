package dev.astatin3.ma.gallery.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconRotateLeft
import com.vayunmathur.library.ui.IconRotateRight
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.RangeSlider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.data.VideoEditExporter
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.platform.FrameExtract
import dev.astatin3.ma.gallery.platform.ItemUris
import dev.astatin3.ma.gallery.platform.VideoClipPlayer
import dev.astatin3.ma.gallery.platform.VideoRemuxer
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * Lossless editor for one video [item]: quarter-turn rotation and a trim range,
 * saved as a new MP4 copy.
 *
 * Neither tool re-encodes: rotation is the output's display matrix and the trim
 * copies the samples between the cut points (see [VideoRemuxer]), so the
 * preview shows the source and the rotate buttons turn it on screen to match
 * what Save will write. The trim slider works in milliseconds and reports the
 * range that will be kept; the output is written by [VideoEditExporter] and the
 * source is never modified.
 */
@Composable
fun VideoEditorScreen(
    item: GalleryItem,
    onClose: () -> Unit,
    onSaved: (Uri) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    val uri = remember(item.id) { ItemUris.contentUri(item) }
    var durationMs by remember(item.id) { mutableLongStateOf(0L) }
    var turns by remember(item.id) { mutableIntStateOf(0) }
    var trimStart by remember(item.id) { mutableFloatStateOf(0f) }
    var trimEnd by remember(item.id) { mutableFloatStateOf(0f) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(item.id) {
        durationMs = uri?.let { FrameExtract.durationMs(context, it) } ?: 0L
        trimEnd = durationMs.toFloat()
    }
    val edit =
        VideoRemuxer.Edit(
            rotationQuarterTurns = turns,
            trimStartMs = trimStart.roundToLong().takeIf { it > 0L },
            trimEndMs = trimEnd.roundToLong().takeIf { durationMs > 0L && it < durationMs },
        )
    val canSave = !saving && uri != null && !VideoRemuxer.isIdentity(edit)
    val saveLabel = stringResource(R.string.editor_save)
    val saveFailedMessage = stringResource(R.string.video_editor_save_failed)
    val onSave: () -> Unit = {
        if (canSave) {
            saving = true
            scope.launch {
                val saved = VideoEditExporter.save(context, item, edit)
                saving = false
                if (saved == null) messenger.show(saveFailedMessage) else onSaved(saved)
            }
        }
    }

    AppScaffold(
        title = stringResource(R.string.video_editor_title),
        modifier = modifier,
        onClose = onClose,
        actions = {
            IconButton(onClick = onSave, enabled = canSave) {
                IconSave(modifier = Modifier.clearAndSetSemantics { contentDescription = saveLabel })
            }
        },
        bottomBar = {
            VideoEditorControls(
                durationMs = durationMs,
                trimStart = trimStart,
                trimEnd = trimEnd,
                onTrimChange = { start, end ->
                    trimStart = start
                    trimEnd = end
                },
                onRotate = { delta ->
                    turns = ((turns + delta) % QUARTER_TURNS + QUARTER_TURNS) % QUARTER_TURNS
                },
            )
        },
        containerColor = Color.Black,
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            // A quarter turn swaps the picture's axes: shrink it so the rotated
            // frame still fits the page instead of being cropped.
            val scale =
                if (turns % 2 == 0) {
                    1f
                } else {
                    val ratio = maxWidth / maxHeight
                    minOf(ratio, 1f / ratio)
                }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (uri != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                rotationZ = QUARTER_TURN_DEGREES * turns
                                scaleX = scale
                                scaleY = scale
                            },
                    ) {
                        // The player paints nothing until playback starts, so
                        // the page keeps the clip's own frame underneath it.
                        rememberStillFrameModel(item)?.let { model ->
                            AsyncImage(
                                model = model,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit,
                            )
                        }
                        VideoClipPlayer(uri = uri, isSettledPage = true, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

/**
 * Bottom bar for the video editor: rotate left/right, plus the trim range and
 * the times it currently keeps.
 *
 * The slider is disabled until the clip's duration is known; every control
 * reports to the caller and the bar owns no edit state. It is a scaffold
 * `bottomBar`, so it applies the navigation-bar inset itself.
 */
@Composable
internal fun VideoEditorControls(
    durationMs: Long,
    trimStart: Float,
    trimEnd: Float,
    onTrimChange: (Float, Float) -> Unit,
    onRotate: (Int) -> Unit,
) {
    val rotateLeft = stringResource(R.string.editor_rotate_left)
    val rotateRight = stringResource(R.string.editor_rotate_right)
    val trimLabel = stringResource(R.string.video_editor_trim)
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = trimLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        RangeSlider(
            value = trimStart..trimEnd,
            onValueChange = { range -> onTrimChange(range.start, range.endInclusive) },
            modifier = Modifier.fillMaxWidth(),
            enabled = durationMs > 0L,
            valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
        )
        Text(
            text = "${formatTime(trimStart.toLong())} – ${formatTime(trimEnd.toLong())}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = { onRotate(-1) }) {
                IconRotateLeft(modifier = Modifier.clearAndSetSemantics { contentDescription = rotateLeft })
            }
            IconButton(onClick = { onRotate(1) }) {
                IconRotateRight(modifier = Modifier.clearAndSetSemantics { contentDescription = rotateRight })
            }
        }
    }
}

/**
 * `m:ss.s` for a millisecond time: motion clips and short trims are sub-second,
 * and whole seconds would show every one of them as `0:00`.
 */
private fun formatTime(timeMs: Long): String {
    val totalTenths = (timeMs / 100).coerceAtLeast(0)
    val seconds = totalTenths / 10
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}.${totalTenths % 10}"
}

/** Quarter turns in a full rotation. */
private const val QUARTER_TURNS = 4

/** Degrees per quarter turn. */
private const val QUARTER_TURN_DEGREES = 90f
