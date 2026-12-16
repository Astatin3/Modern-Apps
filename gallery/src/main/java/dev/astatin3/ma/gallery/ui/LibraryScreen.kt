package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.SegmentedButton
import com.vayunmathur.library.ui.SegmentedButtonDefaults
import com.vayunmathur.library.ui.SingleChoiceSegmentedButtonRow
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Grouping
import dev.astatin3.ma.gallery.domain.sections

/**
 * The library timeline: a three-column grid grouped by day, month, or year.
 *
 * The timeline reads oldest first, so the newest item is the last cell at the
 * bottom right, and the grid opens scrolled to it; changing the grouping
 * re-positions the grid at the newest item again.
 *
 * [zoneOffsetSeconds] and [todayMs] are inputs rather than clock reads so a
 * preview renders the same headings as the running app. The grid's own loading
 * indication belongs to the hosting scaffold's refresh box, not this screen.
 */
@Composable
fun LibraryScreen(
    libraryItems: List<GalleryItem>,
    grouping: Grouping,
    onGroupingChange: (Grouping) -> Unit,
    onOpenItem: (String) -> Unit,
    todayMs: Long,
    zoneOffsetSeconds: Int,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { item, tile ->
        MediaThumbnail(item, tile)
    },
) {
    if (libraryItems.isEmpty()) {
        if (isRefreshing) {
            Box(modifier.fillMaxSize())
        } else {
            EmptyState(
                title = stringResource(R.string.empty_library_title),
                message = stringResource(R.string.empty_library_message),
                modifier = modifier,
            )
        }
        return
    }
    val grouped =
        remember(libraryItems, grouping, zoneOffsetSeconds) {
            sections(libraryItems, grouping, zoneOffsetSeconds)
        }
    val gridState = rememberLazyGridState()
    // The newest item is the last cell: open there instead of at the top. The
    // control row (index 0) plus one header per section precede the cells.
    // Snapshots arrive in waves while the scan finishes, so every growth of
    // the timeline re-pins the grid to the end until the user drags it.
    val cellCount = 1 + grouped.size + grouped.sumOf { it.items.size }
    val newestId =
        grouped
            .lastOrNull()
            ?.items
            ?.lastOrNull()
            ?.id
    val dragged by gridState.interactionSource.collectIsDraggedAsState()
    var userScrolled by remember(grouping) { mutableStateOf(false) }
    LaunchedEffect(dragged) {
        if (dragged) userScrolled = true
    }
    LaunchedEffect(newestId, cellCount, grouping) {
        if (!userScrolled && cellCount > 1) {
            gridState.scrollToItem(cellCount - 1)
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = modifier,
        contentPadding = PaddingValues(1.5.dp),
        horizontalArrangement = Arrangement.spacedBy(1.5.dp),
        verticalArrangement = Arrangement.spacedBy(1.5.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "grouping") {
            GroupingControl(grouping, onGroupingChange)
        }
        grouped.forEach { section ->
            item(span = { GridItemSpan(maxLineSpan) }, key = "section-${section.key}") {
                LibrarySectionHeader(
                    sectionKey = section.key,
                    grouping = grouping,
                    todayMs = todayMs,
                    zoneOffsetSeconds = zoneOffsetSeconds,
                )
            }
            items(section.items, key = { it.id }) { item ->
                MediaGridCell(
                    item = item,
                    onClick = { onOpenItem(item.id) },
                    thumbnail = thumbnail,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupingControl(
    grouping: Grouping,
    onGroupingChange: (Grouping) -> Unit,
) {
    val options = Grouping.entries
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = grouping == option,
                onClick = { if (grouping != option) onGroupingChange(option) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = { Text(stringResource(labelOf(option))) },
            )
        }
    }
}

private fun labelOf(grouping: Grouping): Int =
    when (grouping) {
        Grouping.ALL -> R.string.grouping_all
        Grouping.MONTHS -> R.string.grouping_months
        Grouping.YEARS -> R.string.grouping_years
    }
