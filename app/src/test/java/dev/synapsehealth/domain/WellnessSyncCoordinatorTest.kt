package dev.synapsehealth.domain

import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import dev.synapsehealth.data.garmin.GarminDailyHeartRate
import dev.synapsehealth.data.garmin.GarminHrvEntry
import dev.synapsehealth.data.garmin.GarminHydrationEntry
import dev.synapsehealth.data.garmin.GarminVo2MaxEntry
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class WellnessSyncCoordinatorTest {
    private class FakeProgress : WellnessSyncProgress {
        private var nextDay: LocalDate? = null
        private var version = 0L
        override fun readNextDay(): LocalDate? = nextDay
        override fun saveNextDay(day: LocalDate) {
            nextDay = day
        }
        override fun reserveVersion(): Long = ++version
    }

    @Test
    fun `syncs resting hr vo2 max hrv hydration and handles empty optional sources gracefully`() = runBlocking {
        val written = mutableListOf<Record>()
        val day = LocalDate.parse("2026-03-09")
        val coordinator = WellnessSyncCoordinator(
            sleepSource = { _, _ -> emptyList() },
            heartRateSource = { date ->
                GarminDailyHeartRate(
                    calendarDate = date,
                    samples = emptyList(),
                    zoneOffset = ZoneOffset.ofHours(8),
                    restingHeartRate = 55L,
                )
            },
            spo2Source = { null },
            weightSource = { _, _ -> emptyList() },
            vo2MaxSource = { _, _ -> listOf(GarminVo2MaxEntry(day, 49.0, "RUNNING")) },
            hrvSource = { _, _ -> listOf(GarminHrvEntry(day, 62.0)) },
            hydrationSource = { _, _ -> listOf(GarminHydrationEntry(day, 1800.0)) },
            sink = { written.addAll(it) },
            progress = FakeProgress(),
        )

        val summary = coordinator.sync(day, day, ZoneId.of("Asia/Shanghai"))

        assertEquals(1, written.filterIsInstance<RestingHeartRateRecord>().size)
        assertEquals(1, written.filterIsInstance<Vo2MaxRecord>().size)
        assertEquals(1, written.filterIsInstance<HeartRateVariabilityRmssdRecord>().size)
        assertEquals(1, written.filterIsInstance<HydrationRecord>().size)
        assertEquals(1, summary.restingHrDays)
        assertEquals(1, summary.vo2MaxEntries)
        assertEquals(1, summary.hrvDays)
        assertEquals(1, summary.hydrationDays)
    }

    @Test
    fun `handles empty vo2 hrv and hydration sources without error`() = runBlocking {
        val written = mutableListOf<Record>()
        val day = LocalDate.parse("2026-03-09")
        val coordinator = WellnessSyncCoordinator(
            sleepSource = { _, _ -> emptyList() },
            heartRateSource = { null },
            spo2Source = { null },
            weightSource = { _, _ -> emptyList() },
            vo2MaxSource = { _, _ -> emptyList() },
            hrvSource = { _, _ -> emptyList() },
            hydrationSource = { _, _ -> emptyList() },
            sink = { written.addAll(it) },
            progress = FakeProgress(),
        )

        val summary = coordinator.sync(day, day, ZoneId.of("Asia/Shanghai"))

        assertEquals(0, written.size)
        assertEquals(0, summary.vo2MaxEntries)
        assertEquals(0, summary.hrvDays)
        assertEquals(0, summary.hydrationDays)
    }
}
