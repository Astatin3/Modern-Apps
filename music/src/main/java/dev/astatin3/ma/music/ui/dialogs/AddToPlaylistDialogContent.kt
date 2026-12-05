package dev.astatin3.ma.music.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AddToListDialog
import dev.astatin3.ma.music.R
import dev.astatin3.ma.music.data.Playlist
import com.vayunmathur.library.ui.R as UiR

/** Stateless add-to-playlist picker over fixed [playlists]. */
@Composable
fun AddToPlaylistDialogContent(
    playlists: List<Playlist>,
    onCreate: (String) -> Unit,
    onConfirm: (Set<Playlist>) -> Unit,
    onDismiss: () -> Unit,
) {
    AddToListDialog(
        title = stringResource(R.string.dialog_add_to_playlist),
        options = playlists,
        itemLabel = { it.name },
        confirmLabel = stringResource(UiR.string.ok),
        dismissLabel = stringResource(UiR.string.cancel),
        itemKey = { it.id },
        createLabel = stringResource(R.string.new_playlist),
        canCreate = { name -> name.isNotBlank() && playlists.none { it.name == name.trim() } },
        onCreate = onCreate,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
