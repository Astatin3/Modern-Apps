package dev.astatin3.ma.gallery.platform

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Resolves what "delete this item" means for the platform backing it.
 *
 * MediaStore rows go through the system delete-request dialog (the caller
 * launches the returned list with `MediaStore.createDeleteRequest`), while SAF
 * documents are deleted directly with [DocumentsContract.deleteDocument].
 * Nothing here deletes without the caller's confirmation.
 */
object ItemDeleter {
    /**
     * The MediaStore content URIs behind [item], or null when it is SAF-backed.
     *
     * A MediaStore burst expands to its frame rows so the system prompt covers
     * the whole burst; an unreadable burst yields an empty list.
     */
    suspend fun mediaStoreUris(
        context: Context,
        item: GalleryItem,
    ): List<Uri>? =
        withContext(Dispatchers.IO) {
            when {
                item.id.startsWith("content://") -> null
                item.kind == Kind.BURST -> BurstFrames.frames(context, item)
                else -> ItemUris.contentUri(item)?.let(::listOf).orEmpty()
            }
        }

    /**
     * Deletes a SAF-backed [item]: a burst directory removes its frame files
     * before the directory itself, and a structured-motion row deletes just the
     * clip document.
     */
    suspend fun deleteDocuments(
        context: Context,
        item: GalleryItem,
    ): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(item.id)
                if (item.kind == Kind.BURST) {
                    deleteBurstDirectory(context, uri)
                } else {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                }
            }.getOrDefault(false)
        }

    private fun deleteBurstDirectory(
        context: Context,
        dirUri: Uri,
    ): Boolean {
        val resolver = context.contentResolver
        val documentId = DocumentsContract.getDocumentId(dirUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(dirUri, documentId)
        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
        val files = mutableListOf<String>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn =
                cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val mimeColumn =
                cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                if (cursor.getString(mimeColumn) != DocumentsContract.Document.MIME_TYPE_DIR) {
                    files += cursor.getString(idColumn)
                }
            }
        }
        files.forEach { childId ->
            DocumentsContract.deleteDocument(
                resolver,
                DocumentsContract.buildDocumentUriUsingTree(dirUri, childId),
            )
        }
        DocumentsContract.deleteDocument(resolver, dirUri)
        return true
    }
}
