package dev.astatin3.ma.gallery.ui

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.IconPlayCircle
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.ZoomState
import com.vayunmathur.library.ui.zoomGestures
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.platform.VideoClipPlayer

private val pillShape = RoundedCornerShape(4.dp)

/**
 * One full-screen viewer page: the still or video poster, zoom/pan, video
 * playback, and the kind pills.
 *
 * A video page paints its cover through an [ImageRequest] with
 * `videoFrameMillis` (never the video URI as an image) and lays a
 * [VideoClipPlayer] over it, so the poster stays visible until the first
 * decoded frame. Video pages give the whole surface to playback and seeking,
 * so pinch-zoom is disabled there; stills and motion photos keep zoom/pan.
 * A motion photo is painted as its still and labelled with the LIVE pill; its
 * clip never plays in the viewer.
 *
 * [painterOverride] is the preview-only seam: when non-null the still is
 * painted from the given [Painter] instead of the item's document, because
 * Layoutlib cannot decode MediaStore ids. Production callers pass null, so a
 * fake frame can never appear on device. Passing it also suppresses probing,
 * poster building and playback, keeping previews free of real IO.
 */
@Composable
internal fun ViewerPage(
    item: GalleryItem,
    stillModel: Any?,
    isMotion: Boolean,
    videoUri: Uri?,
    isSettledPage: Boolean,
    painterOverride: Painter? = null,
) {
    val context = LocalContext.current
    val isVideo = item.kind == Kind.VIDEO && videoUri != null && painterOverride == null
    val videoPoster =
        remember(videoUri, item.coverMs, painterOverride) {
            if (painterOverride != null) {
                null
            } else {
                videoUri?.let { uri ->
                    ImageRequest
                        .Builder(context)
                        .data(uri)
                        .videoFrameMillis(item.coverMs ?: FIRST_FRAME_MILLIS)
                        // Fullscreen poster: request the full frame (capped at the
                        // image library's max frame edge) instead of letting the
                        // layout constraints decide — a grid-sized decode or the
                        // camera's 640 px embedded poster would be upscaled softly.
                        .size(com.vayunmathur.library.image.Size.Original)
                        .build()
                }
            }
        }
    var videoIsPlaying by remember(videoUri) { mutableStateOf(false) }
    var videoControlsVisible by remember(videoUri) { mutableStateOf(true) }
    val zoom = remember(item.id) { mutableStateOf(ZoomState()) }
    val containerSize = remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { containerSize.value = it }
                .then(
                    if (isVideo) {
                        Modifier
                    } else {
                        Modifier.zoomGestures(
                            zoom = zoom,
                            containerSize = { containerSize.value },
                            onZoomChange = { zoom.value = it },
                        )
                    },
                ).graphicsLayer {
                    val state = zoom.value
                    scaleX = state.scale
                    scaleY = state.scale
                    translationX = state.offset.x
                    translationY = state.offset.y
                },
            contentAlignment = Alignment.Center,
        ) {
            if (painterOverride != null) {
                Image(
                    painter = painterOverride,
                    contentDescription = item.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            } else {
                AsyncImage(
                    model = if (isVideo) videoPoster else stillModel,
                    contentDescription = item.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }
        }
        if (isVideo) {
            VideoClipPlayer(
                uri = videoUri,
                isSettledPage = isSettledPage,
                modifier = Modifier.fillMaxSize(),
                onPlayingChange = { videoIsPlaying = it },
                onControlsVisibleChange = { videoControlsVisible = it },
            )
        }
        if (isMotion) {
            LivePill(Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 60.dp))
        }
        // The seek bar already shows the total while the controls are up, so
        // the pill is only painted during playback with the controls hidden.
        if (isVideo && videoIsPlaying && !videoControlsVisible && item.durationMs != null) {
            DurationPill(
                text = formatDuration(item.durationMs),
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 60.dp),
            )
        }
    }
}

/** Contact sheet frame for a video that never had a cover picked. */
private const val FIRST_FRAME_MILLIS = 0L

@Composable
private fun LivePill(modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(pillShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconPlayCircle(modifier = Modifier.size(12.dp), tint = Color.White)
        Text(
            text = stringResource(R.string.viewer_live),
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun DurationPill(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .clip(pillShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** `m:ss` for a video; sub-second clips still read `0:00`. */
private fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000).coerceAtLeast(0)
    val seconds = totalSeconds % 60
    val minutes = totalSeconds / 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
