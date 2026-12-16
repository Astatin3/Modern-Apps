package dev.astatin3.ma.gallery.domain

/** What an entry in the library actually is. */
enum class Kind { STILL, VIDEO, MOTION, BURST }

/**
 * One item in the gallery library.
 *
 * [id] is an opaque media/document id string (a MediaStore id or a SAF document
 * URI), never an `android.net.Uri` — this model stays platform-free. Burst
 * directories are represented by their directory id, with [frameCount] set and
 * [coverMs] carrying the chosen frame index; structured motion carries the
 * chosen cover time in milliseconds. Both are null when no choice is known.
 * [keyFrameMs] is the camera's own key-frame choice read from the clip's poster
 * box (the sharpest frame it picked at capture): a default shown until the user
 * picks a cover, never a user choice.
 */
data class GalleryItem(
    val id: String,
    val folderPath: String,
    val name: String,
    val kind: Kind,
    val sizeBytes: Long,
    val dateTakenMs: Long,
    val durationMs: Long?,
    val coverMs: Long?,
    val frameCount: Int?,
    val keyFrameMs: Long? = null,
)
