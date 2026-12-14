package dev.astatin3.ma.gallery.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import com.vayunmathur.library.image.compose.AsyncImage
import dev.astatin3.ma.gallery.domain.GalleryItem

/**
 * Paints one item's cover from its real document id.
 *
 * A screen takes this as a slot so a `@Preview` can substitute a deterministic
 * placeholder: Layoutlib has neither MediaStore nor the app's image loader, and a
 * raw `content://` model renders as a blank tile there.
 */
@Composable
fun MediaThumbnail(
    item: GalleryItem,
    modifier: Modifier = Modifier,
) {
    AsyncImage(
        model = item.id,
        contentDescription = item.name,
        modifier = modifier,
        contentScale = ContentScale.Crop,
    )
}
