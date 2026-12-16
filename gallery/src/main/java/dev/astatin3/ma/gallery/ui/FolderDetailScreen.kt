package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Grouping
import dev.astatin3.ma.gallery.domain.sections

/**
 * One folder's items, grouped by day.
 *
 * Used for both discovered folders and manual user folders; only the latter
 * pass [onAddPhotos] and [onRemoveItem], which add the top-bar picker action
 * and the long-press removal path respectively.
 */
@Composable
fun FolderDetailScreen(
    title: String,
    folderItems: List<GalleryItem>,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    todayMs: Long,
    zoneOffsetSeconds: Int,
    modifier: Modifier = Modifier,
    onAddPhotos: (() -> Unit)? = null,
    onRemoveItem: ((String) -> Unit)? = null,
    isRefreshing: Boolean = false,
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { item, tile ->
        MediaThumbnail(item, tile)
    },
) {
    val grouped =
        remember(folderItems, zoneOffsetSeconds) {
            sections(folderItems, Grouping.ALL, zoneOffsetSeconds)
        }
    AppScaffold(
        title = title,
        modifier = modifier,
        onNavigateBack = onBack,
        isRefreshing = isRefreshing,
        actions = {
            if (onAddPhotos != null) {
                TextButton(onClick = onAddPhotos) {
                    Text(stringResource(R.string.add_photos))
                }
            }
        },
    ) { padding ->
        if (folderItems.isEmpty()) {
            if (isRefreshing) {
                Box(Modifier.padding(padding).fillMaxSize())
            } else {
                EmptyState(
                    title = stringResource(R.string.empty_library_title),
                    message = stringResource(R.string.empty_library_message),
                    modifier = Modifier.padding(padding),
                )
            }
            return@AppScaffold
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(1.5.dp),
            horizontalArrangement = Arrangement.spacedBy(1.5.dp),
            verticalArrangement = Arrangement.spacedBy(1.5.dp),
        ) {
            grouped.forEach { section ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "section-${section.key}") {
                    LibrarySectionHeader(
                        sectionKey = section.key,
                        grouping = Grouping.ALL,
                        todayMs = todayMs,
                        zoneOffsetSeconds = zoneOffsetSeconds,
                    )
                }
                items(section.items, key = { it.id }) { item ->
                    MediaGridCell(
                        item = item,
                        onClick = { onOpenItem(item.id) },
                        onLongClick = onRemoveItem?.let { remove -> { remove(item.id) } },
                        thumbnail = thumbnail,
                    )
                }
            }
        }
    }
}
