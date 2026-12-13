package dev.astatin3.ma.gallery.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A parsed `mgal.motion` sidecar next to a structured-motion `.mp4`.
 *
 * [raw] keeps every key, including ones this version does not know, so
 * [withCover] can patch `coverMs` without dropping the rest of the document.
 */
data class MotionSidecar(
    val still: String?,
    val coverMs: Long?,
    val capturedAt: String?,
    val raw: JsonObject,
) {
    /** Serializes [raw] with `coverMs` replaced, preserving all other keys verbatim. */
    fun withCover(coverMs: Long): String = JsonObject(raw + ("coverMs" to JsonPrimitive(coverMs))).toString()

    /** Parsing entry point for `mgal.motion` sidecars. */
    companion object {
        /** Parses [text], or null for malformed JSON, another format, or version > 1. */
        fun parse(text: String): MotionSidecar? {
            val json =
                runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
                    ?: return null
            if (json.stringField("format") != "mgal.motion") return null
            if ((json.intField("version") ?: 0) > 1) return null
            return MotionSidecar(
                still = json.stringField("still"),
                coverMs = json.longField("coverMs"),
                capturedAt = json.stringField("capturedAt"),
                raw = json,
            )
        }
    }
}

/** String value of [key] when it is a JSON string, else null. */
internal fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Long value of [key] when it parses as an integer, else null. */
internal fun JsonObject.longField(key: String): Long? = (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

/** Int value of [key] when it parses as an integer, else null. */
internal fun JsonObject.intField(key: String): Int? = (this[key] as? JsonPrimitive)?.content?.toIntOrNull()
