package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.domain.GalleryItem
import com.vayunmathur.library.ui.R as UiR

/**
 * Checkbox grid over the whole library, used to add items to a manual folder.
 *
 * The selection is screen-local; [onAdd] receives the chosen ids and the route
 * entry persists the membership.
 */
@Composable
fun PickItemsScreen(
    pickerItems: List<GalleryItem>,
    onAdd: (List<String>) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialSelected: Set<String> = emptySet(),
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { item, tile ->
        MediaThumbnail(item, tile)
    },
) {
    var selected by remember { mutableStateOf(initialSelected) }
    AppScaffold(
        title = stringResource(R.string.add_photos),
        modifier = modifier,
        onNavigateBack = onBack,
        actions = {
            TextButton(
                onClick = { onAdd(selected.toList()) },
                enabled = selected.isNotEmpty(),
            ) {
                Text(stringResource(UiR.string.add))
            }
        },
    ) { padding ->
        if (pickerItems.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.empty_library_title),
                message = stringResource(R.string.empty_library_message),
                modifier = Modifier.padding(padding),
            )
            return@AppScaffold
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(1.5.dp),
            horizontalArrangement = Arrangement.spacedBy(1.5.dp),
            verticalArrangement = Arrangement.spacedBy(1.5.dp),
        ) {
            items(pickerItems, key = { it.id }) { item ->
                MediaGridCell(
                    item = item,
                    onClick = {
                        selected =
                            if (item.id in selected) selected - item.id else selected + item.id
                    },
                    selected = item.id in selected,
                    thumbnail = thumbnail,
                )
            }
        }
    }
}
