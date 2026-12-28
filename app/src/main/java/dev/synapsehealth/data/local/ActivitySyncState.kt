package dev.synapsehealth.data.local

import android.content.Context
import dev.synapsehealth.domain.ActivitySyncProgress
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

class ActivitySyncState(context: Context) : ActivitySyncProgress {
    private val preferences = context.applicationContext.getSharedPreferences("activity_sync", Context.MODE_PRIVATE)

    override fun readNextDay(): LocalDate? {
        if (preferences.getInt("schema_version", 1) < CURRENT_SCHEMA_VERSION) return null
        return preferences.getString("next_day", null)?.let(LocalDate::parse)
    }

    override fun saveNextDay(day: LocalDate) {
        check(
            preferences.edit()
                .putInt("schema_version", CURRENT_SCHEMA_VERSION)
                .putString("next_day", day.toString())
                .commit(),
        )
    }

    @Synchronized
    override fun reserveVersion(): Long {
        val version = maxOf(System.currentTimeMillis(), preferences.getLong("version", 0) + 1)
        check(preferences.edit().putLong("version", version).commit())
        return version
    }

    fun readDateRange(defaultEnd: LocalDate): Pair<LocalDate, LocalDate> {
        val savedStart = preferences.getString("range_start", null)?.let(LocalDate::parse)
        val savedEnd = preferences.getString("range_end", null)?.let(LocalDate::parse)
        return clampSyncDateRange(savedStart, savedEnd, defaultEnd)
    }

    fun saveDateRange(start: LocalDate, end: LocalDate) {
        require(!start.isAfter(end))
        check(
            preferences.edit()
                .putString("range_start", start.toString())
                .putString("range_end", end.toString())
                .remove("next_day")
                .commit(),
        )
    }

    fun saveLatestRecord(record: LatestSyncRecord) {
        preferences.edit().putString("latest_record", encodeLatestSyncRecord(record)).apply()
    }

    fun readLatestRecord(): LatestSyncRecord? =
        decodeLatestSyncRecord(preferences.getString("latest_record", null))

    override fun readSyncedFingerprints(): Map<Long, String> {
        if (preferences.getInt("schema_version", 1) < CURRENT_SCHEMA_VERSION) return emptyMap()
        val raw = preferences.getString("synced_fingerprints", null) ?: return emptyMap()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split('\t', limit = 2)
                val id = parts.getOrNull(0)?.toLongOrNull()
                val fp = parts.getOrNull(1)
                if (id != null && fp != null) id to fp else null
            }
            .toMap()
    }

    override fun saveSyncedFingerprints(fingerprints: Map<Long, String>) {
        val trimmed = fingerprints.entries.sortedByDescending { it.key }.take(MAX_STORED_FINGERPRINTS)
        val encoded = trimmed.joinToString("\n") { (id, fp) -> "$id\t$fp" }
        preferences.edit().putString("synced_fingerprints", encoded).apply()
    }

    private companion object {
        const val CURRENT_SCHEMA_VERSION = 2
        const val MAX_STORED_FINGERPRINTS = 200
    }
}
