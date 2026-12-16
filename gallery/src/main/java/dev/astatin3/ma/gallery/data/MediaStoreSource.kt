package dev.astatin3.ma.gallery.data

import android.content.ContentResolver
import android.content.ContentUris
import android.database.Cursor
import android.os.Environment
import android.provider.MediaStore
import dev.astatin3.ma.gallery.domain.BURST_FRAME
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.domain.Kind
import dev.astatin3.ma.gallery.domain.MEDIA_BURST_PREFIX
import dev.astatin3.ma.gallery.domain.isBurst
import dev.astatin3.ma.gallery.platform.MotionClipTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads flat stills and videos from MediaStore under `DCIM/` plus any extra
 * relative roots, and folds directories of contiguous `NNNN.ext` frames into
 * one [Kind.BURST] item.
 *
 * Classic XMP motion detection needs EXIF/XMP bytes, which MediaStore does not
 * expose cheaply, so it is deferred to the platform layer; here an embedded
 * clip reads as a plain still. Structured motion and burst sidecars are added
 * by [RootsRepository] from the SAF walk.
 */
object MediaStoreSource {
    private val ROOTS = setOf(Environment.DIRECTORY_DCIM)

    /** Lists image and video rows [roots] (relative paths) under. */
    suspend fun list(
        context: ContentResolver,
        extraRoots: Set<String> = emptySet(),
    ): List<GalleryItem> =
        withContext(Dispatchers.IO) {
            val roots = (ROOTS + extraRoots).map { it.trim('/') }.filter { it.isNotEmpty() }
            val rows = queryRows(context, roots)
            foldBursts(rows)
        }

    private fun queryRows(
        context: ContentResolver,
        roots: List<String>,
    ): List<GalleryItem> {
        val projection =
            arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.Video.VideoColumns.DURATION,
            )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val args =
            arrayOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                    .toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    .toString(),
            )
        val items = mutableListOf<GalleryItem>()
        context
            .query(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                projection,
                selection,
                args,
                "${MediaStore.MediaColumns.DATE_TAKEN} DESC",
            )?.use { cursor ->
                val columns =
                    Columns(
                        id = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID),
                        name = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME),
                        path = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH),
                        size = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE),
                        taken = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN),
                        modified = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED),
                        type = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE),
                        duration = cursor.getColumnIndexOrThrow(MediaStore.Video.VideoColumns.DURATION),
                    )
                while (cursor.moveToNext()) {
                    rowItem(context, cursor, columns, roots)?.let(items::add)
                }
            }
        return items
    }

    private fun rowItem(
        context: ContentResolver,
        cursor: Cursor,
        columns: Columns,
        roots: List<String>,
    ): GalleryItem? {
        val name = cursor.getString(columns.name) ?: return null
        val folderPath = cursor.getString(columns.path)?.trimEnd('/') ?: return null
        if (!underAnyRoot(folderPath, roots)) return null
        val video = cursor.getInt(columns.type) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val id = cursor.getLong(columns.id).toString()
        // A motion take is a plain MP4 tagged by the camera; the row alone
        // cannot tell it from a video, so read the tag. The same box carries
        // the key frame the camera picked at capture.
        val poster =
            if (video) {
                MotionClipTag.poster(
                    context,
                    ContentUris.withAppendedId(
                        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                        id.toLong(),
                    ),
                )
            } else {
                null
            }
        val motion = poster?.motionPhoto == true
        val dateTakenMs =
            cursor.getLong(columns.taken).takeIf { it > 0 }
                ?: (cursor.getLong(columns.modified) * MILLIS_PER_SECOND)
        return GalleryItem(
            id = id,
            folderPath = folderPath,
            name = name,
            kind =
                when {
                    motion -> Kind.MOTION
                    video -> Kind.VIDEO
                    else -> Kind.STILL
                },
            sizeBytes = cursor.getLong(columns.size).coerceAtLeast(0L),
            dateTakenMs = dateTakenMs,
            // A motion photo is a photo: no duration, so no duration pill.
            durationMs = cursor.getLong(columns.duration).takeIf { video && !motion && it > 0 },
            coverMs = null,
            frameCount = null,
            keyFrameMs = poster?.keyFrameMs,
        )
    }

    private fun underAnyRoot(
        folderPath: String,
        roots: List<String>,
    ): Boolean = roots.any { root -> folderPath == root || folderPath.startsWith("$root/") }

    private fun foldBursts(items: List<GalleryItem>): List<GalleryItem> {
        val burstFrames =
            items
                .filter { it.kind == Kind.STILL && BURST_FRAME.matches(it.name) }
                .groupBy { it.folderPath }
                .filterValues { frames -> isBurst(frames.map { it.name }) }
        if (burstFrames.isEmpty()) return items.sortedByDescending { it.dateTakenMs }
        val consumed = burstFrames.values.flatten().mapTo(HashSet()) { it.id }
        val bursts =
            burstFrames.map { (folderPath, frames) ->
                GalleryItem(
                    id = "$MEDIA_BURST_PREFIX$folderPath",
                    folderPath = folderPath,
                    name = folderPath.substringAfterLast('/'),
                    kind = Kind.BURST,
                    sizeBytes = frames.sumOf { it.sizeBytes },
                    dateTakenMs = frames.maxOf { it.dateTakenMs },
                    durationMs = null,
                    coverMs = null,
                    frameCount = frames.size,
                )
            }
        return (items.filterNot { it.id in consumed } + bursts).sortedByDescending { it.dateTakenMs }
    }

    private data class Columns(
        val id: Int,
        val name: Int,
        val path: Int,
        val size: Int,
        val taken: Int,
        val modified: Int,
        val type: Int,
        val duration: Int,
    )

    private const val MILLIS_PER_SECOND = 1000L
}
