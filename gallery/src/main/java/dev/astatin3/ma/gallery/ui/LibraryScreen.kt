package dev.astatin3.ma.gallery.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.EmptyState
import dev.astatin3.ma.gallery.R

/** Library tab placeholder until the media index lands. */
@Composable
fun LibraryScreen(modifier: Modifier = Modifier) {
    EmptyState(
        title = stringResource(R.string.empty_library_title),
        message = stringResource(R.string.empty_library_message),
        modifier = modifier,
    )
}
