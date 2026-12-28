package dev.synapsehealth.data.local

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalStoreContractsTest {
    @Test
    fun `mergeWith preserves previously captured non-null metrics when partial update arrives`() {
        val date = LocalDate.parse("2026-12-28")
        val initial = GarminDailySummary(
            calendarDate = date,
            steps = 8420L,
            restingHrBpm = 54L,
            updatedAtEpochMs = 1_000L,
        )
        val sleepUpdate = GarminDailySummary(
            calendarDate = date,
            sleepStartEpochMs = 10_000L,
            sleepEndEpochMs = 38_800L,
            sleepDeepSec = 5400,
            sleepLightSec = 14400,
            sleepRemSec = 4800,
            sleepAwakeSec = 900,
            restingHrBpm = 53L,
            updatedAtEpochMs = 2_000L,
        )

        val merged = initial.mergeWith(sleepUpdate)

        assertEquals(date, merged.calendarDate)
        assertEquals(8420L, merged.steps)
        assertEquals(53L, merged.restingHrBpm)
        assertEquals(10_000L, merged.sleepStartEpochMs)
        assertEquals(38_800L, merged.sleepEndEpochMs)
        assertEquals(5400, merged.sleepDeepSec)
        assertEquals(14400, merged.sleepLightSec)
        assertEquals(4800, merged.sleepRemSec)
        assertEquals(900, merged.sleepAwakeSec)
        assertEquals(2_000L, merged.updatedAtEpochMs)
    }

    @Test
    fun `SyncRunFormatter formats exact hour-minute timestamp and actual incremental range`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val finishedAt = Instant.parse("2026-12-28T02:05:00Z").toEpochMilli() // 10:05 +08:00
        val run = SyncRunRecord(
            finishedAtEpochMs = finishedAt,
            triggerType = SyncTrigger.AUTO,
            actualStartDate = LocalDate.parse("2026-12-27"),
            actualEndDate = LocalDate.parse("2026-12-28"),
            stepsDays = 3,
            activitiesFetched = 1,
            activitiesWritten = 1,
            skippedTypes = emptySet(),
            sleepSessions = 2,
            heartRateDays = 2,
            spo2Readings = 12,
            weightEntries = 1,
        )

        val title = SyncRunFormatter.formatTimestampTitle("最近同步", finishedAt, zone)
        val zhRange = SyncRunFormatter.formatRangeLine(run, zone, "增量", rangeSeparator = "至", openParen = "（", closeParen = "）")
        val enRange = SyncRunFormatter.formatRangeLine(run, zone, "Incremental", rangeSeparator = "to", openParen = "(", closeParen = ")")

        assertEquals("最近同步 · 12-28 10:05", title)
        assertEquals("2026-12-27 至 2026-12-28 · 10:05（增量）", zhRange)
        assertEquals("2026-12-27 to 2026-12-28 · 10:05 (Incremental)", enRange)
    }

    @Test
    fun `mergeFromBackup does not overwrite newer non-null summary fields with older backup values`() {
        val date = LocalDate.parse("2026-12-28")
        val newerOnPhone = GarminDailySummary(
            calendarDate = date,
            steps = 12_000L,
            restingHrBpm = 53L,
            updatedAtEpochMs = 20_000L,
        )
        val olderBackup = GarminDailySummary(
            calendarDate = date,
            steps = 3_000L,
            sleepDeepSec = 5400,
            updatedAtEpochMs = 10_000L,
        )

        val merged = newerOnPhone.mergeFromBackup(olderBackup)

        assertEquals(12_000L, merged.steps)
        assertEquals(53L, merged.restingHrBpm)
        assertEquals(5400, merged.sleepDeepSec)
        assertEquals(20_000L, merged.updatedAtEpochMs)
    }
}
