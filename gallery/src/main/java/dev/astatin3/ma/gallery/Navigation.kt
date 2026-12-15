package dev.astatin3.ma.gallery

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.ui.Messenger
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.ListPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.rememberNavBackStack
import dev.astatin3.ma.gallery.data.GalleryPrefs
import dev.astatin3.ma.gallery.data.GalleryRepository
import dev.astatin3.ma.gallery.data.GallerySnapshot
import dev.astatin3.ma.gallery.data.ItemCoverEntity
import dev.astatin3.ma.gallery.data.RootsRepository
import dev.astatin3.ma.gallery.data.SidecarStore
import dev.astatin3.ma.gallery.data.SourceFolder
import dev.astatin3.ma.gallery.data.SourceGrants
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Grouping
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.coverSidecarName
import dev.astatin3.ma.gallery.intents.ViewMediaRequest
import dev.astatin3.ma.gallery.platform.ItemDeleter
import dev.astatin3.ma.gallery.ui.EditorScreen
import dev.astatin3.ma.gallery.ui.FolderDetailScreen
import dev.astatin3.ma.gallery.ui.GalleryTabsScreen
import dev.astatin3.ma.gallery.ui.MediaThumbnail
import dev.astatin3.ma.gallery.ui.PickItemsScreen
import dev.astatin3.ma.gallery.ui.VideoEditorScreen
import dev.astatin3.ma.gallery.ui.ViewerScreen
import dev.astatin3.ma.gallery.ui.dialogs.CreateFolderDialog
import dev.astatin3.ma.gallery.ui.dialogs.DeleteFolderDialog
import dev.astatin3.ma.gallery.ui.dialogs.DeleteItemDialog
import dev.astatin3.ma.gallery.ui.dialogs.ItemInfoDialog
import dev.astatin3.ma.gallery.ui.dialogs.RemoveItemDialog
import dev.astatin3.ma.gallery.ui.dialogs.RenameFolderDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val EMPTY_SNAPSHOT = GallerySnapshot(folders = emptyList(), items = emptyList())

/**
 * [ActivityResultContracts.OpenDocumentTree] with the persistable and prefix
 * grant flags the stock contract omits, so the returned tree survives a restart
 * and [SourceGrants.grant] can take the persisted permission.
 */
private class PersistableOpenDocumentTree : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(
        context: Context,
        input: Uri?,
    ): Intent =
        super.createIntent(context, input).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            )
        }
}

private fun toSourceFolders(
    context: Context,
    uris: Set<String>,
): List<SourceFolder> =
    uris.map { raw ->
        SourceFolder(uri = raw, name = SourceGrants.displayName(context, Uri.parse(raw)))
    }

/**
 * The library item id a validated VIEW request points at: MediaStore's `_id`
 * when the URI carries one, otherwise the URI's decoded last path segment
 * matched against the loaded snapshot's item names.
 */
private fun viewItemId(
    request: ViewMediaRequest?,
    snapshot: GallerySnapshot?,
): String? {
    if (request == null) return null
    request.mediaId?.let { return it }
    // Uri.getLastPathSegment() already percent-decodes the segment.
    val name = request.uri.lastPathSegment ?: return null
    return snapshot?.items?.firstOrNull { it.name == name }?.id
}

/**
 * Resolves a VIEW request against the loaded snapshot and owns the root stack.
 *
 * A VIEW launch makes the viewer the only entry, so Back returns to the
 * calling app. Name matches wait for the snapshot; an id that is absent from
 * the loaded snapshot falls back to the gallery shell.
 */
@Composable
private fun rememberViewBackStack(
    viewRequest: ViewMediaRequest?,
    snapshotState: State<GallerySnapshot?>,
): Pair<String?, NavBackStack<Route>> {
    val viewTargetId =
        remember(viewRequest, snapshotState.value) {
            viewItemId(viewRequest, snapshotState.value)
        }
    val startRoute =
        remember(viewTargetId, snapshotState.value) {
            val loaded = snapshotState.value
            if (viewTargetId != null && (loaded == null || loaded.items.any { it.id == viewTargetId })) {
                Route.Viewer("all", viewTargetId)
            } else {
                Route.Gallery
            }
        }
    val backStack = rememberNavBackStack<Route>(startRoute)
    LaunchedEffect(viewRequest, viewTargetId, snapshotState.value) {
        if (viewRequest == null) return@LaunchedEffect
        val loaded = snapshotState.value ?: return@LaunchedEffect
        val target =
            viewTargetId
                ?.takeIf { id -> loaded.items.any { it.id == id } }
                ?.let { id -> Route.Viewer("all", id) }
                ?: Route.Gallery
        if (backStack.backStack.singleOrNull() != target) backStack.reset(target)
    }
    return viewTargetId to backStack
}

