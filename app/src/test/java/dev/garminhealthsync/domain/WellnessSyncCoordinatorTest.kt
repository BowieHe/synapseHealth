package dev.garminhealthsync.domain

import dev.garminhealthsync.data.garmin.GarminDailyHeartRate
import dev.garminhealthsync.data.garmin.GarminDailySpO2
import dev.garminhealthsync.data.garmin.GarminSleepSummary
import dev.garminhealthsync.data.garmin.GarminSpO2Sample
import dev.garminhealthsync.data.garmin.GarminWeightEntry
import dev.garminhealthsync.data.healthconnect.GarminHeartRateSample
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class WellnessSyncCoordinatorTest {
    @Test
    fun `syncs sleep heart rate spo2 and weight across range and advances cursor`() = runBlocking {
        val state = FakeProgress()
        val hrDates = mutableListOf<LocalDate>()
        val spo2Dates = mutableListOf<LocalDate>()
        var totalRecordsWritten = 0

        val coordinator = WellnessSyncCoordinator(
            sleepSource = { _, _ ->
                listOf(
                    GarminSleepSummary(
                        calendarDate = LocalDate.parse("2026-03-09"),
                        start = Instant.parse("2026-03-08T15:00:00Z"),
                        end = Instant.parse("2026-03-08T22:00:00Z"),
                        localStart = Instant.parse("2026-03-08T23:00:00Z"),
                        deepSeconds = 5400,
                        lightSeconds = 12000,
                        remSeconds = 4200,
                        awakeSeconds = 600,
                        naps = emptyList(),
                    ),
                )
            },
            heartRateSource = { day ->
                hrDates.add(day)
                if (day == LocalDate.parse("2026-03-09")) {
                    GarminDailyHeartRate(
                        calendarDate = day,
                        samples = listOf(
                            GarminHeartRateSample(Instant.parse("2026-03-08T16:00:00Z"), 60L),
                            GarminHeartRateSample(Instant.parse("2026-03-08T16:02:00Z"), 58L),
                        ),
                        zoneOffset = ZoneOffset.ofHours(8),
                    )
                } else {
                    null
                }
            },
            spo2Source = { day ->
                spo2Dates.add(day)
                if (day == LocalDate.parse("2026-03-09")) {
                    GarminDailySpO2(
                        calendarDate = day,
                        samples = listOf(GarminSpO2Sample(Instant.parse("2026-03-08T18:00:00Z"), 97.0)),
                        zoneOffset = ZoneOffset.ofHours(8),
                    )
                } else {
                    null
                }
            },
            weightSource = { _, _ ->
                listOf(
                    GarminWeightEntry(
                        time = Instant.parse("2026-03-09T00:00:00Z"),
                        weightGrams = 70000.0,
                        bodyFatPercent = 17.5,
                        zoneOffset = ZoneOffset.ofHours(8),
                    ),
                )
            },
            sink = { records -> totalRecordsWritten += records.size },
            progress = state,
        )

        val summary = coordinator.sync(
            start = LocalDate.parse("2026-03-08"),
            endInclusive = LocalDate.parse("2026-03-09"),
            zone = ZoneId.of("Asia/Shanghai"),
        )

        assertEquals(1, summary.sleepSessions)
        assertEquals(1, summary.heartRateDays)
        assertEquals(1, summary.spo2Readings)
        assertEquals(1, summary.weightEntries)
        assertEquals(listOf(LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-09")), hrDates)
        assertEquals(listOf(LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-09")), spo2Dates)
        assertEquals(5, totalRecordsWritten) // 1 sleep + 1 daily hr + 1 spo2 + 1 weight + 1 body fat
        assertEquals(LocalDate.parse("2026-03-10"), state.nextDay)
    }

    private class FakeProgress : WellnessSyncProgress {
        var nextDay: LocalDate? = null
        var version = 0L
        override fun readNextDay(): LocalDate? = nextDay
        override fun saveNextDay(day: LocalDate) { nextDay = day }
        override fun reserveVersion(): Long = ++version
    }
}
