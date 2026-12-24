package dev.garminhealthsync.data.healthconnect

import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.WeightRecord
import dev.garminhealthsync.data.garmin.GarminDailyHeartRate
import dev.garminhealthsync.data.garmin.GarminDailySpO2
import dev.garminhealthsync.data.garmin.GarminSleepNap
import dev.garminhealthsync.data.garmin.GarminSleepSummary
import dev.garminhealthsync.data.garmin.GarminSpO2Sample
import dev.garminhealthsync.data.garmin.GarminWeightEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WellnessRecordMapperTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun `maps sleep session and naps with local offset and stage summary note`() {
        val sleepStart = Instant.parse("2026-03-08T15:00:00Z")
        val sleepEnd = Instant.parse("2026-03-08T22:30:00Z")
        val localStart = Instant.parse("2026-03-08T23:00:00Z")
        val summary = GarminSleepSummary(
            calendarDate = LocalDate.parse("2026-03-09"),
            start = sleepStart,
            end = sleepEnd,
            localStart = localStart,
            deepSeconds = 5400,
            lightSeconds = 14400,
            remSeconds = 4800,
            awakeSeconds = 900,
            naps = listOf(
                GarminSleepNap(
                    start = Instant.parse("2026-03-09T05:30:00Z"),
                    end = Instant.parse("2026-03-09T06:00:00Z"),
                    offsetMinutes = 480,
                ),
            ),
        )

        val records = WellnessRecordMapper.sleepToRecords(summary, version = 7L, fallbackZone = zone)

        assertEquals(2, records.size)
        val night = records[0]
        assertEquals(sleepStart, night.startTime)
        assertEquals(sleepEnd, night.endTime)
        assertEquals(ZoneOffset.ofHours(8), night.startZoneOffset)
        assertEquals("garmin-sleep-2026-03-09", night.metadata.clientRecordId)
        assertTrue(night.notes!!.contains("深睡"))
        assertTrue(night.notes!!.contains("REM"))

        val nap = records[1]
        assertEquals(ZoneOffset.ofHours(8), nap.startZoneOffset)
        assertTrue(nap.metadata.clientRecordId!!.startsWith("garmin-nap-2026-03-09-"))
    }

    @Test
    fun `maps daily heart rate sorting samples and handling single sample interval`() {
        val t1 = Instant.parse("2026-03-08T16:00:00Z")
        val daily = GarminDailyHeartRate(
            calendarDate = LocalDate.parse("2026-03-09"),
            samples = listOf(GarminHeartRateSample(t1, 60L)),
            zoneOffset = ZoneOffset.ofHours(8),
        )

        val record = WellnessRecordMapper.dailyHeartRateToRecord(daily, version = 9L, fallbackZone = zone)

        assertNotNull(record)
        assertEquals(t1, record!!.startTime)
        assertEquals(t1.plusSeconds(1), record.endTime)
        assertEquals(ZoneOffset.ofHours(8), record.startZoneOffset)
        assertEquals("garmin-daily-hr-2026-03-09", record.metadata.clientRecordId)
        assertEquals(1, record.samples.size)
    }

    @Test
    fun `maps spo2 readings and weight entries from grams to kilograms`() {
        val spo2Time = Instant.parse("2026-03-08T18:00:00Z")
        val spo2Records = WellnessRecordMapper.dailySpO2ToRecords(
            GarminDailySpO2(
                calendarDate = LocalDate.parse("2026-03-09"),
                samples = listOf(GarminSpO2Sample(spo2Time, 97.0), GarminSpO2Sample(spo2Time, 97.0)),
                zoneOffset = ZoneOffset.ofHours(8),
            ),
            version = 9L,
            fallbackZone = zone,
        )
        assertEquals(1, spo2Records.size)
        assertEquals(97.0, spo2Records[0].percentage.value, 0.01)
        assertEquals(ZoneOffset.ofHours(8), spo2Records[0].zoneOffset)

        val weightTime = Instant.parse("2026-03-09T00:00:00Z")
        val weightRecords = WellnessRecordMapper.weightsToRecords(
            listOf(GarminWeightEntry(weightTime, weightGrams = 72500.0, bodyFatPercent = 18.4, zoneOffset = ZoneOffset.ofHours(8))),
            version = 9L,
            fallbackZone = zone,
        )
        val weight = weightRecords.filterIsInstance<WeightRecord>().single()
        val bodyFat = weightRecords.filterIsInstance<BodyFatRecord>().single()
        assertEquals(72.5, weight.weight.inKilograms, 0.01)
        assertEquals(18.4, bodyFat.percentage.value, 0.01)
    }
}
