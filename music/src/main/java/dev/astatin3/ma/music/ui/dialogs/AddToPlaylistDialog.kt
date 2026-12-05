package dev.astatin3.ma.music.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AddToListDialog
import dev.astatin3.ma.music.R
import dev.astatin3.ma.music.Route
import dev.astatin3.ma.music.data.Playlist
import dev.astatin3.ma.music.platform.MusicViewModel
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.NavBackStack

@Composable
fun AddToPlaylistDialog(backStack: NavBackStack<Route>, musicViewModel: MusicViewModel, musicId: Long) {
    val playlists by musicViewModel.playlists.collectAsState()

    AddToPlaylistDialogContent(
        playlists = playlists,
        onCreate = { name -> musicViewModel.createPlaylist(name.trim()) {} },
        onConfirm = { selected ->
            selected.forEach { musicViewModel.addMusicToPlaylist(it.id, musicId) {} }
            backStack.pop()
        },
        onDismiss = { backStack.pop() },
    )
}
