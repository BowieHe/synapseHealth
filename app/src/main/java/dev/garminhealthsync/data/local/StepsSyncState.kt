package dev.garminhealthsync.data.local

import android.content.Context
import dev.garminhealthsync.domain.StepsSyncProgress
import java.time.LocalDate

class StepsSyncState(context: Context) : StepsSyncProgress {
    private val preferences = context.applicationContext.getSharedPreferences("steps_sync", Context.MODE_PRIVATE)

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

    fun lastSuccess(): Long = preferences.getLong("last_success", 0)

    fun markSuccess() {
        check(preferences.edit().putLong("last_success", System.currentTimeMillis()).commit())
    }
}