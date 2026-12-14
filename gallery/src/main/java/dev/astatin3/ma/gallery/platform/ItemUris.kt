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
                    ContentUris.withAppendedId(
                        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                        id,
                    )
                }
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
