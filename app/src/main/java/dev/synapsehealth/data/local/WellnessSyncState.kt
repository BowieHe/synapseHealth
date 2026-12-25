package dev.synapsehealth.data.local

import android.content.Context
import dev.synapsehealth.domain.WellnessSyncProgress
import java.time.LocalDate

class WellnessSyncState(context: Context) : WellnessSyncProgress {
    private val preferences = context.applicationContext.getSharedPreferences("wellness_sync", Context.MODE_PRIVATE)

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

    fun clearCursor() {
        check(preferences.edit().remove("next_day").commit())
    }

    @Synchronized
    override fun reserveVersion(): Long {
        val version = maxOf(System.currentTimeMillis(), preferences.getLong("version", 0) + 1)
        check(preferences.edit().putLong("version", version).commit())
        return version
    }

    private companion object {
        // Bump to re-fetch wellness history after mapping changes (v2: write sleep stage segments).
        const val CURRENT_SCHEMA_VERSION = 2
    }
}
