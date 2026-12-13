package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconPhotoLibrary
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.BottomNavBarItem
import dev.astatin3.ma.gallery.R

/** The three tabs of the gallery shell. Internal state, not navigation destinations. */
private enum class GalleryTab { LIBRARY, FOLDERS, SEARCH }

/**
 * The gallery shell: one scaffold whose title, search field and content follow the
 * selected tab, with the tab bar in the scaffold's bottom slot.
 */
@Composable
fun GalleryTabsScreen() {
    var selectedTab by rememberSaveable { mutableStateOf(GalleryTab.LIBRARY) }
    var query by rememberSaveable { mutableStateOf("") }

    AppScaffold(
        title =
            when (selectedTab) {
                GalleryTab.LIBRARY -> stringResource(R.string.tab_library)
                GalleryTab.FOLDERS -> stringResource(R.string.tab_folders)
                GalleryTab.SEARCH -> stringResource(R.string.tab_search)
            },
        search =
            if (selectedTab == GalleryTab.SEARCH) {
                ScaffoldSearch(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(R.string.tab_search),
                )
            } else {
                null
            },
        bottomBar = {
            BottomNavBar {
                BottomNavBarItem(
                    selected = selectedTab == GalleryTab.LIBRARY,
                    onClick = { selectedTab = GalleryTab.LIBRARY },
                    icon = { IconPhotoLibrary() },
                    label = stringResource(R.string.tab_library),
                )
                BottomNavBarItem(
                    selected = selectedTab == GalleryTab.FOLDERS,
                    onClick = { selectedTab = GalleryTab.FOLDERS },
                    icon = { IconFolder() },
                    label = stringResource(R.string.tab_folders),
                )
                BottomNavBarItem(
                    selected = selectedTab == GalleryTab.SEARCH,
                    onClick = { selectedTab = GalleryTab.SEARCH },
                    icon = { IconSearch() },
                    label = stringResource(R.string.tab_search),
                )
            }
        },
    ) { padding ->
        when (selectedTab) {
            GalleryTab.LIBRARY -> LibraryScreen(Modifier.padding(padding))
            GalleryTab.FOLDERS -> FoldersScreen(Modifier.padding(padding))
            GalleryTab.SEARCH -> SearchScreen(query = query, modifier = Modifier.padding(padding))
        }
    }
}
