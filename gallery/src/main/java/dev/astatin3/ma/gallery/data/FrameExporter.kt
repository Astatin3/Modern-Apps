package dev.astatin3.ma.gallery.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream

/**
 * Saves a scrubbed frame into the user's gallery as a standalone image.
 *
 * Output goes to `MediaStore.Images` under `DCIM/Gallery frames/`. Every write
 * uses the `IS_PENDING` dance: the row is inserted pending, the bytes are
 * written, and only then is it published — a failed write deletes the pending
 * row instead of leaving a half-image in the gallery. Burst frames copy the
 * existing file rather than re-encoding it.
 */
object FrameExporter {
    /** Folder frames are published into, relative to external storage. */
    const val RELATIVE_PATH = "DCIM/Gallery frames"

    /**
     * Encodes the bitmap [bitmapSource] produces as a PNG named after
     * [nameHint]. The source runs on [Dispatchers.IO] so decoding/decoding a
     * video frame never happens on the caller's thread.
     */
    suspend fun saveFrame(
        context: Context,
        bitmapSource: suspend () -> Bitmap?,
        nameHint: String,
    ): Uri? =
        withContext(Dispatchers.IO) {
            val bitmap = runCatching { bitmapSource() }.getOrNull() ?: return@withContext null
            writeImage(context, "${fileName(nameHint)}.png", "image/png") { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
            }
        }

    /** Copies an existing burst frame file into the gallery, keeping its format. */
    suspend fun copyFrame(
        context: Context,
        source: Uri,
        nameHint: String,
    ): Uri? =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val mime = resolver.getType(source)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "jpg"
            writeImage(context, "${fileName(nameHint)}.$extension", mime) { out ->
                resolver.openInputStream(source)?.use { input ->
                    input.copyTo(out)
                    true
                } ?: false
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

    private fun fileName(hint: String): String =
        hint
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .trim('_', '.')
            .ifEmpty { "frame" }

    private const val PNG_QUALITY = 100
}
