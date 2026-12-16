package dev.astatin3.ma.gallery.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Timeline section granularity. */
enum class Grouping { ALL, MONTHS, YEARS }

/** A timeline section: [key] is the local start-of-period instant in epoch ms. */
data class Section(
    val key: Long,
    val items: List<GalleryItem>,
)

/**
 * Buckets [items] into day ([Grouping.ALL]), month, or year sections in the
 * zone described by [zoneOffsetSeconds]. Items and sections run oldest first,
 * so the timeline reads top to bottom into the newest item; empty input yields
 * an empty list.
 */
fun sections(
    items: List<GalleryItem>,
    grouping: Grouping,
    zoneOffsetSeconds: Int,
): List<Section> {
    if (items.isEmpty()) return emptyList()
    val offset = ZoneOffset.ofTotalSeconds(zoneOffsetSeconds)
    val buckets = LinkedHashMap<Long, MutableList<GalleryItem>>()
    for (item in items.sortedBy { it.dateTakenMs }) {
        buckets.getOrPut(sectionStart(item.dateTakenMs, grouping, offset)) { mutableListOf() }.add(item)
    }
    return buckets.map { Section(it.key, it.value) }.sortedBy { it.key }
}

private fun sectionStart(
    epochMs: Long,
    grouping: Grouping,
    offset: ZoneOffset,
): Long {
    val local = Instant.ofEpochMilli(epochMs).atOffset(offset).toLocalDate()
    val start: LocalDate =
        when (grouping) {
            Grouping.ALL -> local
            Grouping.MONTHS -> local.withDayOfMonth(1)
            Grouping.YEARS -> local.withDayOfYear(1)
        }
    return start.atStartOfDay().toInstant(offset).toEpochMilli()
}
