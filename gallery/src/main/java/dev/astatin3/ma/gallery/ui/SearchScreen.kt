package dev.astatin3.ma.gallery.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.EmptyState
import dev.astatin3.ma.gallery.R

/**
 * Search tab results area. The query lives in [GalleryTabsScreen] because the scaffold's
 * search field renders in its top bar; this screen only reports the empty result set.
 */
@Composable
fun SearchScreen(
    query: String,
    modifier: Modifier = Modifier,
) {
    if (query.isBlank()) {
        EmptyState(
            title = stringResource(R.string.search_idle_title),
            message = stringResource(R.string.search_idle_message),
            modifier = modifier,
        )
    } else {
        EmptyState(
            title = stringResource(R.string.search_empty_title),
            message = stringResource(R.string.search_empty_message, query),
            modifier = modifier,
        )
    }
}
