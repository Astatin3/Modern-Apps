package dev.astatin3.ma.gallery.domain

/** Prefix of the synthetic id a MediaStore-folded burst carries (`burst:<folder>`). */
const val MEDIA_BURST_PREFIX = "burst:"

/** A burst frame: exactly four digits plus a still-image extension. */
val BURST_FRAME = Regex("""^\d{4}\.(png|jpe?g|webp|avif)$""")

/** Frame index encoded by [name], or null when [name] is not a burst frame. */
fun burstFrameIndex(name: String): Int? = if (BURST_FRAME.matches(name)) name.substring(0, 4).toIntOrNull() else null

/**
 * True when [frames] contains at least two burst frames numbered contiguously
 * from 0. Directory listing order is irrelevant; duplicates or gaps fail.
 */
fun isBurst(frames: List<String>): Boolean {
    if (frames.size < 2) return false
    val indexes = frames.map { burstFrameIndex(it) ?: return false }
    return indexes.sorted() == indexes.indices.toList()
}

/** Clamps [cover] into `0 until frameCount`, defaulting to frame 0. */
fun clampCover(
    cover: Int?,
    frameCount: Int,
): Int {
    if (frameCount <= 0) return 0
    return (cover ?: 0).coerceIn(0, frameCount - 1)
}
