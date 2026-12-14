package dev.astatin3.ma.gallery.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.astatin3.ma.gallery.domain.BurstSidecar
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.MotionSidecar
import dev.astatin3.ma.gallery.domain.clampCover
import dev.astatin3.ma.gallery.domain.coverSidecarName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Reads and patches `mgal` sidecars through the persisted SAF trees.
 *
 * An item's folder path is either the primary-storage path (`DCIM/Camera`) or
 * the `content://tree/relative/path` form used for granted trees outside
 * primary storage. Writes preserve every unknown JSON key by patching the
 * parsed sidecar rather than rebuilding it.
 */
class SidecarStore(
    context: Context,
    private val prefs: GalleryPrefs,
) {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    /** Raw sidecar [name] in [dir], or null when no readable tree holds it. */
    suspend fun read(
        dir: String,
        name: String,
    ): String? =
        withContext(Dispatchers.IO) {
            val folder = findFolder(dir, requireWrite = false) ?: return@withContext null
            val docId = findChild(folder.treeUri, folder.documentId, name) ?: return@withContext null
            readDocument(folder.treeUri, docId)
        }

    /**
     * Writes [cover] into [item]'s sidecar in its folder, keeping unknown keys.
     *
     * [cover] is a frame index for a burst and milliseconds for structured
     * motion, clamped into the item's known range. Classic XMP motion photos
     * are never rewritten, so they return false without touching the file
     * system.
     *
     * Returns false when no writable tree contains the folder or an existing
     * sidecar cannot be parsed (so a corrupt file is never overwritten).
     */
    suspend fun writeCover(
        item: GalleryItem,
        cover: Long,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val sidecarName = coverSidecarName(item) ?: return@withContext false
            val value = if (item.kind == Kind.BURST) burstCover(item, cover).toLong() else motionCover(item, cover)
            val folder = findFolder(item.folderPath, requireWrite = true) ?: return@withContext false
            val existingId = findChild(folder.treeUri, folder.documentId, sidecarName)
            val payload =
                if (existingId == null) {
                    defaultSidecar(item.kind, value)
                } else {
                    val text = readDocument(folder.treeUri, existingId) ?: return@withContext false
                    val patched =
                        if (item.kind == Kind.BURST) {
                            BurstSidecar.parse(text)?.withCover(burstCover(item, cover))
                        } else {
                            MotionSidecar.parse(text)?.withCover(value)
                        }
                    patched ?: return@withContext false
                }
            writeDocument(folder, sidecarName, existingId, payload)
        }

    private suspend fun findFolder(
        dir: String,
        requireWrite: Boolean,
    ): FolderRef? {
        for (tree in prefs.treeUris()) {
            folderFor(tree, dir, requireWrite)?.let { return it }
        }
        return null
    }

    private fun folderFor(
        tree: String,
        dir: String,
        requireWrite: Boolean,
    ): FolderRef? {
        val treeUri = runCatching { Uri.parse(tree) }.getOrNull() ?: return null
        if (!hasPermission(treeUri, requireWrite)) return null
        val segments = relativeSegments(treeUri, dir) ?: return null
        val documentId = resolvePath(treeUri, segments) ?: return null
        return FolderRef(treeUri, documentId)
    }

    private fun hasPermission(
        treeUri: Uri,
        requireWrite: Boolean,
    ): Boolean =
        resolver.persistedUriPermissions.any { permission ->
            permission.uri == treeUri &&
                permission.isReadPermission &&
                (!requireWrite || permission.isWritePermission)
        }

    private fun relativeSegments(
        treeUri: Uri,
        dir: String,
    ): List<String>? {
        val tree = treeUri.toString().trimEnd('/')
        if (dir == tree) return emptyList()
        if (dir.startsWith("$tree/")) return segmentsOf(dir.removePrefix("$tree/"))
        val documentId =
            runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return null
        val path = documentId.substringAfter(':', "").trim('/')
        return when {
            path.isEmpty() -> segmentsOf(dir)
            dir == path -> emptyList()
            dir.startsWith("$path/") -> segmentsOf(dir.removePrefix("$path/"))
            else -> null
        }
    }

    private fun segmentsOf(path: String): List<String> = path.trim('/').split('/').filter { it.isNotEmpty() }

    private fun resolvePath(
        treeUri: Uri,
        segments: List<String>,
    ): String? {
        var parent =
            runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return null
        for (segment in segments) {
            parent = findChild(treeUri, parent, segment) ?: return null
        }
        return parent
    }

    private fun findChild(
        treeUri: Uri,
        parentId: String,
        displayName: String,
    ): String? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            )
        return runCatching {
            resolver.query(children, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == displayName) return@use cursor.getString(0)
                }
                null
            }
        }.getOrNull()
    }

    private fun readDocument(
        treeUri: Uri,
        documentId: String,
    ): String? =
        runCatching {
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
            resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()

    private fun writeDocument(
        folder: FolderRef,
        name: String,
        existingId: String?,
        payload: String,
    ): Boolean =
        runCatching {
            val uri =
                if (existingId != null) {
                    DocumentsContract.buildDocumentUriUsingTree(folder.treeUri, existingId)
                } else {
                    val parent =
                        DocumentsContract.buildDocumentUriUsingTree(
                            folder.treeUri,
                            folder.documentId,
                        )
                    DocumentsContract.createDocument(resolver, parent, "application/json", name)
                } ?: return@runCatching false
            resolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(payload) }
            true
        }.getOrDefault(false)

    private fun burstCover(
        item: GalleryItem,
        cover: Long,
    ): Int = clampCover(cover.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(), item.frameCount ?: 0)

    private fun motionCover(
        item: GalleryItem,
        cover: Long,
    ): Long = item.durationMs?.let { cover.coerceIn(0L, it) } ?: cover.coerceAtLeast(0L)

    private fun defaultSidecar(
        kind: Kind,
        cover: Long,
    ): String =
        if (kind == Kind.BURST) {
            buildJsonObject {
                put("format", "mgal.burst")
                put("version", 1)
                put("cover", cover.toInt())
            }.toString()
        } else {
            buildJsonObject {
                put("format", "mgal.motion")
                put("version", 1)
                put("coverMs", cover)
            }.toString()
        }

    private data class FolderRef(
        val treeUri: Uri,
        val documentId: String,
    )
}
