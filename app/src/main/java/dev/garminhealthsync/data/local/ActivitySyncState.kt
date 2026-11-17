package dev.garminhealthsync.data.local

import android.content.Context
import dev.garminhealthsync.domain.ActivitySyncProgress
import java.time.LocalDate

class ActivitySyncState(context: Context) : ActivitySyncProgress {
    private val preferences = context.applicationContext.getSharedPreferences("activity_sync", Context.MODE_PRIVATE)

    override fun readNextDay(): LocalDate? = preferences.getString("next_day", null)?.let(LocalDate::parse)

    override fun saveNextDay(day: LocalDate) {
        check(preferences.edit().putString("next_day", day.toString()).commit())
    }

    @Synchronized
    override fun reserveVersion(): Long {
        val version = maxOf(System.currentTimeMillis(), preferences.getLong("version", 0) + 1)
        check(preferences.edit().putLong("version", version).commit())
        return version
    }

    fun readDateRange(defaultEnd: LocalDate): Pair<LocalDate, LocalDate> {
        val start = preferences.getString("range_start", null)?.let(LocalDate::parse) ?: defaultEnd.minusYears(1)
        val end = preferences.getString("range_end", null)?.let(LocalDate::parse) ?: defaultEnd
        return if (start.isAfter(end)) end to end else start to end
    }

    fun saveDateRange(start: LocalDate, end: LocalDate) {
        require(!start.isAfter(end))
        check(
            preferences.edit()
                .putString("range_start", start.toString())
                .putString("range_end", end.toString())
                .commit(),
        )
    }

    fun appendEvent(title: String, detail: String) {
        val existing = readEvents().take(7)
        val updated = listOf(title to detail) + existing
        val serialized = updated.joinToString("\n") { (t, d) -> "${t.replace("\n", " ")}\t${d.replace("\n", " ")}" }
        preferences.edit().putString("events", serialized).apply()
    }

    fun readEvents(): List<Pair<String, String>> {
        val raw = preferences.getString("events", null) ?: return emptyList()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split('\t', limit = 2)
                if (parts.size == 2) parts[0] to parts[1] else null
            }
            .toList()
    }
}
