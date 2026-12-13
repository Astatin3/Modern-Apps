package dev.astatin3.ma.gallery.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.EmptyState
import dev.astatin3.ma.gallery.R

/** Folders tab placeholder until discovery lands. */
@Composable
fun FoldersScreen(modifier: Modifier = Modifier) {
    EmptyState(
        title = stringResource(R.string.empty_folders_title),
        message = stringResource(R.string.empty_folders_message),
        modifier = modifier,
    )
}
