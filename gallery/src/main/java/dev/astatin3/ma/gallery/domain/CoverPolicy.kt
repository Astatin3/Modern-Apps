package dev.astatin3.ma.gallery.domain

/**
 * Chooses the cover position (ms) for [item].
 *
 * Priority is sidecar, then the app database, then the value discovered with
 * the item, then 0. The result is clamped into `0..durationMs` (0 when the
 * duration is unknown).
 */
fun coverMs(
    item: GalleryItem,
    sidecarCover: Long?,
    dbCover: Long?,
): Long {
    val chosen = sidecarCover ?: dbCover ?: item.coverMs ?: 0L
    return chosen.coerceIn(0L, item.durationMs ?: 0L)
}
