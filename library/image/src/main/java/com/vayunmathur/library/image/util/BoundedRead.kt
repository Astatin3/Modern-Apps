package com.vayunmathur.library.image.util

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

private const val READ_CHUNK_BYTES = 16 * 1024

/** Thrown by [readBounded] once a stream proves longer than the caller's cap. */
class PayloadTooLargeException(val size: Long) :
    IOException("payload is at least $size bytes")

/**
 * Reads at most [maxBytes] bytes, refusing to buffer a larger stream.
 *
 * The image pipeline used to `readBytes()` a local file whenever the streaming
 * decoder refused it, so one unsupported container meant the whole file landed
 * in one array: a 1.07 GB video take OOM'd a 268 MB heap (gallery #0023).
 * Callers cannot know the length of a content-provider stream up front, so the
 * cap is enforced while reading; [PayloadTooLargeException.size] reports what
 * was seen so the failure names the real payload.
 */
internal fun InputStream.readBounded(maxBytes: Int): ByteArray {
    require(maxBytes > 0) { "maxBytes must be positive" }
    val out = ByteArrayOutputStream(minOf(maxBytes, READ_CHUNK_BYTES))
    val buffer = ByteArray(READ_CHUNK_BYTES)
    var total = 0
    while (true) {
        val read = read(buffer)
        if (read < 0) return out.toByteArray()
        total += read
        if (total > maxBytes) throw PayloadTooLargeException(total.toLong())
        out.write(buffer, 0, read)
    }
}
