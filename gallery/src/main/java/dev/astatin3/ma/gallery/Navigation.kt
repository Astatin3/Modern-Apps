package dev.astatin3.ma.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.rememberNavBackStack
import dev.astatin3.ma.gallery.data.GalleryPrefs
import dev.astatin3.ma.gallery.data.GalleryRepository
import dev.astatin3.ma.gallery.data.GallerySnapshot
import dev.astatin3.ma.gallery.data.RootsRepository
import dev.astatin3.ma.gallery.domain.Grouping
import dev.astatin3.ma.gallery.ui.FolderDetailScreen
import dev.astatin3.ma.gallery.ui.GalleryTabsScreen
import dev.astatin3.ma.gallery.ui.PickItemsScreen
import dev.astatin3.ma.gallery.ui.dialogs.CreateFolderDialog
import dev.astatin3.ma.gallery.ui.dialogs.DeleteFolderDialog
import dev.astatin3.ma.gallery.ui.dialogs.RemoveItemDialog
import dev.astatin3.ma.gallery.ui.dialogs.RenameFolderDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val EMPTY_SNAPSHOT = GallerySnapshot(folders = emptyList(), items = emptyList())

/** Everything the gallery entries need besides their own route arguments. */
private class GalleryNav(
    val snapshot: GallerySnapshot,
    val grouping: Grouping,
    val todayMs: Long,
    val zoneOffsetSeconds: Int,
    val isRefreshing: Boolean,
    val prefs: GalleryPrefs,
    val repository: GalleryRepository,
    val roots: RootsRepository,
    val scope: CoroutineScope,
    val backStack: NavBackStack<Route>,
)

@Composable
fun Navigation() {
    val context = LocalContext.current.applicationContext
    val prefs = remember { GalleryPrefs.get(context) }
    val repository = remember { GalleryRepository.get(context) }
    val roots = remember { RootsRepository(context, prefs, repository) }
    val scope = rememberCoroutineScope()

    val snapshot by roots.snapshots.collectAsState(initial = null)
    val grouping by prefs.grouping.collectAsState(initial = Grouping.ALL)
    val zone = remember { ZoneId.systemDefault() }
    val nav =
        GalleryNav(
            snapshot = snapshot ?: EMPTY_SNAPSHOT,
            grouping = grouping,
            todayMs =
                remember {
                    LocalDate
                        .now(zone)
                        .atStartOfDay(zone)
                        .toInstant()
                        .toEpochMilli()
                },
            zoneOffsetSeconds =
                remember {
                    Instant
                        .now()
                        .atZone(zone)
                        .offset.totalSeconds
                },
            isRefreshing = snapshot == null,
            prefs = prefs,
            repository = repository,
            roots = roots,
            scope = scope,
            backStack = rememberNavBackStack<Route>(Route.Gallery),
        )
    MainNavigation(nav.backStack) {
        shellEntry(nav)
        folderEntries(nav)
        dialogEntries(nav)
    }
}

private fun EntryProviderScope<Route>.shellEntry(nav: GalleryNav) {
    entry<Route.Gallery>(metadata = ListPage()) {
        GalleryTabsScreen(
            snapshot = nav.snapshot,
            grouping = nav.grouping,
            todayMs = nav.todayMs,
            zoneOffsetSeconds = nav.zoneOffsetSeconds,
            onGroupingChange = { nav.scope.launch { nav.prefs.setGrouping(it) } },
            onOpenItem = {},
            onOpenFolder = { nav.backStack.add(Route.FolderDetail(it)) },
            onOpenUserFolder = { nav.backStack.add(Route.UserFolderDetail(it)) },
            onCreateFolder = { nav.backStack.add(Route.CreateFolder) },
            onRenameUserFolder = { nav.backStack.add(Route.RenameFolder(it)) },
            onDeleteUserFolder = { nav.backStack.add(Route.DeleteFolder(it)) },
            isRefreshing = nav.isRefreshing,
        )
    }
}

private fun EntryProviderScope<Route>.folderEntries(nav: GalleryNav) {
    entry<Route.FolderDetail>(metadata = ListDetailPage()) { route ->
        FolderDetailScreen(
            title =
                nav.snapshot.folders
                    .firstOrNull { it.path == route.path }
                    ?.name
                    ?: route.path.substringAfterLast('/'),
            folderItems = nav.snapshot.items.filter { it.folderPath == route.path },
            onBack = { nav.backStack.pop() },
            onOpenItem = {},
            todayMs = nav.todayMs,
            zoneOffsetSeconds = nav.zoneOffsetSeconds,
        )
    }
    entry<Route.UserFolderDetail>(metadata = ListDetailPage()) { route ->
        val folder = nav.snapshot.userFolders.firstOrNull { it.id == route.id }
        val folderItems by remember(route.id) { nav.roots.userFolderItems(route.id) }
            .collectAsState(initial = null)
        FolderDetailScreen(
            title = folder?.name.orEmpty(),
            folderItems = folderItems.orEmpty(),
            onBack = { nav.backStack.pop() },
            onOpenItem = {},
            todayMs = nav.todayMs,
            zoneOffsetSeconds = nav.zoneOffsetSeconds,
            onAddPhotos = { nav.backStack.add(Route.PickItems(route.id)) },
            onRemoveItem = { nav.backStack.add(Route.RemoveItem(route.id, it)) },
            isRefreshing = folderItems == null,
        )
    }
    userFolderPickerEntry(nav)
}

private fun EntryProviderScope<Route>.userFolderPickerEntry(nav: GalleryNav) {
    entry<Route.PickItems>(metadata = ListDetailPage()) { route ->
        PickItemsScreen(
            pickerItems = nav.snapshot.items,
            onAdd = { ids ->
                nav.backStack.pop()
                nav.scope.launch { nav.repository.addToFolder(route.folderId, ids) }
            },
            onBack = { nav.backStack.pop() },
        )
    }
}

private fun EntryProviderScope<Route>.dialogEntries(nav: GalleryNav) {
    entry<Route.CreateFolder>(metadata = DialogPage()) {
        CreateFolderDialog(
            onCreate = { name -> nav.scope.launch { nav.repository.createFolder(name) } },
            onDismiss = { nav.backStack.pop() },
        )
    }
    entry<Route.RenameFolder>(metadata = DialogPage()) { route ->
        RenameFolderDialog(
            initialName =
                nav.snapshot.userFolders
                    .firstOrNull { it.id == route.id }
                    ?.name
                    .orEmpty(),
            onRename = { name -> nav.scope.launch { nav.repository.renameFolder(route.id, name) } },
            onDismiss = { nav.backStack.pop() },
        )
    }
    entry<Route.DeleteFolder>(metadata = DialogPage()) { route ->
        DeleteFolderDialog(
            name =
                nav.snapshot.userFolders
                    .firstOrNull { it.id == route.id }
                    ?.name
                    .orEmpty(),
            onDelete = { nav.scope.launch { nav.repository.deleteFolder(route.id) } },
            onDismiss = { nav.backStack.pop() },
        )
    }
    entry<Route.RemoveItem>(metadata = DialogPage()) { route ->
        RemoveItemDialog(
            name =
                nav.snapshot.items
                    .firstOrNull { it.id == route.itemId }
                    ?.name
                    .orEmpty(),
            onRemove = {
                nav.scope.launch { nav.repository.removeFromFolder(route.folderId, route.itemId) }
            },
            onDismiss = { nav.backStack.pop() },
        )
    }
}
