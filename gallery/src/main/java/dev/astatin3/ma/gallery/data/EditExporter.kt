package dev.astatin3.ma.gallery.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import dev.astatin3.ma.gallery.domain.GalleryItem
import dev.astatin3.ma.gallery.platform.MotionPhotoAssembler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream

/**
 * Publishes an edited photo as a standalone JPEG in the user's gallery.
 *
 * Output goes to `MediaStore.Images` under `DCIM/Gallery edits/`, named
 * `<item base>_edit.jpg`. [save] writes a plain still; [saveMotion] writes a
 * classic XMP motion photo — the still's bytes with the original clip appended
 * by [MotionPhotoAssembler], so the source item is never rewritten. Both use
 * the same `IS_PENDING` dance as [FrameExporter]: the row is inserted pending,
 * the bytes are written, and only then is it published — a failed write deletes
 * the pending row instead of leaving a half-image in the gallery. The caller
 * keeps ownership of [bitmap].
 */
object EditExporter {
    /** Folder edits are published into, relative to external storage. */
    const val RELATIVE_PATH = "DCIM/Gallery edits"

    /** JPEG quality used for edits; high enough to hide re-encode artefacts. */
    const val JPEG_QUALITY = 92

    /** Encodes [bitmap] as a JPEG named after [item] and returns its MediaStore URI. */
    suspend fun save(
        context: Context,
        bitmap: Bitmap,
        item: GalleryItem,
    ): Uri? =
        withContext(Dispatchers.IO) {
            writeImage(context, editFileName(item), "image/jpeg") { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
        }

    /**
     * Writes [stillJpeg] with [clip] appended as a classic XMP motion photo.
     *
     * [presentationTimestampUs] is the time of the frame [stillJpeg] shows; the
     * clip bytes are copied verbatim into the new file.
     */
    suspend fun saveMotion(
        context: Context,
        stillJpeg: ByteArray,
        clip: ByteArray,
        presentationTimestampUs: Long,
        item: GalleryItem,
    ): Uri? =
        withContext(Dispatchers.IO) {
            val bytes = MotionPhotoAssembler.assemble(stillJpeg, clip, presentationTimestampUs)
            writeImage(context, editFileName(item), "image/jpeg") { out ->
                out.write(bytes)
                true
            }
        }

    private fun writeImage(
        context: Context,
        fileName: String,
        mimeType: String,
        writer: (OutputStream) -> Boolean,
    ): Uri? {
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(collection, values) ?: return null
        val written =
            runCatching {
                resolver.openOutputStream(uri)?.use(writer) ?: false
            }.getOrDefault(false)
        if (!written) {
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        runCatching { resolver.update(uri, values, null, null) }
        return uri
    }

    private fun editFileName(item: GalleryItem): String {
        val base = item.name.substringBeforeLast('.', item.name).ifEmpty { item.name }
        return "${fileName(base)}_edit.jpg"
    }

    private fun fileName(hint: String): String =
        hint
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .trim('_', '.')
            .ifEmpty { "photo" }
}