/** Everything the gallery entries need besides their own route arguments. */
private class GalleryNav(
    private val snapshotState: State<GallerySnapshot?>,
    private val groupingState: State<Grouping>,
    private val autoSharpestState: State<Boolean>,
    private val favoritesState: State<Set<String>>,
    private val treeUrisState: State<Set<String>>,
    val viewTargetId: String?,
    val todayMs: Long,
    val zoneOffsetSeconds: Int,
    val prefs: GalleryPrefs,
    val repository: GalleryRepository,
    val roots: RootsRepository,
    val scope: CoroutineScope,
    val backStack: NavBackStack<Route>,
) {
    val snapshot: GallerySnapshot
        get() = snapshotState.value ?: EMPTY_SNAPSHOT

    val grouping: Grouping
        get() = groupingState.value

    val autoSharpestKeyFrame: Boolean
        get() = autoSharpestState.value

    val favorites: Set<String>
        get() = favoritesState.value

    val isRefreshing: Boolean
        get() = snapshotState.value == null

    val treeUris: Set<String>
        get() = treeUrisState.value
}

@Composable
fun Navigation(viewRequest: ViewMediaRequest? = null) {
    val context = LocalContext.current.applicationContext
    val prefs = remember { GalleryPrefs.get(context) }
    val repository = remember { GalleryRepository.get(context) }
    val roots = remember { RootsRepository(context, prefs, repository) }
    val scope = rememberCoroutineScope()

    val snapshotState = roots.snapshots.collectAsState(initial = null)
    val groupingState = prefs.grouping.collectAsState(initial = Grouping.ALL)
    val autoSharpestState = prefs.autoSharpestKeyFrame.collectAsState(initial = false)
    val favoritesState = prefs.favorites.collectAsState(initial = emptySet())
    val treeUrisState = prefs.treeUris.collectAsState(initial = emptySet<String>())
    val (viewTargetId, backStack) = rememberViewBackStack(viewRequest, snapshotState)
    val sidecar = remember { SidecarStore(context, prefs) }
    val messenger = rememberMessenger()
    val zone = remember { ZoneId.systemDefault() }
    val nav =
        GalleryNav(
            snapshotState = snapshotState,
            groupingState = groupingState,
            autoSharpestState = autoSharpestState,
            favoritesState = favoritesState,
            treeUrisState = treeUrisState,
            viewTargetId = viewTargetId,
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
            prefs = prefs,
            repository = repository,
            roots = roots,
            scope = scope,
            backStack = backStack,
        )
    val deleteLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val deleted = result.resultCode == Activity.RESULT_OK
            messenger.show(
                context.getString(if (deleted) R.string.deleted else R.string.delete_cancelled),
            )
            if (deleted) roots.refresh()
        }
    val actions = ViewerActions(context, nav, sidecar, messenger, deleteLauncher)
    MainNavigation(nav.backStack) {
        shellEntry(nav)
        folderEntries(nav)
        viewerEntries(nav, actions, messenger)
        dialogEntries(nav, actions)
    }
}

private fun EntryProviderScope<Route>.shellEntry(nav: GalleryNav) {
    entry<Route.Gallery>(metadata = ListPage()) {
        val context = LocalContext.current
        val sourceFolders = remember(nav.treeUris) { toSourceFolders(context, nav.treeUris) }
        val messenger = rememberMessenger()
        val addSource =
            rememberLauncherForActivityResult(PersistableOpenDocumentTree()) { uri ->
                if (uri != null) {
                    nav.scope.launch {
                        val granted = SourceGrants.grant(context, uri)
                        messenger.show(
                            context.getString(
                                if (granted) R.string.source_folder_added else R.string.source_folder_failed,
                            ),
                        )
                    }
                }
            }
        GalleryTabsScreen(
            snapshot = nav.snapshot,
            grouping = nav.grouping,
            todayMs = nav.todayMs,
            zoneOffsetSeconds = nav.zoneOffsetSeconds,
            onGroupingChange = { nav.scope.launch { nav.prefs.setGrouping(it) } },
            onOpenItem = { id -> nav.backStack.add(Route.Viewer("all", id)) },
            onOpenFolder = { nav.backStack.add(Route.FolderDetail(it)) },
            onOpenUserFolder = { nav.backStack.add(Route.UserFolderDetail(it)) },
            onCreateFolder = { nav.backStack.add(Route.CreateFolder) },
            onRenameUserFolder = { nav.backStack.add(Route.RenameFolder(it)) },
            onDeleteUserFolder = { nav.backStack.add(Route.DeleteFolder(it)) },
            sourceFolders = sourceFolders,
            onAddSourceFolder = { addSource.launch(null) },
            onRemoveSourceFolder = { uri ->
                nav.scope.launch {
                    SourceGrants.release(context, Uri.parse(uri))
                    messenger.show(context.getString(R.string.source_folder_removed))
                }
            },
            isRefreshing = nav.isRefreshing,
            thumbnail = { item, tile -> MediaThumbnail(item, tile) },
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
            onOpenItem = { id -> nav.backStack.add(Route.Viewer("folder:${route.path}", id)) },
            todayMs = nav.todayMs,
            zoneOffsetSeconds = nav.zoneOffsetSeconds,
            thumbnail = { item, tile -> MediaThumbnail(item, tile) },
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
            onOpenItem = { id -> nav.backStack.add(Route.Viewer("user:${route.id}", id)) },
            todayMs = nav.todayMs,
            zoneOffsetSeconds = nav.zoneOffsetSeconds,
            onAddPhotos = { nav.backStack.add(Route.PickItems(route.id)) },
            onRemoveItem = { nav.backStack.add(Route.RemoveItem(route.id, it)) },
            isRefreshing = folderItems == null,
            thumbnail = { item, tile -> MediaThumbnail(item, tile) },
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
            thumbnail = { item, tile -> MediaThumbnail(item, tile) },
        )
    }
}

