package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Checkbox
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind

private val pillShape = RoundedCornerShape(4.dp)

/**
 * One square cell in a library grid.
 *
 * The cover is a slot because previews cannot decode document ids; the default
 * reads the real item through [MediaThumbnail]. Videos carry a duration pill,
 * motion photos a LIVE pill, and a non-null [selected] turns the cell into a
 * checkbox tile for the item picker.
 */
@Composable
fun MediaGridCell(
    item: GalleryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { galleryItem, tile ->
        MediaThumbnail(galleryItem, tile)
    },
) {
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(6.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        thumbnail(item, Modifier.fillMaxSize())
        if (item.kind == Kind.MOTION) {
            Pill(text = "LIVE", modifier = Modifier.align(Alignment.BottomStart).padding(4.dp))
        }
        if (item.kind == Kind.VIDEO && item.durationMs != null) {
            Pill(
                text = formatDuration(item.durationMs),
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
            )
        }
        if (selected != null) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
            )
        }
    }
}

@Composable
private fun Pill(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .clip(pillShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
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

/** `m:ss` for a video tile; sub-second clips still read `0:00`. */
private fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000).coerceAtLeast(0)
    val seconds = totalSeconds % 60
    val minutes = totalSeconds / 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
