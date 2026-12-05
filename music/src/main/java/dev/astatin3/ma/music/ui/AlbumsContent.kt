package dev.astatin3.ma.music.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ListPage
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import dev.astatin3.ma.music.R
import dev.astatin3.ma.music.Route
import dev.astatin3.ma.music.data.Album
import dev.astatin3.ma.music.platform.AlbumArt

/** Stateless albums tab: fixed [albums] plus an [artistLabel] per album. */
@Composable
fun AlbumsContent(
    backStack: NavBackStack<Route>,
    albums: List<Album>,
    loaded: Boolean,
    artistLabel: @Composable (Album) -> Unit,
    fab: (@Composable () -> Unit)? = null,
) {
    if (albums.isEmpty() && loaded) {
        EmptyState(title = stringResource(R.string.empty_albums_title), message = stringResource(R.string.empty_albums_message))
        return
    }
    ListPage<Album, Route, Route.Song>(backStack, albums, stringResource(R.string.app_name), {
        Text(it.name, modifier = Modifier.sharedText("music-album-title-${it.id}"))
    }, {
        artistLabel(it)
    }, {
        Route.AlbumDetail(it)
    }, leadingContent = { album ->
        AlbumArt(album.uri.toUri(), Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).sharedContainer("music-album-art-${album.id}"))
    }, searchEnabled = true, fab = fab, searchString = { it.name }, isRefreshing = !loaded,
    // getAlbums already returns them sorted by name.
    )
}