private fun EntryProviderScope<Route>.viewerEntries(
    nav: GalleryNav,
    actions: ViewerActions,
    messenger: Messenger,
) {
    entry<Route.Viewer>(metadata = FullscreenPage()) { route ->
        val userFolderId =
            route.scope.removePrefix("user:").takeIf { route.scope.startsWith("user:") }
        val userItems =
            if (userFolderId == null) {
                null
            } else {
                val flow = remember(userFolderId) { nav.roots.userFolderItems(userFolderId) }
                flow.collectAsState(initial = null).value
            }
        val items =
            when {
                userFolderId != null -> userItems.orEmpty()
                route.scope.startsWith("folder:") ->
                    nav.snapshot.items.filter {
                        it.folderPath == route.scope.removePrefix("folder:")
                    }
                else -> nav.snapshot.items
            }
        val absentViewTarget =
            route.scope == "all" &&
                route.startId == nav.viewTargetId &&
                !nav.isRefreshing &&
                items.none { it.id == route.startId }
        // Navigation is already resetting the root to the gallery; rendering
        // the empty pager would pop it and leave NavDisplay an empty stack.
        if (absentViewTarget) return@entry
        val activity = LocalActivity.current
        ViewerScreen(
            items = items,
            startId = route.startId,
            favorites = nav.favorites,
            onBack = {
                if (nav.backStack.backStack.size > 1) {
                    nav.backStack.pop()
                } else {
                    // A VIEW launch makes the viewer the stack root, so leaving
                    // it leaves the app for whoever fired the intent.
                    activity?.finish()
                }
            },
            onToggleFavorite = { id, favorite ->
                nav.scope.launch { nav.prefs.setFavorite(id, favorite) }
            },
            onInfo = { nav.backStack.add(Route.ItemInfo(it)) },
            onDelete = { nav.backStack.add(Route.DeleteItem(it)) },
            onEdit = { id ->
                // The viewer offers Edit for every kind; a video goes to the
                // lossless rotate/trim editor, a photo to the still editor.
                val video =
                    nav.snapshot.items
                        .firstOrNull { it.id == id }
                        ?.kind == Kind.VIDEO
                nav.backStack.add(if (video) Route.VideoEditor(id) else Route.Editor(id))
            },
            onSetCover = actions::setCover,
            isReady =
                when {
                    route.scope == "all" -> !nav.isRefreshing
                    else -> userFolderId == null || userItems != null
                },
        )
    }
    entry<Route.Editor>(metadata = FullscreenPage()) { route ->
        val context = LocalContext.current
        val item = nav.snapshot.items.firstOrNull { it.id == route.itemId }
        if (item == null) {
            LaunchedEffect(route.itemId) { nav.backStack.pop() }
        } else {
            EditorScreen(
                item = item,
                autoSharpestKeyFrame = nav.autoSharpestKeyFrame,
                onAutoSharpestKeyFrameChange = { enabled ->
                    nav.scope.launch { nav.prefs.setAutoSharpestKeyFrame(enabled) }
                },
                onClose = { nav.backStack.pop() },
                onSaved = {
                    messenger.show(context.getString(R.string.editor_saved))
                    nav.roots.refresh()
                    nav.backStack.pop()
                },
            )
        }
    }
    entry<Route.VideoEditor>(metadata = FullscreenPage()) { route ->
        val context = LocalContext.current
        val item = nav.snapshot.items.firstOrNull { it.id == route.itemId }
        if (item == null) {
            LaunchedEffect(route.itemId) { nav.backStack.pop() }
        } else {
            VideoEditorScreen(
                item = item,
                onClose = { nav.backStack.pop() },
                onSaved = {
                    messenger.show(context.getString(R.string.editor_saved))
                    nav.roots.refresh()
                    nav.backStack.pop()
                },
            )
        }
    }
}

