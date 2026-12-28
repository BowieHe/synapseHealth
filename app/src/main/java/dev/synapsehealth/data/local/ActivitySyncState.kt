package dev.synapsehealth.data.local

import java.time.LocalDate

const val MAX_SYNC_DAYS: Long = 30L

data class LatestSyncRecord(
    val title: String,
    val summary: String,
    val details: List<String>,
)

fun encodeLatestSyncRecord(record: LatestSyncRecord): String {
    val lines = buildList {
        add(record.title.replace("\n", " "))
        add(record.summary.replace("\n", " "))
        record.details.forEach { add(it.replace("\n", " ")) }
    }
    return lines.joinToString("\n")
}

fun decodeLatestSyncRecord(raw: String?): LatestSyncRecord? {
    if (raw.isNullOrBlank()) return null
    val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.size < 2) return null
    return LatestSyncRecord(
        title = lines[0],
        summary = lines[1],
        details = lines.drop(2),
    )
}

fun clampSyncDateRange(savedStart: LocalDate?, savedEnd: LocalDate?, today: LocalDate): Pair<LocalDate, LocalDate> {
    val earliest = today.minusDays(MAX_SYNC_DAYS)
    val end = (savedEnd ?: today).coerceAtMost(today).coerceAtLeast(earliest)
    val start = (savedStart ?: earliest).coerceAtLeast(earliest)
    return if (start.isAfter(end)) end to end else start to end
}

fun resolveIncrementalOuterRange(today: LocalDate): Pair<LocalDate, LocalDate> =
    today.minusDays(MAX_SYNC_DAYS) to today

fun resolveBackfillRange(days: Int, today: LocalDate): Pair<LocalDate, LocalDate> {
    val clamped = days.coerceIn(1, MAX_SYNC_DAYS.toInt())
    return today.minusDays((clamped - 1).toLong()) to today
}
