package dev.astatin3.ma.gallery.intents

import android.content.Intent
import android.net.Uri

/**
 * Entry point for another app's open-with action: validates an
 * [`ACTION_VIEW`][Intent.ACTION_VIEW] intent and extracts its media target.
 */
object ViewMediaIntent {
    /** The request [intent] carries, or null when it is not an image/video VIEW. */
    fun from(intent: Intent?): ViewMediaRequest? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        val uri = intent.data ?: return null
        val scheme = uri.scheme ?: return null
        if (!scheme.equals("content", ignoreCase = true) &&
            !scheme.equals("file", ignoreCase = true)
        ) {
            return null
        }
        val type = intent.type
        if (!type.isNullOrEmpty() &&
            !type.startsWith("image/", ignoreCase = true) &&
            !type.startsWith("video/", ignoreCase = true)
        ) {
            return null
        }
        return ViewMediaRequest(uri, mediaId = mediaId(uri))
    }

    /**
     * MediaStore's `_id` from a `content://media/...` URI, or null when the
     * authority or path segment does not name a MediaStore row.
     */
    private fun mediaId(uri: Uri): String? {
        if (!uri.authority.equals("media", ignoreCase = true)) return null
        val segment = uri.lastPathSegment ?: return null
        return segment.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    }
}

/**
 * A validated VIEW request for one image or video.
 *
 * [mediaId] is the MediaStore row id when [uri] is a `content://media/...`
 * URI whose last path segment is numeric. Other providers and `file://` URIs
 * leave it null and are matched to a library item by file name instead.
 */
data class ViewMediaRequest(
    val uri: Uri,
    val mediaId: String?,
)