private fun EntryProviderScope<Route>.dialogEntries(
    nav: GalleryNav,
    actions: ViewerActions,
) {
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
    itemDialogEntries(nav, actions)
}

private fun EntryProviderScope<Route>.itemDialogEntries(
    nav: GalleryNav,
    actions: ViewerActions,
) {
    entry<Route.ItemInfo>(metadata = DialogPage()) { route ->
        val item = nav.snapshot.items.firstOrNull { it.id == route.id }
        if (item == null) {
            LaunchedEffect(route.id) { nav.backStack.pop() }
        } else {
            ItemInfoDialog(item = item, onDismiss = { nav.backStack.pop() })
        }
    }
    entry<Route.DeleteItem>(metadata = DialogPage()) { route ->
        val item = nav.snapshot.items.firstOrNull { it.id == route.id }
        if (item == null) {
            LaunchedEffect(route.id) { nav.backStack.pop() }
        } else {
            val viewerScope =
                (nav.backStack.backStack.lastOrNull { it is Route.Viewer } as? Route.Viewer)?.scope
            DeleteItemDialog(
                name = item.name,
                removeFromFolder = viewerScope?.startsWith("user:") == true,
                onDelete = { actions.delete(item) },
                onDismiss = { nav.backStack.pop() },
            )
        }
    }
}

/** Viewer actions that outlive the page: cover writes and confirmed deletion. */
private class ViewerActions(
    private val context: Context,
    private val nav: GalleryNav,
    private val sidecar: SidecarStore,
    private val messenger: Messenger,
    private val deleteLauncher: ActivityResultLauncher<IntentSenderRequest>,
) {
    /** Sidecar first so the choice travels with the file; DB fallback otherwise. */
    fun setCover(
        item: GalleryItem,
        value: Long,
    ) {
        nav.scope.launch {
            val sidecarName = coverSidecarName(item)
            val written = sidecarName != null && sidecar.writeCover(item, value)
            if (written) {
                nav.roots.refresh()
            } else {
                // A classic XMP still is never rewritten, a MediaStore burst
                // has no indexed sidecar, and without a writable SAF tree the
                // choice only lives in the app's index; the messenger names the
                // reason.
                nav.repository.setCover(
                    if (item.kind == Kind.BURST) {
                        ItemCoverEntity(documentId = item.id, coverMs = null, coverIndex = value.toInt())
                    } else {
                        ItemCoverEntity(documentId = item.id, coverMs = value, coverIndex = null)
                    },
                )
            }
            messenger.show(
                context.getString(
                    when {
                        written -> R.string.cover_updated
                        item.kind == Kind.STILL -> R.string.cover_local_only_classic
                        sidecarName == null -> R.string.cover_local_only_burst
                        else -> R.string.cover_local_only
                    },
                ),
            )
        }
    }

    /**
     * Confirmed delete: a manual-folder viewer only drops membership; every
     * other scope deletes the file — MediaStore through the system prompt, SAF
     * directly.
     */
    fun delete(item: GalleryItem) {
        val viewerScope =
            (nav.backStack.backStack.lastOrNull { it is Route.Viewer } as? Route.Viewer)?.scope
        val userFolderId = viewerScope?.takeIf { it.startsWith("user:") }?.removePrefix("user:")
        if (userFolderId != null) {
            nav.scope.launch {
                nav.repository.removeFromFolder(userFolderId, item.id)
                messenger.show(context.getString(R.string.removed_from_folder))
                nav.roots.refresh()
            }
        } else {
            nav.scope.launch { deleteFile(item) }
        }
    }

    private suspend fun deleteFile(item: GalleryItem) {
        val uris = ItemDeleter.mediaStoreUris(context, item)
        if (uris == null) {
            val deleted = ItemDeleter.deleteDocuments(context, item)
            messenger.show(
                context.getString(if (deleted) R.string.deleted else R.string.delete_failed),
            )
            if (deleted) nav.roots.refresh()
        } else if (uris.isEmpty()) {
            messenger.show(context.getString(R.string.delete_failed))
        } else {
            val request = MediaStore.createDeleteRequest(context.contentResolver, uris)
            deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }
    }
}
