package dev.astatin3.ma.music.ui

import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedText
import dev.astatin3.ma.music.R
import dev.astatin3.ma.music.Route
import dev.astatin3.ma.music.data.Album
import dev.astatin3.ma.music.platform.MusicViewModel
import dev.astatin3.ma.music.ui.components.ShufflePlayFab

@Composable
fun AlbumsTabContent(backStack: NavBackStack<Route>, musicViewModel: MusicViewModel) {
    val albums by musicViewModel.albums.collectAsState()
    val loaded by musicViewModel.loaded.collectAsState()
    AlbumsContent(
        backStack = backStack,
        albums = albums,
        loaded = loaded,
        artistLabel = { album ->
            Text(album.artistString(musicViewModel), modifier = Modifier.sharedText("music-album-artist-${album.id}"))
        },
        fab = { ShufflePlayFab(musicViewModel) },
    )
}
