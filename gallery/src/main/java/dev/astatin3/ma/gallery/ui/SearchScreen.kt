package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.EmptyState
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.GalleryItem
import java.time.Instant
import java.time.ZoneOffset

/**
 * Search results for [query] over item names, folder paths, and the local
 * `yyyy-MM-dd` date. A blank query shows the most recent items instead.
 */
@Composable
fun SearchScreen(
    query: String,
    searchItems: List<GalleryItem>,
    onOpenItem: (String) -> Unit,
    zoneOffsetSeconds: Int,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { item, tile ->
        MediaThumbnail(item, tile)
    },
) {
    val normalized = query.trim()
    val results =
        remember(normalized, searchItems, zoneOffsetSeconds) {
            if (normalized.isEmpty()) {
                searchItems.take(RECENT_LIMIT)
            } else {
                val zone = ZoneOffset.ofTotalSeconds(zoneOffsetSeconds)
                searchItems.filter { item ->
                    item.name.contains(normalized, ignoreCase = true) ||
                        item.folderPath.contains(normalized, ignoreCase = true) ||
                        dateOf(item, zone).contains(normalized, ignoreCase = true)
                }
            }
        }
    if (results.isEmpty()) {
        if (isRefreshing) {
            Box(modifier.fillMaxSize())
        } else if (normalized.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.empty_library_title),
                message = stringResource(R.string.empty_library_message),
                modifier = modifier,
            )
        } else {
            EmptyState(
                title = stringResource(R.string.search_empty_title),
                message = stringResource(R.string.search_empty_message, normalized),
                modifier = modifier,
            )
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(1.5.dp),
        horizontalArrangement = Arrangement.spacedBy(1.5.dp),
        verticalArrangement = Arrangement.spacedBy(1.5.dp),
    ) {
        items(results, key = { it.id }) { item ->
            MediaGridCell(
                item = item,
                onClick = { onOpenItem(item.id) },
                thumbnail = thumbnail,
            )
        }
    }
}

private fun dateOf(
    item: GalleryItem,
    zone: ZoneOffset,
): String =
    Instant
        .ofEpochMilli(item.dateTakenMs)
        .atOffset(zone)
        .toLocalDate()
        .toString()

private const val RECENT_LIMIT = 30
