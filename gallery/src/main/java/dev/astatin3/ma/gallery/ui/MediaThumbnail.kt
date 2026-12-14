package dev.astatin3.ma.gallery.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.image.compose.AsyncImage
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.platform.BurstFrames
import dev.astatin3.ma.gallery.platform.ItemUris

/**
 * Paints one item's cover from its resolved content URI.
 *
 * A screen takes this as a slot so a `@Preview` can substitute a deterministic
 * placeholder: Layoutlib has neither MediaStore nor the app's image loader, and a
 * raw `content://` model renders as a blank tile there.
 *
 * MediaStore rows carry a bare row id, so the model goes through [ItemUris]. A
 * burst has no single file of its own, so its cover frame is resolved from
 * [BurstFrames] off the main thread.
 */
@Composable
fun MediaThumbnail(
    item: GalleryItem,
    modifier: Modifier = Modifier,
) {
    val model = rememberThumbnailModel(item)
    if (model != null) {
        AsyncImage(
            model = model,
            contentDescription = item.name,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    }
}

/** The tile's URI, or null while a burst resolves or when nothing resolves. */
@Composable
private fun rememberThumbnailModel(item: GalleryItem): Uri? {
    if (item.kind != Kind.BURST) return remember(item) { ItemUris.contentUri(item) }
    val context = LocalContext.current
    val frame by produceState<Uri?>(initialValue = null, item) {
        val cover = BurstFrames.coverIndex(item.coverMs?.toInt(), null, item.frameCount ?: 0)
        value = BurstFrames.frames(context, item).getOrNull(cover)
    }
    return frame
}
