package dev.astatin3.ma.gallery.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.platform.ItemUris
import dev.astatin3.ma.gallery.platform.VideoRemuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Publishes a rotated or trimmed video as a new MP4 in the user's gallery.
 *
 * Output goes to `MediaStore.Video` under `DCIM/Gallery edits/`, named
 * `<item base>_edit.mp4`, so a video edit lands next to a photo edit. The
 * remuxed file is written in the app cache first (a `MediaMuxer` needs a
 * seekable path) and copied into a pending MediaStore row, which is published
 * only after the copy succeeds — a failure deletes the row and the cache file
 * instead of leaving a half-written video. The source is never modified.
 */
object VideoEditExporter {
    /** Folder edits are published into, relative to external storage. */
    const val RELATIVE_PATH = "DCIM/Gallery edits"

    /** Cache directory the remux writes through. */
    private const val CACHE_DIR = "video-edits"

    /** Applies [edit] to [item] and returns the published video's URI. */
    suspend fun save(
        context: Context,
        item: GalleryItem,
        edit: VideoRemuxer.Edit,
    ): Uri? =
        withContext(Dispatchers.IO) {
            val source = ItemUris.contentUri(item) ?: return@withContext null
            val cacheDir = File(context.cacheDir, CACHE_DIR).apply { mkdirs() }
            val staged =
                VideoRemuxer.remux(
                    context = context,
                    source = source,
                    edit = edit,
                    cacheDir = cacheDir,
                    nameHint = fileName(item.name),
                ) ?: return@withContext null
            try {
                publish(context, staged, "${fileName(item.name)}.mp4")
            } finally {
                staged.delete()
            }
        }

    private fun publish(
        context: Context,
        staged: File,
        fileName: String,
    ): Uri? {
        val resolver = context.contentResolver
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values =
            ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, MIME_TYPE)
                put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(collection, values) ?: return null
        val written =
            runCatching {
                resolver.openOutputStream(uri)?.use { out ->
                    staged.inputStream().use { input -> input.copyTo(out) }
                    true
                } ?: false
            }.getOrDefault(false)
        if (!written) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        runCatching { resolver.update(uri, values, null, null) }
        return uri
    }

    /** `<name>` without its extension and with anything MediaStore-hostile replaced. */
    private fun fileName(name: String): String {
        val base = name.substringBeforeLast('.', name).ifEmpty { name }
        return base
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .ifEmpty { "video" } + "_edit"
    }

    private const val MIME_TYPE = "video/mp4"
}
