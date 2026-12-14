package dev.astatin3.ma.gallery.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.astatin3.ma.gallery.domain.BURST_FRAME
import dev.astatin3.ma.gallery.domain.BurstSidecar
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.MotionSidecar
import dev.astatin3.ma.gallery.domain.clampCover
import dev.astatin3.ma.gallery.domain.coverMs
import dev.astatin3.ma.gallery.domain.isBurst
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/** A library folder with its item count and a few cover ids. */
data class Folder(
    val path: String,
    val name: String,
    val count: Int,
    val coverIds: List<String>,
)

/** A user-created folder whose membership is chosen by hand. */
data class UserFolder(
    val id: String,
    val name: String,
    val count: Int,
    val coverIds: List<String>,
)

/** One immutable library view: folders plus their items. */
data class GallerySnapshot(
    val folders: List<Folder>,
    val items: List<GalleryItem>,
    val userFolders: List<UserFolder> = emptyList(),
)

/**
 * Builds [GallerySnapshot]s from MediaStore plus a metadata-only SAF walk.
 *
 * The SAF walk only notices `mgal` sidecars and burst directory membership;
 * it never opens bitmaps. MediaStore supplies flat stills and videos. Folders
 * are ordered `DCIM/Camera` first, then alphabetically; user folders and their
 * manual membership are reported separately.
 */
