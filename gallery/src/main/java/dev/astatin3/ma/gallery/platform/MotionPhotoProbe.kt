package dev.astatin3.ma.gallery.platform

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import dev.astatin3.ma.gallery.domain.clipStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * A classic XMP motion photo's clip, extracted into the app cache.
 *
 * [offsetBytes] is the source XMP's declared trailer length — the clip's byte
 * length, and the value the saved motion photo has to declare in turn.
 * [presentationTimestampUs] is the source XMP's presentation timestamp, kept so
 * an edit that keeps the original still can keep its timestamp too.
 */
data class MotionClip(
    val cacheFile: File,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val offsetBytes: Long = 0L,
    val presentationTimestampUs: Long? = null,
)

/**
 * Finds the embedded clip of a classic XMP motion photo and copies it into
 * `cacheDir/motion/`.
 *
 * The still JPEG and the MP4 share one file back to back: XMP's
 * `MicroVideoOffset` is the trailer length counted back from end of file, so
 * the clip occupies the last offset bytes. Everything — the EXIF read, the
 * copy, and the duration probe — runs on [Dispatchers.IO]; any failure returns
 * null so the caller stays on the still.
 *
 * Structured motion (a real `.mp4` next to a `.json`) is not probed here: its
 * clip already is a playable file.
 */
object MotionPhotoProbe {
    /**
     * Probes [uri] and extracts its trailer clip.
     *
     * [fileLength] is the item's known size; when it is not positive the size
     * is resolved through MediaStore/AssetFileDescriptor first.
     */
    suspend fun probe(
        context: Context,
        uri: Uri,
        fileLength: Long,
    ): MotionClip? =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver = context.contentResolver
                // The viewer opens items through the generic file collection
                // (content://media/external/file/<id>). setRequireOriginal only
                // rewrites the URI to ?requireOriginal=1 and the *open* then
                // throws UnsupportedOperationException without
                // ACCESS_MEDIA_LOCATION, so pick whichever form actually opens:
                // the redacted stream still carries the XMP packet and the
                // appended clip (only GPS is redacted).
                val original = runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
                val source = readableUri(resolver, original, uri) ?: return@runCatching null
                val xmp = readXmp(resolver, source) ?: return@runCatching null
                val offset = motionPhotoClipOffset(xmp) ?: return@runCatching null
                extractClip(
                    context = context,
                    resolver = resolver,
                    original = source,
                    uri = uri,
                    offset = offset,
                    fileLength = fileLength,
                    presentationTimestampUs = motionPhotoPresentationTimestampUs(xmp),
                )
            }.getOrNull()
        }

    /** [preferred] when the resolver can open it, else [fallback], else null. */
    private fun readableUri(
        resolver: ContentResolver,
        preferred: Uri,
        fallback: Uri,
    ): Uri? =
        when {
            opens(resolver, preferred) -> preferred
            opens(resolver, fallback) -> fallback
            else -> null
        }

    private fun opens(
        resolver: ContentResolver,
        uri: Uri,
    ): Boolean = runCatching { resolver.openFileDescriptor(uri, "r")?.close() }.isSuccess

    private fun readXmp(
        resolver: ContentResolver,
        uri: Uri,
    ): String? =
        resolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttribute(ExifInterface.TAG_XMP)
        }

    private fun extractClip(
        context: Context,
        resolver: ContentResolver,
        original: Uri,
        uri: Uri,
        offset: Long,
        fileLength: Long,
        presentationTimestampUs: Long?,
    ): MotionClip? {
        val total = fileLength.takeIf { it > 0 } ?: lengthOf(context, original)
        if (total <= 0) return null
        if (clipStart(total, offset) == null) return null

        val dir = File(context.cacheDir, CACHE_DIR).apply { mkdirs() }
        val out = File(dir, "${keyOf(uri, total)}.mp4")
        if (out.exists() && out.length() > 0) return readClip(out, offset, presentationTimestampUs)

        // Copy to a temp file first so a cancelled run cannot leave a
        // truncated .mp4 that the cache check above would trust.
        val tmp = File(dir, "${out.nameWithoutExtension}.tmp")
        val copied =
            resolver.openInputStream(original)?.use { source ->
                tmp.outputStream().use { sink -> copyClip(source, total, offset, sink) }
            } ?: false
        if (!copied || tmp.length() == 0L || !tmp.renameTo(out)) {
            tmp.delete()
            return null
        }
        return readClip(out, offset, presentationTimestampUs)
    }

    private fun readClip(
        file: File,
        offset: Long,
        presentationTimestampUs: Long?,
    ): MotionClip? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            MotionClip(
                cacheFile = file,
                durationMs =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()
                        ?.coerceAtLeast(0L)
                        ?: 0L,
                width =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull()
                        ?: 0,
                height =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull()
                        ?: 0,
                offsetBytes = offset,
                presentationTimestampUs = presentationTimestampUs,
            )
        } catch (_: RuntimeException) {
            file.delete()
            null
        } finally {
            retriever.release()
        }
    }

    private fun lengthOf(
        context: Context,
        uri: Uri,
    ): Long {
        context.contentResolver
            .query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) return cursor.getLong(0) }
        return context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    }

    /**
     * Copies the trailer: skips `total - offset` bytes, then copies the rest.
     * Both bounds were checked by [clipStart] at the call site.
     */
    private fun copyClip(
        source: InputStream,
        total: Long,
        offset: Long,
        sink: OutputStream,
    ): Boolean {
        if (offset <= 0 || offset >= total) return false
        if (!skipFully(source, total - offset)) return false
        source.copyTo(sink)
        return true
    }

    /**
     * Skips exactly [n] bytes. [InputStream.skip] may skip fewer than asked (or
     * zero at EOF), so loop; a single-byte read distinguishes a lazy stream
     * from a truncated one.
     */
    private fun skipFully(
        stream: InputStream,
        n: Long,
    ): Boolean {
        var remaining = n
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            when {
                skipped > 0 -> remaining -= skipped
                stream.read() == -1 -> return false
                else -> remaining--
            }
        }
        return true
    }

    private fun keyOf(
        uri: Uri,
        total: Long,
    ): String = "$uri:$total".hashCode().toUInt().toString(HEX_RADIX)

    private const val CACHE_DIR = "motion"
    private const val HEX_RADIX = 16
}

