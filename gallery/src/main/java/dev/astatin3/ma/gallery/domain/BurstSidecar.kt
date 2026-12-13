package dev.astatin3.ma.gallery.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A parsed `mgal.burst` `meta.json` inside a burst directory.
 *
 * [raw] preserves unknown keys so [withCover] rewrites only `cover`.
 */
data class BurstSidecar(
    val cover: Int?,
    val intervalMs: Long?,
    val capturedAt: String?,
    val raw: JsonObject,
) {
    /** Serializes [raw] with `cover` replaced, preserving all other keys verbatim. */
    fun withCover(cover: Int): String = JsonObject(raw + ("cover" to JsonPrimitive(cover))).toString()

    /** Parsing entry point for `mgal.burst` sidecars. */
    companion object {
        /** Parses [text], or null for malformed JSON, another format, or version > 1. */
        fun parse(text: String): BurstSidecar? {
            val json =
                runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
                    ?: return null
            if (json.stringField("format") != "mgal.burst") return null
            if ((json.intField("version") ?: 0) > 1) return null
            return BurstSidecar(
                cover = json.intField("cover"),
                intervalMs = json.longField("intervalMs"),
                capturedAt = json.stringField("capturedAt"),
                raw = json,
            )
        }
    }
}
