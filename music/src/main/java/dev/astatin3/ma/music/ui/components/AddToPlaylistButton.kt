package dev.astatin3.ma.music.ui.components

import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.util.NavBackStack
import dev.astatin3.ma.music.Route
import dev.astatin3.ma.music.data.Music

@Composable
fun AddToPlaylistButton(backStack: NavBackStack<Route>, music: Music) {
    IconButton(onClick = { backStack.add(Route.AddToPlaylistDialog(music.id)) }) {
        IconMoreVert()
    }
}
