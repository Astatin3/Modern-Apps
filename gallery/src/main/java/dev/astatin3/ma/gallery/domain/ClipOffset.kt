package dev.astatin3.ma.gallery.domain

/**
 * Absolute start byte of a classic XMP motion photo's embedded clip.
 *
 * `MicroVideoOffset` is the trailer length counted back from the end of the
 * file, so the clip begins at `fileLength - microVideoOffset`. An offset that
 * is zero, negative, or at least the whole file is ignored (null).
 */
fun clipStart(
    fileLength: Long,
    microVideoOffset: Long,
): Long? =
    if (microVideoOffset > 0 && microVideoOffset < fileLength) {
        fileLength - microVideoOffset
    } else {
        null
    }
