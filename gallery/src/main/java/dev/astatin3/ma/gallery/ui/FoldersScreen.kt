package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.data.GallerySnapshot
import dev.astatin3.ma.gallery.domain.GalleryItem

/**
 * The folder tab: discovered filesystem folders followed by the user's own
 * manually built folders. Filesystem rows open a folder; user-folder rows open
 * their membership and long-press for rename/delete.
 */
@Composable
fun FoldersScreen(
    snapshot: GallerySnapshot,
    onOpenFolder: (String) -> Unit,
    onOpenUserFolder: (String) -> Unit,
    onRenameUserFolder: (String) -> Unit,
    onDeleteUserFolder: (String) -> Unit,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { item, tile ->
        MediaThumbnail(item, tile)
    },
) {
    if (snapshot.folders.isEmpty() && snapshot.userFolders.isEmpty()) {
        if (isRefreshing) {
            Box(modifier.fillMaxSize())
        } else {
            EmptyState(
                title = stringResource(R.string.empty_folders_title),
                message = stringResource(R.string.empty_folders_message),
                modifier = modifier,
            )
        }
        return
    }
    val byId = remember(snapshot.items) { snapshot.items.associateBy { it.id } }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
    ) {
        items(snapshot.folders, key = { "folder-${it.path}" }) { folder ->
            FolderRow(
                name = folder.name,
                count = folder.count,
                covers = folder.coverIds.mapNotNull(byId::get),
                onClick = { onOpenFolder(folder.path) },
                thumbnail = thumbnail,
            )
        }
        if (snapshot.userFolders.isNotEmpty()) {
            item(key = "my-folders") { MyFoldersHeader() }
            items(snapshot.userFolders, key = { "user-${it.id}" }) { folder ->
                FolderRow(
                    name = folder.name,
                    count = folder.count,
                    covers = folder.coverIds.mapNotNull(byId::get),
                    onClick = { onOpenUserFolder(folder.id) },
                    onRename = { onRenameUserFolder(folder.id) },
                    onDelete = { onDeleteUserFolder(folder.id) },
                    thumbnail = thumbnail,
                )
            }
        }
    }
}

@Composable
private fun MyFoldersHeader() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconFolder(tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = stringResource(R.string.my_folders),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
