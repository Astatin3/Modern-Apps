package dev.astatin3.ma.gallery.platform

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.MEDIA_BURST_PREFIX
import dev.astatin3.ma.gallery.domain.burstFrameIndex
import dev.astatin3.ma.gallery.domain.clampCover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Resolves the ordered frame files behind a [Kind.BURST] item.
 *
 * MediaStore-folded bursts are stored as `burst:<folder>` with numeric child
 * ids; SAF bursts carry the burst directory's document URI. Both are read as
 * `NNNN.ext` names sorted by their frame index, so the result lines up with
 * [GalleryItem.frameCount] and with `meta.json`'s `cover` index.
 */
object BurstFrames {
    /**
     * The burst's frame URIs, ordered by frame index.
     *
     * Missing or unreadable frames are skipped; a permission failure yields an
     * empty list rather than throwing.
     */
    suspend fun frames(
        context: Context,
        item: GalleryItem,
    ): List<Uri> =
        withContext(Dispatchers.IO) {
            if (item.kind != Kind.BURST) return@withContext emptyList()
            val count = item.frameCount ?: return@withContext emptyList()
            if (item.id.startsWith(MEDIA_BURST_PREFIX)) {
                mediaStoreFrames(context, item.id.removePrefix(MEDIA_BURST_PREFIX), count)
            } else {
                safFrames(context, Uri.parse(item.id), count)
            }
        }

    /**
     * The effective cover frame: sidecar first, then the DB, clamped into the
     * burst. Bursts are index-based, so this never goes through the ms-based
     * [dev.astatin3.ma.gallery.domain.coverMs].
     */
    fun coverIndex(
        sidecarCover: Int?,
        dbCover: Int?,
        frameCount: Int,
    ): Int = clampCover(sidecarCover ?: dbCover, frameCount)

    private fun mediaStoreFrames(
        context: Context,
        folder: String,
        count: Int,
    ): List<Uri> {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection =
            arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
            )
        val byIndex = HashMap<Int, Uri>()
        context.contentResolver
            .query(
                collection,
                projection,
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf("$folder/"),
                null,
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val typeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                while (cursor.moveToNext()) {
                    val index = cursor.getString(nameColumn)?.let(::burstFrameIndex)
                    if (index != null && index in 0 until count) {
                        val typed = ItemUris.collectionForMediaType(cursor.getInt(typeColumn))
                        byIndex[index] = ContentUris.withAppendedId(typed, cursor.getLong(idColumn))
                    }
                }
            }
        return byIndex.toSortedMap().values.toList()
    }

    private fun safFrames(
        context: Context,
        dirUri: Uri,
        count: Int,
    ): List<Uri> {
        val documentId =
            runCatching { DocumentsContract.getDocumentId(dirUri) }.getOrNull() ?: return emptyList()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(dirUri, documentId)
        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            )
        val byIndex = HashMap<Int, Uri>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idColumn =
                cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn =
                cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val index = cursor.getString(nameColumn)?.let(::burstFrameIndex)
                if (index != null && index in 0 until count) {
                    byIndex[index] =
                        DocumentsContract.buildDocumentUriUsingTree(dirUri, cursor.getString(idColumn))
                }
            }
        }
        return byIndex.toSortedMap().values.toList()
    }
}