/**
 * XMP trailer length, or null when the packet is absent or not a motion photo.
 *
 * `GCamera:MicroVideo="1"` needs a `MicroVideoOffset`; the newer
 * `MotionPhoto="1"` form needs an offset attribute as well. Shared with the
 * assembler's round-trip test so the writer is proven against the exact parser
 * the reader uses.
 */
internal fun motionPhotoClipOffset(xmp: String?): Long? {
    if (xmp.isNullOrEmpty()) return null
    if (attr(xmp, "MicroVideo").equals("1", ignoreCase = true)) {
        return positiveLong(attr(xmp, "MicroVideoOffset"))
    }
    if (attr(xmp, "MotionPhoto").equals("1", ignoreCase = true)) {
        return positiveLong(
            attr(xmp, "MotionPhotoOffset") ?: attr(xmp, "MicroVideoOffset") ?: attr(xmp, "Offset"),
        )
    }
    return null
}

/**
 * Declared presentation timestamp in microseconds, or null when the source XMP
 * does not declare one. `-1` means unknown; the caller may pass it through.
 */
internal fun motionPhotoPresentationTimestampUs(xmp: String?): Long? {
    if (xmp.isNullOrEmpty()) return null
    return attr(xmp, "MicroVideoPresentationTimestampUs")?.trim()?.toLongOrNull()
        ?: attr(xmp, "MotionPhotoPresentationTimestampUs")?.trim()?.toLongOrNull()
}

private fun positiveLong(value: String?): Long? = value?.trim()?.toLongOrNull()?.takeIf { it > 0 }

// Offsets appear either as attributes (GCamera:MicroVideoOffset="123") or
// as child elements (<GCamera:MicroVideoOffset>123</...>); namespace-agnostic.
private fun attr(
    xmp: String,
    name: String,
): String? {
    Regex("""[:\s]$name\s*=\s*["']([^"']*)["']""").find(xmp)?.let { return it.groupValues[1] }
    Regex("""<[^>]*:$name>\s*([^<]*)\s*</""").find(xmp)?.let { return it.groupValues[1].trim() }
    return null
}
