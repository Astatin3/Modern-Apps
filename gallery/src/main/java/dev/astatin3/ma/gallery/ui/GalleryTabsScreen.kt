package dev.astatin3.ma.gallery.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconFolder
import com.vayunmathur.library.ui.IconFolderOpen
import com.vayunmathur.library.ui.IconPhotoLibrary
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.util.BottomNavBar
import com.vayunmathur.library.util.BottomNavBarItem
import dev.astatin3.ma.gallery.R
import dev.astatin3.ma.gallery.data.GallerySnapshot
import dev.astatin3.ma.gallery.data.SourceFolder
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Grouping

/** The three tabs of the gallery shell. Internal state, not navigation destinations. */
enum class GalleryTab { LIBRARY, FOLDERS, SEARCH }

/**
 * The gallery shell: one scaffold whose title, search field, content and FAB
 * follow the selected tab, with the tab bar in the scaffold's bottom slot.
 *
 * The tabs themselves are stateless views over [snapshot]; navigation to a
 * folder, picker, or dialog leaves the shell and is owned by the caller.
 * [initialTab] and [initialQuery] exist so previews can open any tab.
 */
@Composable
fun GalleryTabsScreen(
    snapshot: GallerySnapshot,
    grouping: Grouping,
    todayMs: Long,
    zoneOffsetSeconds: Int,
    onGroupingChange: (Grouping) -> Unit,
    onOpenItem: (String) -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenUserFolder: (String) -> Unit,
    onCreateFolder: () -> Unit,
    onRenameUserFolder: (String) -> Unit,
    onDeleteUserFolder: (String) -> Unit,
    sourceFolders: List<SourceFolder>,
    onAddSourceFolder: () -> Unit,
    onRemoveSourceFolder: (String) -> Unit,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    initialTab: GalleryTab = GalleryTab.LIBRARY,
    initialQuery: String = "",
    thumbnail: @Composable (GalleryItem, Modifier) -> Unit = { item, tile ->
        MediaThumbnail(item, tile)
    },
) {
    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
    var query by rememberSaveable { mutableStateOf(initialQuery) }

    AppScaffold(
        title =
            when (selectedTab) {
                GalleryTab.LIBRARY -> stringResource(R.string.tab_library)
                GalleryTab.FOLDERS -> stringResource(R.string.tab_folders)
                GalleryTab.SEARCH -> stringResource(R.string.tab_search)
            },
        modifier = modifier,
        isRefreshing = isRefreshing,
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
        floatingActionButton = {
            if (selectedTab == GalleryTab.FOLDERS) {
                FloatingActionButton(onClick = onCreateFolder) {
                    IconAdd()
                }
            }
        },
        actions = {
            if (selectedTab == GalleryTab.FOLDERS) {
                val addSourceFolder = stringResource(R.string.add_source_folder)
                IconButton(
                    onClick = onAddSourceFolder,
                    modifier = Modifier.semantics { contentDescription = addSourceFolder },
                ) {
                    IconFolderOpen()
                }
            }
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
            GalleryTab.LIBRARY ->
                LibraryScreen(
                    libraryItems = snapshot.items,
                    grouping = grouping,
                    onGroupingChange = onGroupingChange,
                    onOpenItem = onOpenItem,
                    todayMs = todayMs,
                    zoneOffsetSeconds = zoneOffsetSeconds,
                    modifier = Modifier.padding(padding),
                    isRefreshing = isRefreshing,
                    thumbnail = thumbnail,
                )
            GalleryTab.FOLDERS ->
                FoldersScreen(
                    snapshot = snapshot,
                    sourceFolders = sourceFolders,
                    onOpenFolder = onOpenFolder,
                    onOpenUserFolder = onOpenUserFolder,
                    onRenameUserFolder = onRenameUserFolder,
                    onDeleteUserFolder = onDeleteUserFolder,
                    onRemoveSourceFolder = onRemoveSourceFolder,
                    modifier = Modifier.padding(padding),
                    isRefreshing = isRefreshing,
                    thumbnail = thumbnail,
                )
            GalleryTab.SEARCH ->
                SearchScreen(
                    query = query,
                    searchItems = snapshot.items,
                    onOpenItem = onOpenItem,
                    zoneOffsetSeconds = zoneOffsetSeconds,
                    modifier = Modifier.padding(padding),
                    isRefreshing = isRefreshing,
                    thumbnail = thumbnail,
                )
        }
    }
}
