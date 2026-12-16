package dev.astatin3.ma.gallery.domain

/**
 * Chooses the cover position (ms) for [item].
 *
 * Priority is sidecar, then the app database, then the value discovered with
 * the item, then the camera's key frame from the file
 * ([GalleryItem.keyFrameMs]), then 0 — a user choice always beats the camera's
 * default. The result is clamped into `0..durationMs` when the duration is
 * known; otherwise only negatives are dropped, so a stored cover survives
 * snapshot discovery before the clip has been probed.
 */
fun coverMs(
    item: GalleryItem,
    sidecarCover: Long?,
    dbCover: Long?,
): Long {
    val chosen = sidecarCover ?: dbCover ?: item.coverMs ?: item.keyFrameMs ?: 0L
    val duration = item.durationMs
    return if (duration != null) chosen.coerceIn(0L, duration) else chosen.coerceAtLeast(0L)
}

/**
 * Sidecar file that stores [item]'s cover, or null when the choice lives only in
 * the app database.
 *
 * Structured motion writes `<base>.json` next to the clip; a SAF burst writes
 * `meta.json` inside its directory. Classic XMP motion photos and
 * MediaStore-folded bursts are never rewritten, so their cover stays in the
 * app database.
 */
fun coverSidecarName(item: GalleryItem): String? =
    when {
        // A MediaStore-folded burst is indexed from MediaStore, not its folder,
        // so its cover has to live in the app database.
        item.kind == Kind.BURST && item.id.startsWith(MEDIA_BURST_PREFIX) -> null
        item.kind == Kind.BURST -> "meta.json"
        item.kind == Kind.MOTION -> "${item.name.substringBeforeLast('.', item.name)}.json"
        else -> null
    }
