package dev.garminhealthsync.data.local

import android.content.Context
import dev.garminhealthsync.domain.WellnessSyncProgress
import java.time.LocalDate

class WellnessSyncState(context: Context) : WellnessSyncProgress {
    private val preferences = context.applicationContext.getSharedPreferences("wellness_sync", Context.MODE_PRIVATE)

    override fun readNextDay(): LocalDate? = preferences.getString("next_day", null)?.let(LocalDate::parse)

    override fun saveNextDay(day: LocalDate) {
        check(preferences.edit().putString("next_day", day.toString()).commit())
    }

    fun clearCursor() {
        check(preferences.edit().remove("next_day").commit())
    }

    @Synchronized
    override fun reserveVersion(): Long {
        val version = maxOf(System.currentTimeMillis(), preferences.getLong("version", 0) + 1)
        check(preferences.edit().putLong("version", version).commit())
        return version
    }
}
