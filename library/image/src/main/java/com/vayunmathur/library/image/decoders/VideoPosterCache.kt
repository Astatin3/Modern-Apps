package com.vayunmathur.library.image.decoders

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.vayunmathur.library.image.ImageRequest
import com.vayunmathur.library.image.Size
import com.vayunmathur.library.image.util.sha256
import java.io.File
import java.io.IOException

/**
 * Format version folded into every poster key.
 *
 * Bump it to invalidate every stored poster at once: the version is part of the
 * key, so a new encoder/rotation/size policy cannot serve old bytes under the
 * same name.
 */
internal const val VIDEO_POSTER_CACHE_VERSION = 1

private const val POSTER_DIRECTORY = "video-posters"
private const val POSTER_JPEG_QUALITY = 85
private const val POSTER_MAX_FILES = 2000
private const val POSTER_MAX_BYTES = 32L * 1024L * 1024L
private const val POSTER_TEMP_SUFFIX = ".tmp"
private const val POSTER_SIZE_SEPARATOR = "x"
private const val POSTER_ORIGINAL_SIZE = "orig"

/**
 * Cache key for the poster [VideoFrameDecoder] produces for [request].
 *
 * The poster of a given item/frame/size is immutable in practice, so the key is
 * derived from the request alone — no MediaStore query per tile. The readable
 * `v<version>_` prefix keeps the format version visible; the rest is a hash of
 * the identity so arbitrary data strings stay valid filenames.
 */
internal fun videoPosterCacheKey(request: ImageRequest): String =
    videoPosterCacheKey(
        version = VIDEO_POSTER_CACHE_VERSION,
        data = request.data.toString(),
        videoFrameMillis = request.videoFrameMillis ?: 0L,
        size = request.size,
    )

/** Pure key computation; see [videoPosterCacheKey] for the request overload. */
internal fun videoPosterCacheKey(
    version: Int,
    data: String,
    videoFrameMillis: Long,
    size: Size?,
): String {
    val sizeKey = size?.let { "${it.width}$POSTER_SIZE_SEPARATOR${it.height}" }
        ?: POSTER_ORIGINAL_SIZE
    val identity = "video-poster|v$version|$data|$videoFrameMillis|$sizeKey"
    return "v${version}_${identity.sha256()}"
}

/**
 * Number of oldest entries to delete so the remaining set fits [maxFiles] and
 * [maxBytes].
 *
 * [fileSizesOldestFirst] is the current entries' sizes ordered oldest first;
 * the oldest entries are dropped until both caps hold. A cap of zero (or less)
 * evicts everything.
 */
internal fun posterEvictionCount(
    fileSizesOldestFirst: List<Long>,
    maxFiles: Int,
    maxBytes: Long,
): Int {
    var remaining = fileSizesOldestFirst.size
    var bytes = fileSizesOldestFirst.sum()
    var removed = 0
    while (remaining > 0 && (remaining > maxFiles || bytes > maxBytes)) {
        bytes -= fileSizesOldestFirst[removed]
        remaining--
        removed++
    }
    return removed
}

/**
 * Persistent on-disk cache of decoded video posters, one JPEG per key.
 *
 * `ImageLoader`'s [com.vayunmathur.library.image.DiskCache] stores raw payload
 * bytes and skips local `content://` data, so a cold launch re-decoded every
 * visible video tile (100–400 ms each on the reference device). The poster this
 * decoder produces is exactly the expensive part, so it is written here and
 * read back before touching the retriever.
 *
 * Every read and write is best-effort: a cache failure falls through to a live
 * decode and never surfaces to the caller. Writes go to a per-writer temp file
 * and are renamed into place, so concurrent decoders of the same key cannot
 * observe a partial JPEG; losing a rename race is harmless because both writers
 * stored the same frame.
 */
internal object VideoPosterCache {

    /** The cached poster for [key], or null on a miss or any cache failure. */
    fun get(context: Context, key: String): Bitmap? = runCatching {
        val file = File(posterDirectory(context), key)
        if (!file.isFile) return@runCatching null
        BitmapFactory.decodeFile(file.absolutePath)
    }.getOrNull()

    /** Stores [bitmap] under [key], then trims the cache back inside its caps. */
    fun put(context: Context, key: String, bitmap: Bitmap) {
        runCatching {
            val directory = posterDirectory(context)
            directory.mkdirs()
            val temp = File.createTempFile(key, POSTER_TEMP_SUFFIX, directory)
            try {
                temp.outputStream().use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, POSTER_JPEG_QUALITY, out)) {
                        throw IOException("JPEG encode failed for $key")
                    }
                }
                val target = File(directory, key)
                // Same-directory rename is atomic on the platforms this runs on;
                // some filesystems refuse an existing target, so drop and retry.
                if (!temp.renameTo(target)) {
                    target.delete()
                    if (!temp.renameTo(target)) throw IOException("Cannot store poster $key")
                }
            } finally {
                temp.delete()
            }
            trim(directory)
        }
    }

    private fun posterDirectory(context: Context): File =
        File(context.cacheDir, POSTER_DIRECTORY)

    private fun trim(directory: File) {
        val files = directory.listFiles()?.filter {
            it.isFile && !it.name.endsWith(POSTER_TEMP_SUFFIX)
        } ?: return
        if (files.size <= POSTER_MAX_FILES && files.sumOf { it.length() } <= POSTER_MAX_BYTES) return
        val oldestFirst = files.sortedBy { it.lastModified() }
        val remove = posterEvictionCount(
            oldestFirst.map { it.length() },
            POSTER_MAX_FILES,
            POSTER_MAX_BYTES,
        )
        oldestFirst.take(remove).forEach { runCatching { it.delete() } }
    }
}
