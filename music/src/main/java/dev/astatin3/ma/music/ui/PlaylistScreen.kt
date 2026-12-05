package dev.astatin3.ma.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.net.toUri
import com.vayunmathur.library.util.NavBackStack
import dev.astatin3.ma.music.Route
import dev.astatin3.ma.music.platform.MusicViewModel
import dev.astatin3.ma.music.platform.playlistSongsInOrder
import dev.astatin3.ma.music.ui.components.NewPlaylistFab
import dev.astatin3.ma.music.ui.components.ShufflePlayFab

@Composable
fun PlaylistsTabContent(backStack: NavBackStack<Route>, musicViewModel: MusicViewModel) {
    val playlists by musicViewModel.playlists.collectAsState()
    val loaded by musicViewModel.loaded.collectAsState()
    val allMusic by musicViewModel.music.collectAsState()
    PlaylistsContent(
        backStack = backStack,
        playlists = playlists,
        loaded = loaded,
        emptyAction = { NewPlaylistFab(backStack) },
        artUris = { playlist ->
            val songIds by musicViewModel.matchedMusicForPlaylist(playlist.id)
            playlistSongsInOrder(allMusic, songIds).map { it.uri.toUri() }
        },
        fab = {
            NewPlaylistFab(backStack)
            ShufflePlayFab(musicViewModel)
        },
    )
}
