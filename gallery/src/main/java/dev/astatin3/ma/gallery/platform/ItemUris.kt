package dev.astatin3.ma.gallery.platform

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.MEDIA_BURST_PREFIX

/**
 * Turns a [GalleryItem.id] back into the content URI the platform reads.
 *
 * Media items carry a MediaStore row id, SAF items (structured motion, SAF
 * bursts) carry a document URI, and a MediaStore-folded burst carries neither —
 * its id is `burst:<folder>` and the frame URIs come from [BurstFrames].
 */
object ItemUris {
    /** The item's own content URI, or null for a folder-backed burst. */
    fun contentUri(item: GalleryItem): Uri? =
        when {
            item.id.startsWith("content://") -> Uri.parse(item.id)
            item.id.startsWith(MEDIA_BURST_PREFIX) -> null
            else ->
                item.id.toLongOrNull()?.let { id ->
                    ContentUris.withAppendedId(collectionUri(item.kind), id)
                }
        }

    /**
     * The MediaStore collection a row of [kind] lives in.
     *
     * The generic `file` collection yields a `file/<id>` URI the platform
     * delete prompt rejects ("All requested items must be Media items"); the
     * typed image/video collections are the accepted shapes. A motion photo
     * clip is a tagged video row, so it belongs to the video collection.
     */
    internal fun collectionUri(kind: Kind): Uri =
        when (kind) {
            Kind.VIDEO, Kind.MOTION -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

    /** Typed collection for a raw MediaStore `media_type` (burst frames). */
    internal fun collectionForMediaType(mediaType: Int): Uri =
        when (mediaType) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ->
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE ->
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        }

    /** The item's MIME type, falling back to the kind's family. */
    fun mimeType(
        context: Context,
        item: GalleryItem,
    ): String {
        val resolved =
            contentUri(item)?.let { uri ->
                runCatching { context.contentResolver.getType(uri) }.getOrNull()
            }
        return resolved?.takeIf { it.isNotEmpty() }
            ?: when (item.kind) {
                Kind.VIDEO, Kind.MOTION -> "video/*"
                else -> "image/*"
            }
    }
}
