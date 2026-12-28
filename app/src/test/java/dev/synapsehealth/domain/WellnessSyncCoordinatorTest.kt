package dev.synapsehealth.domain

import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import dev.synapsehealth.data.garmin.GarminDailyHeartRate
import dev.synapsehealth.data.garmin.GarminHrvEntry
import dev.synapsehealth.data.garmin.GarminHydrationEntry
import dev.synapsehealth.data.garmin.GarminSleepSummary
import dev.synapsehealth.data.garmin.GarminVo2MaxEntry
import dev.synapsehealth.data.garmin.GarminWeightEntry
import dev.synapsehealth.data.local.GarminDailySummary
import java.time.Instant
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

    @Test
    fun `tracks actual incremental window supports ignoreCursor and emits daily summaries`() = runBlocking {
        val progress = FakeProgress()
        val summaries = linkedMapOf<LocalDate, GarminDailySummary>()
        val sleepStart = Instant.parse("2026-03-09T15:00:00Z")
        val sleepEnd = Instant.parse("2026-03-09T23:00:00Z")
        val day = LocalDate.parse("2026-03-10")
        val coordinator = WellnessSyncCoordinator(
            sleepSource = { _, _ ->
                listOf(
                    GarminSleepSummary(
                        calendarDate = day,
                        start = sleepStart,
                        end = sleepEnd,
                        localStart = sleepStart.plusSeconds(8 * 3600L),
                        deepSeconds = 5400,
                        lightSeconds = 14400,
                        remSeconds = 4800,
                        awakeSeconds = 900,
                        naps = emptyList(),
                    ),
                )
            },
            heartRateSource = { d ->
                if (d == day) GarminDailyHeartRate(d, emptyList(), ZoneOffset.ofHours(8), restingHeartRate = 52L) else null
            },
            spo2Source = { null },
            weightSource = { _, _ ->
                listOf(
                    GarminWeightEntry(
                        time = Instant.parse("2026-03-10T01:00:00Z"),
                        weightGrams = 70_200.0,
                        bodyFatPercent = 18.6,
                        zoneOffset = ZoneOffset.ofHours(8),
                    ),
                )
            },
            vo2MaxSource = { _, _ -> listOf(GarminVo2MaxEntry(day, 50.2, "RUNNING")) },
            hrvSource = { _, _ -> listOf(GarminHrvEntry(day, 66.0)) },
            hydrationSource = { _, _ -> listOf(GarminHydrationEntry(day, 2100.0)) },
            sink = {},
            progress = progress,
        )

        val start = LocalDate.parse("2026-03-01")
        val first = coordinator.sync(
            start,
            day,
            ZoneId.of("Asia/Shanghai"),
            onDailySummary = { item ->
                val prev = summaries[item.calendarDate]
                summaries[item.calendarDate] = prev?.mergeWith(item) ?: item
            },
        )
        assertEquals(start, first.actualStart)
        assertEquals(day, first.actualEnd)

        val captured = summaries[day]!!
        assertEquals(sleepStart.toEpochMilli(), captured.sleepStartEpochMs)
        assertEquals(5400, captured.sleepDeepSec)
        assertEquals(52L, captured.restingHrBpm)
        assertEquals(50.2, captured.vo2Max!!, 0.01)
        assertEquals(66.0, captured.hrvLastNightAvgMs!!, 0.01)
        assertEquals(2100.0, captured.hydrationMl!!, 0.01)
        assertEquals(70_200.0, captured.weightGrams!!, 0.01)
        assertEquals(18.6, captured.bodyFatPercent!!, 0.01)

        val incremental = coordinator.sync(start, day, ZoneId.of("Asia/Shanghai"))
        assertEquals(LocalDate.parse("2026-03-09"), incremental.actualStart)
        assertEquals(day, incremental.actualEnd)

        val backfill = coordinator.sync(start, day, ZoneId.of("Asia/Shanghai"), ignoreCursor = true)
        assertEquals(start, backfill.actualStart)
        assertEquals(day, backfill.actualEnd)
    }
}
