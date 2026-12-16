package dev.astatin3.ma.gallery.ui

/**
 * Clip position for a scrubber or key-frame slider readout.
 *
 * A motion clip is often under a second long, so a whole-second `m:ss` would
 * read "0:00" for every position it has: clips shorter than
 * [SUBSECOND_CLIP_MILLIS] show hundredths of a second instead. Longer clips use
 * the compact `m:ss`.
 */
internal fun formatClipTime(ms: Long): String {
    val clamped = ms.coerceAtLeast(0L)
    if (clamped < SUBSECOND_CLIP_MILLIS) {
        val hundredths = (clamped % MILLIS_PER_SECOND) / MILLIS_PER_HUNDREDTH
        return "${clamped / MILLIS_PER_SECOND}.${hundredths.toString().padStart(2, '0')} s"
    }
    val totalSeconds = clamped / MILLIS_PER_SECOND
    return "${totalSeconds / SECONDS_PER_MINUTE}:${
        (totalSeconds % SECONDS_PER_MINUTE).toString().padStart(2, '0')
    }"
}

private const val SUBSECOND_CLIP_MILLIS = 10_000L
private const val MILLIS_PER_SECOND = 1000L
private const val MILLIS_PER_HUNDREDTH = 10L
private const val SECONDS_PER_MINUTE = 60L
