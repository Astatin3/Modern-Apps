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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.data.GallerySnapshot
import dev.astatin3.ma.gallery.data.SourceFolder
import dev.astatin3.ma.gallery.domain.GalleryItem
import com.vayunmathur.library.ui.R as UiR

/**
 * The folder tab: granted SAF source folders, then discovered filesystem
 * folders, then the user's own manually built folders. Filesystem rows open a
 * folder; user-folder rows open their membership and long-press for
 * rename/delete; source-folder rows carry a trailing remove action.
 */
@Composable
fun FoldersScreen(
    snapshot: GallerySnapshot,
    sourceFolders: List<SourceFolder>,
    onOpenFolder: (String) -> Unit,
    onOpenUserFolder: (String) -> Unit,
    onRenameUserFolder: (String) -> Unit,
    onDeleteUserFolder: (String) -> Unit,
    onRemoveSourceFolder: (String) -> Unit,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { item, tile ->
        MediaThumbnail(item, tile)
    },
) {
    if (snapshot.folders.isEmpty() && snapshot.userFolders.isEmpty() && sourceFolders.isEmpty()) {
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
    var pendingRemoval by remember { mutableStateOf<SourceFolder?>(null) }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
    ) {
        item(key = "source-folders") { SourceFoldersHeader() }
        if (sourceFolders.isEmpty()) {
            item(key = "source-folders-hint") { SourceFoldersHint() }
        } else {
            items(sourceFolders, key = { "source-${it.uri}" }) { source ->
                SourceFolderRow(name = source.name, onRemove = { pendingRemoval = source })
            }
        }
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
    pendingRemoval?.let { source ->
        ConfirmDialog(
            title = stringResource(R.string.dialog_remove_source_folder),
            message = stringResource(R.string.dialog_remove_source_folder_message, source.name),
            confirmLabel = stringResource(UiR.string.remove),
            dismissLabel = stringResource(UiR.string.cancel),
            onConfirm = { onRemoveSourceFolder(source.uri) },
            onDismiss = { pendingRemoval = null },
            destructive = true,
        )
    }
}

@Composable
private fun SourceFoldersHeader() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconFolder(tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = stringResource(R.string.source_folders),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SourceFoldersHint() {
    Text(
        text = stringResource(R.string.source_folders_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun SourceFolderRow(
    name: String,
    onRemove: () -> Unit,
) {
    val removeLabel = stringResource(UiR.string.remove)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconFolder(tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onRemove,
            modifier = Modifier.semantics { contentDescription = removeLabel },
        ) {
            IconDelete(tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
