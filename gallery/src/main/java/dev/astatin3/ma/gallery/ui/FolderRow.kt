package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.GalleryItem
import com.vayunmathur.library.ui.R as UiR

/**
 * One row in the folder list: a 2x2 cover mosaic, the folder name and item
 * count, and a chevron.
 *
 * A user folder also gets a long-press menu with Rename and Delete; filesystem
 * folders are read-only, so [onRename] and [onDelete] stay null for them.
 */
@Composable
fun FolderRow(
    name: String,
    count: Int,
    covers: List<GalleryItem>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { item, tile ->
        MediaThumbnail(item, tile)
    },
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val hasMenu = onRename != null || onDelete != null
    val onLongClick =
        if (hasMenu) {
            { menuExpanded = true }
        } else {
            null
        }
    Box {
        Row(
            modifier =
                modifier
                    .fillMaxWidth()
                    .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FolderCover(covers, thumbnail)
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = pluralStringResource(R.plurals.folder_item_count, count, count),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconChevronRight()
        }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            onRename?.let { rename ->
                DropdownMenuItem(
                    text = { Text(stringResource(UiR.string.rename)) },
                    onClick = {
                        menuExpanded = false
                        rename()
                    },
                )
            }
            onDelete?.let { delete ->
                DropdownMenuItem(
                    text = { Text(stringResource(UiR.string.delete)) },
                    onClick = {
                        menuExpanded = false
                        delete()
                    },
                )
            }
        }
    }
}

@Composable
private fun FolderCover(
    covers: List<GalleryItem>,
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit,
) {
    Box(
        Modifier
            .size(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (covers.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                IconFolder(tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f)) {
                    Cover(covers.getOrNull(0), Modifier.weight(1f), thumbnail)
                    Cover(covers.getOrNull(1), Modifier.weight(1f), thumbnail)
                }
                Spacer(Modifier.width(1.dp))
                Column(Modifier.weight(1f)) {
                    Cover(covers.getOrNull(2), Modifier.weight(1f), thumbnail)
                    Cover(covers.getOrNull(3), Modifier.weight(1f), thumbnail)
                }
            }
        }
    }
}

@Composable
private fun Cover(
    item: GalleryItem?,
    modifier: Modifier,
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit,
) {
    if (item == null) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    } else {
        Box(modifier) { thumbnail(item, Modifier.fillMaxSize()) }
    }
}
