package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * The gallery's three-column media grid, filled right-to-left: the first cell of
 * a row sits at the right and the next one to its left, so a section's
 * oldest-first order reads right-to-left and its newest item is bottom-left.
 *
 * Only the grid's own placement runs right-to-left; every item keeps its content
 * left-to-right through [LtrContent], so cells, pills, checkboxes and headers
 * are not mirrored.
 */
@Composable
internal fun RtlMediaGrid(
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    content: LazyGridScope.() -> Unit,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = state,
            modifier = modifier,
            contentPadding = PaddingValues(1.5.dp),
            horizontalArrangement = Arrangement.spacedBy(1.5.dp),
            verticalArrangement = Arrangement.spacedBy(1.5.dp),
            content = content,
        )
    }
}

/** Keeps an item's own content left-to-right inside the right-to-left grid. */
@Composable
internal fun LtrContent(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        content()
    }
}
