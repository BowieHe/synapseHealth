package dev.synapsehealth.data.healthconnect

import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import dev.synapsehealth.data.garmin.GarminDailyHeartRate
import dev.synapsehealth.data.garmin.GarminDailySpO2
import dev.synapsehealth.data.garmin.GarminHrvEntry
import dev.synapsehealth.data.garmin.GarminHydrationEntry
import dev.synapsehealth.data.garmin.GarminSleepNap
import dev.synapsehealth.data.garmin.GarminSleepSummary
import dev.synapsehealth.data.garmin.GarminSpO2Sample
import dev.synapsehealth.data.garmin.GarminVo2MaxEntry
import dev.synapsehealth.data.garmin.GarminWeightEntry
import java.time.Duration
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

        val stageSeconds = night.stages.groupBy({ it.stage }) { Duration.between(it.startTime, it.endTime).seconds }
        assertEquals(5400L, stageSeconds.getValue(SleepSessionRecord.STAGE_TYPE_DEEP).sum())
        assertEquals(14400L, stageSeconds.getValue(SleepSessionRecord.STAGE_TYPE_LIGHT).sum())
        assertEquals(4800L, stageSeconds.getValue(SleepSessionRecord.STAGE_TYPE_REM).sum())
        assertEquals(900L, stageSeconds.getValue(SleepSessionRecord.STAGE_TYPE_AWAKE).sum())
        assertEquals(sleepStart, night.stages.first().startTime)
        assertTrue(night.stages.all { !it.startTime.isBefore(sleepStart) && !it.endTime.isAfter(sleepEnd) })
        night.stages.zipWithNext().forEach { (first, second) ->
            assertTrue(!second.startTime.isBefore(first.endTime))
        }

        val nap = records[1]
        assertEquals(ZoneOffset.ofHours(8), nap.startZoneOffset)
        assertTrue(nap.metadata.clientRecordId!!.startsWith("garmin-nap-2026-03-09-"))
    }

    @Test
    fun `scales sleep stages that exceed session duration to fit the session`() {
        val start = Instant.parse("2026-03-08T15:00:00Z")
        val end = Instant.parse("2026-03-08T16:00:00Z")
        val summary = GarminSleepSummary(
            calendarDate = LocalDate.parse("2026-03-09"),
            start = start,
            end = end,
            localStart = start,
            deepSeconds = 1800,
            lightSeconds = 3600,
            remSeconds = 1800,
            awakeSeconds = 600,
            naps = emptyList(),
        )

        val night = WellnessRecordMapper.sleepToRecords(summary, version = 1L, fallbackZone = zone).single()

        assertTrue(night.stages.isNotEmpty())
        assertTrue(night.stages.first().startTime >= start)
        assertTrue(night.stages.last().endTime <= end)
        night.stages.zipWithNext().forEach { (first, second) ->
            assertTrue(!second.startTime.isBefore(first.endTime))
        }
        assertTrue(night.stages.sumOf { Duration.between(it.startTime, it.endTime).seconds } <= 3600L)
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

    @Test
    fun `maps resting hr vo2 max hrv hydration and extra garmin body composition records`() {
        val day = LocalDate.parse("2026-03-09")
        val dailyHr = GarminDailyHeartRate(
            calendarDate = day,
            samples = emptyList(),
            zoneOffset = ZoneOffset.ofHours(8),
            restingHeartRate = 52L,
        )
        val rhr = WellnessRecordMapper.restingHeartRateToRecord(dailyHr, version = 10L, fallbackZone = zone)!!
        assertEquals(52L, rhr.beatsPerMinute)
        assertEquals("garmin-rhr-2026-03-09", rhr.metadata.clientRecordId)
        assertEquals(ZoneOffset.ofHours(8), rhr.zoneOffset)

        val vo2Records = WellnessRecordMapper.vo2MaxToRecords(
            listOf(GarminVo2MaxEntry(day, 48.3, "RUNNING")),
            version = 10L,
            fallbackZone = zone,
        )
        val vo2 = vo2Records.filterIsInstance<Vo2MaxRecord>().single()
        assertEquals(48.3, vo2.vo2MillilitersPerMinuteKilogram, 0.01)
        assertEquals("garmin-vo2max-2026-03-09-running", vo2.metadata.clientRecordId)

        val hrvRecords = WellnessRecordMapper.hrvToRecords(
            listOf(GarminHrvEntry(day, 64.5)),
            version = 10L,
            fallbackZone = zone,
        )
        val hrv = hrvRecords.filterIsInstance<HeartRateVariabilityRmssdRecord>().single()
        assertEquals(64.5, hrv.heartRateVariabilityMillis, 0.01)
        assertEquals("garmin-hrv-2026-03-09", hrv.metadata.clientRecordId)

        val hydrationRecords = WellnessRecordMapper.hydrationToRecords(
            listOf(GarminHydrationEntry(day, 2250.0)),
            version = 10L,
            fallbackZone = zone,
        )
        val hydration = hydrationRecords.filterIsInstance<HydrationRecord>().single()
        assertEquals(2.25, hydration.volume.inLiters, 0.001)
        assertEquals("garmin-hydration-2026-03-09", hydration.metadata.clientRecordId)

        val weightRecords = WellnessRecordMapper.weightsToRecords(
            listOf(
                GarminWeightEntry(
                    time = Instant.parse("2026-03-09T00:00:00Z"),
                    weightGrams = 72500.0,
                    bodyFatPercent = 18.4,
                    zoneOffset = ZoneOffset.ofHours(8),
                    boneMassGrams = 3100.0,
                    bodyWaterPercent = 58.0,
                    muscleMassGrams = 56200.0,
                ),
            ),
            version = 10L,
            fallbackZone = zone,
        )
        assertEquals(3.1, weightRecords.filterIsInstance<BoneMassRecord>().single().mass.inKilograms, 0.01)
        assertEquals(42.05, weightRecords.filterIsInstance<BodyWaterMassRecord>().single().mass.inKilograms, 0.05)
        assertEquals(59.16, weightRecords.filterIsInstance<LeanBodyMassRecord>().single().mass.inKilograms, 0.1)
    }
}
