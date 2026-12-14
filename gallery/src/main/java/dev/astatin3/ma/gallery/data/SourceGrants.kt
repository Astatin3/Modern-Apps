package dev.astatin3.ma.gallery.data

import android.content.Context
import android.content.Intent
import android.net.Uri

/** A SAF tree the user granted, as listed in the Folders tab. */
data class SourceFolder(
    val uri: String,
    val name: String,
)

/**
 * The single owner of SAF tree grants for the gallery.
 *
 * A grant is both a persisted platform permission (taken here, released on
 * removal) and an entry in [GalleryPrefs.treeUris], which
 * [RootsRepository][dev.astatin3.ma.gallery.data.RootsRepository] and
 * [SidecarStore] read. [GalleryPrefs] stays the only DataStore writer.
 */
object SourceGrants {
    private const val GRANT_FLAGS =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    /**
     * Persists read/write access to [treeUri] and records it as a source.
     *
     * Returns false when the platform refuses the persistable grant, so the
     * caller can report the failure instead of surfacing a folder whose
     * sidecars cannot be written.
     */
    suspend fun grant(
        context: Context,
        treeUri: Uri,
    ): Boolean {
        val persisted =
            runCatching {
                context.applicationContext.contentResolver
                    .takePersistableUriPermission(treeUri, GRANT_FLAGS)
            }.isSuccess
        if (persisted) GalleryPrefs.get(context).addTreeUri(treeUri.toString())
        return persisted
    }

    /** Releases the persisted grant for [treeUri] and drops it from the source list. */
    suspend fun release(
        context: Context,
        treeUri: Uri,
    ) {
        runCatching {
            context.applicationContext.contentResolver.releasePersistableUriPermission(treeUri, GRANT_FLAGS)
        }
        GalleryPrefs.get(context).removeTreeUri(treeUri.toString())
    }

    /**
     * Human-readable folder name: the last path segment, decoded, falling back
     * to the URI string.
     */
    @Suppress("UNUSED_PARAMETER")
    fun displayName(
        context: Context,
        treeUri: Uri,
    ): String {
        val segment = treeUri.lastPathSegment
        val name = segment?.substringAfterLast('/')?.substringAfterLast(':')
        return name?.takeIf { it.isNotBlank() } ?: treeUri.toString()
    }
}