class RootsRepository(
    context: Context,
    private val prefs: GalleryPrefs,
    private val repository: GalleryRepository,
    private val mediaStore: MediaStoreSource = MediaStoreSource,
) {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    /** Bumped by [refresh] so a re-scan re-emits despite no observed flow changing. */
    private val refreshTick = MutableStateFlow(0L)

    /** Re-emits whenever the SAF grants, DB covers, user folders, or membership change. */
    val snapshots: Flow<GallerySnapshot> =
        combine(
            prefs.treeUris,
            repository.itemCovers,
            repository.userFolders,
            repository.userFolderEntries,
            refreshTick,
        ) { trees, covers, userFolders, entries, _ ->
            discover(trees, covers, userFolders, entries)
        }.flowOn(Dispatchers.IO)

    /**
     * Re-runs discovery.
     *
     * The snapshot flow observes SAF grants and the Room index, not MediaStore
     * or sidecar files, so a delete or a sidecar cover write asks for a rescan
     * explicitly.
     */
    fun refresh() {
        refreshTick.value += 1
    }

    /** Items currently in the manual user folder [folderId], newest first. */
    fun userFolderItems(folderId: String): Flow<List<GalleryItem>> =
        combine(repository.entries(folderId), snapshots) { entries, snapshot ->
            val byId = snapshot.items.associateBy { it.id }
            entries
                .mapNotNull { byId[it.documentId] }
                .distinctBy { it.id }
                .sortedByDescending { it.dateTakenMs }
        }

    private suspend fun discover(
        trees: Set<String>,
        covers: List<ItemCoverEntity>,
        userFolders: List<UserFolderEntity>,
        entries: List<UserFolderEntryEntity>,
    ): GallerySnapshot {
        val coverByDocument = covers.associateBy { it.documentId }
        val treeUris = trees.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
        val media = mediaStore.list(resolver, primaryRoots(treeUris))
        val structured = mutableListOf<GalleryItem>()
        val safBursts = mutableListOf<GalleryItem>()
        for (treeUri in treeUris) {
            for (folder in walkTree(treeUri)) {
                structured += structuredMotions(treeUri, folder.path, folder.children)
                burstItem(treeUri, folder)?.let { safBursts += it }
            }
        }
        val mediaBurstPaths =
            media
                .filter { it.kind == Kind.BURST }
                .mapTo(HashSet()) { it.folderPath }
        val structuredKeys = structured.mapTo(HashSet()) { it.folderPath to it.name }
        val flatMedia =
            media.filterNot {
                it.kind == Kind.VIDEO && (it.folderPath to it.name) in structuredKeys
            }
        val bursts = safBursts.filterNot { it.folderPath in mediaBurstPaths }
        val items =
            (flatMedia + structured + bursts)
                .distinctBy { it.id }
                .map { withCover(it, coverByDocument[it.id]) }
                .sortedByDescending { it.dateTakenMs }
        return GallerySnapshot(
            folders = folders(items),
            items = items,
            userFolders = userFolderSummaries(items, userFolders, entries),
        )
    }

    private fun primaryRoots(trees: List<Uri>): Set<String> =
        trees
            .map { treeBasePath(it) }
            .filter { it.isNotEmpty() && !it.startsWith("content://") }
            .toSet()

    private fun withCover(
        item: GalleryItem,
        db: ItemCoverEntity?,
    ): GalleryItem =
        when (item.kind) {
            Kind.BURST ->
                item.copy(
                    coverMs =
                        clampCover(db?.coverIndex ?: item.coverMs?.toInt(), item.frameCount ?: 0)
                            .toLong(),
                )
            Kind.MOTION -> item.copy(coverMs = coverMs(item, item.coverMs, db?.coverMs))
            else ->
                if (db?.coverMs != null) {
                    item.copy(coverMs = coverMs(item, null, db.coverMs))
                } else {
                    item
                }
        }

    private fun folders(items: List<GalleryItem>): List<Folder> {
        val discovered =
            items.groupBy { it.folderPath }.map { (path, rows) ->
                val ordered = rows.sortedByDescending { it.dateTakenMs }
                Folder(
                    path = path,
                    name = nameOf(path),
                    count = ordered.size,
                    coverIds = ordered.take(COVER_LIMIT).map { it.id },
                )
            }
        return discovered.sortedWith(
            compareBy({ if (it.path == CAMERA_PATH) 0 else 1 }, { it.path }),
        )
    }

    private fun userFolderSummaries(
        items: List<GalleryItem>,
        userFolders: List<UserFolderEntity>,
        entries: List<UserFolderEntryEntity>,
    ): List<UserFolder> {
        val byId = items.associateBy { it.id }
        val entriesByFolder = entries.groupBy { it.folderId }
        return userFolders.map { entity ->
            val members =
                entriesByFolder[entity.id]
                    .orEmpty()
                    .mapNotNull { byId[it.documentId] }
                    .distinctBy { it.id }
                    .sortedByDescending { it.dateTakenMs }
            UserFolder(
                id = entity.id,
                name = entity.name,
                count = members.size,
                coverIds = members.take(COVER_LIMIT).map { it.id },
            )
        }
    }

    private fun nameOf(path: String): String =
        if (path == CAMERA_PATH) "Camera" else path.substringAfterLast('/').ifEmpty { path }

    private fun walkTree(treeUri: Uri): List<SafFolder> {
        val rootId =
            runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return emptyList()
        val base = treeBasePath(treeUri)
        val folders = mutableListOf<SafFolder>()
        val paths = HashMap<String, String>()
        val pending = ArrayDeque<String>()
        val visited = HashSet<String>()
        paths[rootId] = base
        pending.add(rootId)
        while (pending.isNotEmpty()) {
            val documentId = pending.removeLast()
            if (!visited.add(documentId)) continue
            val path = paths[documentId] ?: base
            val children = queryChildren(treeUri, documentId)
            folders += SafFolder(documentId, path, children)
            for (child in children) {
                if (!child.isDirectory) continue
                paths[child.documentId] = joinPath(path, child.name)
                pending.add(child.documentId)
            }
        }
        return folders
    }

    private fun queryChildren(
        treeUri: Uri,
        documentId: String,
    ): List<SafDoc> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
        return runCatching {
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                val idColumn =
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameColumn =
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeColumn =
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeColumn =
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val modifiedColumn =
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                buildList {
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameColumn) ?: continue
                        add(
                            SafDoc(
                                documentId = cursor.getString(idColumn),
                                name = name,
                                sizeBytes = cursor.getLong(sizeColumn).coerceAtLeast(0L),
                                lastModifiedMs =
                                    cursor.getLong(modifiedColumn) * MILLIS_PER_SECOND,
                                isDirectory =
                                    cursor.getString(mimeColumn) ==
                                        DocumentsContract.Document.MIME_TYPE_DIR,
                            ),
                        )
                    }
                }
            }
        }.getOrNull() ?: emptyList()
    }

    private fun structuredMotions(
        treeUri: Uri,
        folderPath: String,
        children: List<SafDoc>,
    ): List<GalleryItem> =
        children
            .filterNot { it.isDirectory }
            .groupBy { it.name.substringBeforeLast('.', it.name) }
            .mapNotNull { (baseName, group) ->
                val video =
                    group.firstOrNull { it.name.endsWith(".mp4", ignoreCase = true) }
                        ?: return@mapNotNull null
                val json = group.firstOrNull { it.name == "$baseName.json" }
                val still = group.firstOrNull { extensionOf(it.name) in IMAGE_EXTENSIONS }
                if (json == null && still == null) return@mapNotNull null
                val sidecar =
                    json
                        ?.let { readDocument(treeUri, it.documentId) }
                        ?.let(MotionSidecar::parse)
                GalleryItem(
                    id = documentUri(treeUri, video.documentId),
                    folderPath = folderPath,
                    name = video.name,
                    kind = Kind.MOTION,
                    sizeBytes = video.sizeBytes,
                    dateTakenMs = group.maxOf { it.lastModifiedMs },
                    durationMs = null,
                    coverMs = sidecar?.coverMs ?: 0L,
                    frameCount = null,
                )
            }

    private fun burstItem(
        treeUri: Uri,
        folder: SafFolder,
    ): GalleryItem? {
        val frames =
            folder.children
                .filterNot { it.isDirectory }
                .filter { BURST_FRAME.matches(it.name) }
        if (!isBurst(frames.map { it.name })) return null
        val meta = folder.children.firstOrNull { !it.isDirectory && it.name == "meta.json" }
        val sidecar =
            meta
                ?.let { readDocument(treeUri, it.documentId) }
                ?.let(BurstSidecar::parse)
        return GalleryItem(
            id = documentUri(treeUri, folder.documentId),
            folderPath = folder.path,
            name = folder.path.substringAfterLast('/').ifEmpty { "Burst" },
            kind = Kind.BURST,
            sizeBytes = frames.sumOf { it.sizeBytes },
            dateTakenMs = frames.maxOf { it.lastModifiedMs },
            durationMs = null,
            coverMs = clampCover(sidecar?.cover, frames.size).toLong(),
            frameCount = frames.size,
        )
    }

    private fun readDocument(
        treeUri: Uri,
        documentId: String,
    ): String? =
        runCatching {
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
            resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()

    private fun documentUri(
        treeUri: Uri,
        documentId: String,
    ): String = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId).toString()

    private fun treeBasePath(treeUri: Uri): String {
        val documentId =
            runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return treeUri.toString()
        val parts = documentId.split(":", limit = 2)
        if (parts.size != 2 || parts[0] != "primary") return treeUri.toString()
        return parts[1].trim('/')
    }

    private fun joinPath(
        parent: String,
        child: String,
    ): String = if (parent.isEmpty()) child else "$parent/$child"

    private fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    private data class SafFolder(
        val documentId: String,
        val path: String,
        val children: List<SafDoc>,
    )

    private data class SafDoc(
        val documentId: String,
        val name: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val isDirectory: Boolean,
    )

    private companion object {
        const val CAMERA_PATH = "DCIM/Camera"
        const val COVER_LIMIT = 4
        const val MILLIS_PER_SECOND = 1000L
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "avif", "heic")
    }
}
