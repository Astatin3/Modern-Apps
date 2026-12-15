package dev.astatin3.ma.gallery.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.image.ImageRequest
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
 *
 * A video's URI is not an image: asking the image decoder for it made the loader
 * read the whole file into memory (a 1.07 GB take OOM'd the app, #0023) and left
 * the tile blank. Videos ask for a frame instead, at the item's picked cover.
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

/** The tile's model, or null while a burst resolves or when nothing resolves. */
@Composable
private fun rememberThumbnailModel(item: GalleryItem): Any? {
    if (item.kind != Kind.BURST) {
        val context = LocalContext.current
        val uri = remember(item) { ItemUris.contentUri(item) } ?: return null
        val isVideo = item.kind == Kind.VIDEO || item.kind == Kind.MOTION
        return remember(context, uri, isVideo, item.coverMs) {
            if (isVideo) {
                ImageRequest
                    .Builder(context)
                    .data(uri)
                    .videoFrameMillis(item.coverMs ?: FIRST_FRAME_MILLIS)
                    .build()
            } else {
                uri
            }
        }
    }
    val context = LocalContext.current
    val frame by produceState<Uri?>(initialValue = null, item) {
        val cover = BurstFrames.coverIndex(item.coverMs?.toInt(), null, item.frameCount ?: 0)
        value = BurstFrames.frames(context, item).getOrNull(cover)
    }
    return frame
}

/**
 * The still of a video-like item (a motion clip, or a video in the editor): its
 * own frame at the picked cover time, asked for through `videoFrameMillis` so
 * the loader decodes one frame instead of reading the whole take.
 */
@Composable
internal fun rememberStillFrameModel(item: GalleryItem): Any? {
    val context = LocalContext.current
    val uri = remember(item) { ItemUris.contentUri(item) } ?: return null
    return remember(context, uri, item.coverMs) {
        ImageRequest
            .Builder(context)
            .data(uri)
            .videoFrameMillis(item.coverMs ?: FIRST_FRAME_MILLIS)
            .build()
    }
}

/** Contact sheet frame for a video that never had a cover picked. */
private const val FIRST_FRAME_MILLIS = 0L
