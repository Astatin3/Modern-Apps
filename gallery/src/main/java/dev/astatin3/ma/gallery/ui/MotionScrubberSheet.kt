package dev.astatin3.ma.gallery.ui

import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.clampCover
import dev.astatin3.ma.gallery.platform.FrameExtract
import dev.astatin3.ma.gallery.platform.ItemUris
import dev.astatin3.ma.gallery.platform.MotionClip
import kotlin.math.roundToInt

/**
 * The key-frame scrubber: a filmstrip, a slider, and the cover/save actions for
 * a motion clip or a burst.
 *
 * Motion selects a time in ms and offers "Set as cover" / "Save frame"; bursts
 * select a frame index and do the same through `meta.json`'s `cover` (index
 * based — never the ms-based [dev.astatin3.ma.gallery.domain.coverMs]). Cover
 * writing is delegated to [onSetCover] by the caller, which owns the sidecar and
 * DB fallback; a frame chosen here only describes the choice.
 *
 * Thumbnails are decoded with `MediaMetadataRetriever` on [kotlinx.coroutines.Dispatchers.IO]
 * at most [THUMB_COUNT] times per item, never on the main thread.
 *
 * [framePainter] is the preview-only seam: when non-null, burst tiles are painted
 * from the given factory instead of decoding the frame URI, because Layoutlib
 * cannot resolve MediaStore/burst content URIs. Production passes null, so real
 * frames always win on device.
 */
@Composable
internal fun MotionScrubberSheet(
    item: GalleryItem,
    clip: MotionClip?,
    burstFrames: List<Uri>,
    currentCoverMs: Long?,
    onSetCover: (Long) -> Unit,
    onSaveFrame: (Long) -> Unit,
    onDismiss: () -> Unit,
    framePainter: ((Int) -> Painter)? = null,
) {
    // DIALOG LOCAL EXCEPTION: the frame scrubber is page-local sub-state of the viewer, not a destination — it has no back-stack entry and dies with its page.
    val context = LocalContext.current
    val burst = item.kind == Kind.BURST && burstFrames.isNotEmpty()
    val videoUri = clip?.cacheFile?.let(Uri::fromFile) ?: ItemUris.contentUri(item)
    var durationMs by remember(item.id, clip) { mutableLongStateOf(clip?.durationMs ?: 0L) }
    LaunchedEffect(item.id, clip, burst) {
        if (!burst && durationMs <= 0) {
            durationMs = videoUri?.let { FrameExtract.durationMs(context, it) } ?: 0L
        }
    }
    var selection by remember(item.id) {
        mutableFloatStateOf(
            if (burst) {
                clampCover(currentCoverMs?.toInt(), burstFrames.size).toFloat()
            } else {
                (currentCoverMs ?: 0L).coerceAtLeast(0L).toFloat()
            },
        )
    }
    LaunchedEffect(durationMs, burst) {
        if (!burst && durationMs > 0) selection = selection.coerceIn(0f, durationMs.toFloat())
    }
    var motionThumbs by remember(item.id) { mutableStateOf(emptyList<Bitmap>()) }
    LaunchedEffect(item.id, videoUri, durationMs, burst) {
        motionThumbs =
            if (burst || durationMs <= 0 || videoUri == null) {
                emptyList()
            } else {
                FrameExtract.thumbnails(context, videoUri, durationMs, THUMB_COUNT)
            }
    }

    val axisMax = if (burst) burstFrames.lastIndex.coerceAtLeast(0).toFloat() else durationMs.toFloat()
    val selectionValue = if (burst) selection.roundToInt().toLong() else selection.toLong()
    val selectedThumb =
        if (burst) {
            selection.roundToInt().coerceIn(0, burstFrames.lastIndex.coerceAtLeast(0))
        } else {
            thumbIndex(selection.toLong(), durationMs, motionThumbs.size)
        }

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
                        text = stringResource(R.string.scrubber_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        IconClose()
                    }
                }
                if (burst) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().height(72.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(burstFrames) { index, frame ->
                            Thumbnail(
                                selected = index == selectedThumb,
                                onClick = { selection = index.toFloat() },
                            ) {
                                if (framePainter != null) {
                                    Image(
                                        painter = remember(index, framePainter) { framePainter(index) },
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                    )
                                } else {
                                    AsyncImage(
                                        model = frame,
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().height(72.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(motionThumbs) { index, bitmap ->
                            Thumbnail(
                                selected = index == selectedThumb,
                                onClick = {
                                    selection = thumbTime(index, durationMs, motionThumbs.size)
                                },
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
                Spacer(Modifier.height(8.dp))
                if (burst) {
                    if (burstFrames.size > 1) {
                        Slider(
                            value = selection,
                            onValueChange = { selection = it.roundToInt().toFloat() },
                            valueRange = 0f..axisMax,
                            steps = (burstFrames.size - 2).coerceAtLeast(0),
                        )
                    }
                    Text(
                        text =
                            stringResource(
                                R.string.scrubber_frame_of,
                                selectedThumb + 1,
                                burstFrames.size,
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else if (durationMs > 0) {
                    Slider(
                        value = selection.coerceIn(0f, axisMax),
                        onValueChange = { selection = it },
                        valueRange = 0f..axisMax,
                    )
                    Text(
                        text =
                            stringResource(
                                R.string.scrubber_time_of,
                                formatMs(selectionValue),
                                formatMs(durationMs),
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onSaveFrame(selectionValue) }) {
                        Text(stringResource(R.string.scrubber_save_frame))
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { onSetCover(selectionValue) }) {
                        Text(stringResource(R.string.scrubber_set_cover))
                    }
                }
            }
        }
    }
}

@Composable
private fun Thumbnail(
    selected: Boolean,
    onClick: () -> Unit,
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
            .clickable(onClick = onClick),
    ) {
        content()
    }
}

private fun thumbIndex(
    selectionMs: Long,
    durationMs: Long,
    count: Int,
): Int {
    if (count <= 0 || durationMs <= 0) return 0
    return ((selectionMs.toFloat() / durationMs) * (count - 1)).roundToInt().coerceIn(0, count - 1)
}

private fun thumbTime(
    index: Int,
    durationMs: Long,
    count: Int,
): Float {
    if (count <= 1 || durationMs <= 0) return 0f
    return (durationMs.toFloat() * index / (count - 1))
}

private fun formatMs(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}

private const val THUMB_COUNT = 16
