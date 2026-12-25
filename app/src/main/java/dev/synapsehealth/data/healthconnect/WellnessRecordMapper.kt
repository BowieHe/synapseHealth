package dev.synapsehealth.data.healthconnect

import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Volume
import dev.synapsehealth.data.garmin.GarminDailyHeartRate
import dev.synapsehealth.data.garmin.GarminDailySpO2
import dev.synapsehealth.data.garmin.GarminHrvEntry
import dev.synapsehealth.data.garmin.GarminHydrationEntry
import dev.synapsehealth.data.garmin.GarminSleepSummary
import dev.synapsehealth.data.garmin.GarminVo2MaxEntry
import dev.synapsehealth.data.garmin.GarminWeightEntry
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToLong

object WellnessRecordMapper {
    private val garminDevice = Device(type = Device.TYPE_WATCH, manufacturer = "Garmin")

    fun sleepToRecords(
        summary: GarminSleepSummary,
        version: Long,
        fallbackZone: ZoneId,
    ): List<SleepSessionRecord> {
        val records = mutableListOf<SleepSessionRecord>()
        if (summary.end.isAfter(summary.start)) {
            val offset = resolveOffset(summary.start, summary.localStart, fallbackZone)
            val noteParts = buildList {
                summary.deepSeconds?.takeIf { it > 0 }?.let { add("深睡 ${it / 60}m") }
                summary.lightSeconds?.takeIf { it > 0 }?.let { add("浅睡 ${it / 60}m") }
                summary.remSeconds?.takeIf { it > 0 }?.let { add("REM ${it / 60}m") }
                summary.awakeSeconds?.takeIf { it > 0 }?.let { add("清醒 ${it / 60}m") }
            }
            records.add(
                SleepSessionRecord(
                    startTime = summary.start,
                    startZoneOffset = offset,
                    endTime = summary.end,
                    endZoneOffset = offset,
                    metadata = Metadata.autoRecorded(
                        device = garminDevice,
                        clientRecordId = "garmin-sleep-${summary.calendarDate}",
                        clientRecordVersion = version,
                    ),
                    title = "Garmin 睡眠",
                    notes = noteParts.takeIf { it.isNotEmpty() }?.joinToString(" · "),
                    stages = sleepStages(summary),
                ),
            )
        }
        for (nap in summary.naps) {
            if (!nap.end.isAfter(nap.start)) continue
            val napOffset = nap.offsetMinutes?.let { ZoneOffset.ofTotalSeconds(it * 60) }
                ?: fallbackZone.rules.getOffset(nap.start)
            records.add(
                SleepSessionRecord(
                    startTime = nap.start,
                    startZoneOffset = napOffset,
                    endTime = nap.end,
                    endZoneOffset = napOffset,
                    metadata = Metadata.autoRecorded(
                        device = garminDevice,
                        clientRecordId = "garmin-nap-${summary.calendarDate}-${nap.start.epochSecond}",
                        clientRecordVersion = version,
                    ),
                    title = "Garmin 小睡",
                ),
            )
        }
        return records
    }

    /**
     * Garmin's daily sleep summary endpoint only provides per-stage totals, not a stage timeline.
     * Health Connect consumers calculate deep/light/REM/awake durations from [SleepSessionRecord.Stage]
     * intervals, so emit contiguous stage segments whose durations match the Garmin totals.
     */
    private fun sleepStages(summary: GarminSleepSummary): List<SleepSessionRecord.Stage> {
        val sessionMillis = Duration.between(summary.start, summary.end).toMillis()
        if (sessionMillis <= 0L) return emptyList()
        val requested = listOf(
            summary.lightSeconds to SleepSessionRecord.STAGE_TYPE_LIGHT,
            summary.deepSeconds to SleepSessionRecord.STAGE_TYPE_DEEP,
            summary.remSeconds to SleepSessionRecord.STAGE_TYPE_REM,
            summary.awakeSeconds to SleepSessionRecord.STAGE_TYPE_AWAKE,
        ).mapNotNull { (seconds, type) ->
            seconds?.takeIf { it > 0 }?.let { it.toLong() * 1_000L to type }
        }
        if (requested.isEmpty()) return emptyList()

        val requestedTotalMillis = requested.sumOf { it.first }
        val scale = if (requestedTotalMillis > sessionMillis) {
            sessionMillis.toDouble() / requestedTotalMillis.toDouble()
        } else {
            1.0
        }
        var cursor = summary.start
        val stages = mutableListOf<SleepSessionRecord.Stage>()
        for ((millis, type) in requested) {
            if (!cursor.isBefore(summary.end)) break
            val durationMillis = if (scale == 1.0) millis else (millis * scale).toLong()
            if (durationMillis <= 0L) continue
            val stageEnd = minOf(cursor.plusMillis(durationMillis), summary.end)
            if (!stageEnd.isAfter(cursor)) continue
            stages.add(
                SleepSessionRecord.Stage(
                    startTime = cursor,
                    endTime = stageEnd,
                    stage = type,
                ),
            )
            cursor = stageEnd
        }
        return stages
    }

    fun dailyHeartRateToRecord(
        daily: GarminDailyHeartRate,
        version: Long,
        fallbackZone: ZoneId,
    ): HeartRateRecord? {
        val samples = daily.samples
            .filter { it.bpm in 1L..300L }
            .distinctBy { it.time }
            .sortedBy { it.time }
            .map { HeartRateRecord.Sample(time = it.time, beatsPerMinute = it.bpm) }
        if (samples.isEmpty()) return null
        val start = samples.first().time
        val last = samples.last().time
        val end = if (last.isAfter(start)) last else start.plusSeconds(1)
        val offset = daily.zoneOffset ?: fallbackZone.rules.getOffset(start)
        return HeartRateRecord(
            startTime = start,
            startZoneOffset = offset,
            endTime = end,
            endZoneOffset = offset,
            samples = samples,
            metadata = Metadata.autoRecorded(
                device = garminDevice,
                clientRecordId = "garmin-daily-hr-${daily.calendarDate}",
                clientRecordVersion = version,
            ),
        )
    }

    fun restingHeartRateToRecord(
        daily: GarminDailyHeartRate,
        version: Long,
        fallbackZone: ZoneId,
    ): RestingHeartRateRecord? {
        val bpm = daily.restingHeartRate?.takeIf { it in 20L..220L } ?: return null
        val time = daily.calendarDate.atTime(6, 0).atZone(fallbackZone).toInstant()
        val offset = daily.zoneOffset ?: fallbackZone.rules.getOffset(time)
        return RestingHeartRateRecord(
            time = time,
            zoneOffset = offset,
            beatsPerMinute = bpm,
            metadata = Metadata.autoRecorded(
                device = garminDevice,
                clientRecordId = "garmin-rhr-${daily.calendarDate}",
                clientRecordVersion = version,
            ),
        )
    }

    fun vo2MaxToRecords(
        entries: List<GarminVo2MaxEntry>,
        version: Long,
        fallbackZone: ZoneId,
    ): List<Vo2MaxRecord> = entries
        .filter { it.vo2Max in 10.0..100.0 }
        .distinctBy { it.calendarDate to (it.sport?.lowercase() ?: "generic") }
        .map { entry ->
            val time = entry.calendarDate.atTime(12, 0).atZone(fallbackZone).toInstant()
            val offset = fallbackZone.rules.getOffset(time)
            val sportKey = entry.sport?.lowercase()?.ifBlank { "generic" } ?: "generic"
            Vo2MaxRecord(
                time = time,
                zoneOffset = offset,
                vo2MillilitersPerMinuteKilogram = entry.vo2Max,
                measurementMethod = Vo2MaxRecord.MEASUREMENT_METHOD_OTHER,
                metadata = Metadata.autoRecorded(
                    device = garminDevice,
                    clientRecordId = "garmin-vo2max-${entry.calendarDate}-$sportKey",
                    clientRecordVersion = version,
                ),
            )
        }

    fun hrvToRecords(
        entries: List<GarminHrvEntry>,
        version: Long,
        fallbackZone: ZoneId,
    ): List<HeartRateVariabilityRmssdRecord> = entries
        .filter { it.lastNightAvgMs in 1.0..200.0 }
        .distinctBy { it.calendarDate }
        .map { entry ->
            val time = entry.calendarDate.atTime(6, 0).atZone(fallbackZone).toInstant()
            val offset = fallbackZone.rules.getOffset(time)
            HeartRateVariabilityRmssdRecord(
                time = time,
                zoneOffset = offset,
                heartRateVariabilityMillis = entry.lastNightAvgMs,
                metadata = Metadata.autoRecorded(
                    device = garminDevice,
                    clientRecordId = "garmin-hrv-${entry.calendarDate}",
                    clientRecordVersion = version,
                ),
            )
        }

    fun hydrationToRecords(
        entries: List<GarminHydrationEntry>,
        version: Long,
        fallbackZone: ZoneId,
    ): List<HydrationRecord> = entries
        .filter { it.valueInMl in 1.0..20_000.0 }
        .distinctBy { it.calendarDate }
        .map { entry ->
            val start = entry.calendarDate.atStartOfDay(fallbackZone).toInstant()
            val end = entry.calendarDate.plusDays(1).atStartOfDay(fallbackZone).toInstant()
            val startOffset = fallbackZone.rules.getOffset(start)
            val endOffset = fallbackZone.rules.getOffset(end)
            HydrationRecord(
                startTime = start,
                startZoneOffset = startOffset,
                endTime = end,
                endZoneOffset = endOffset,
                volume = Volume.milliliters(entry.valueInMl),
                metadata = Metadata.autoRecorded(
                    device = garminDevice,
                    clientRecordId = "garmin-hydration-${entry.calendarDate}",
                    clientRecordVersion = version,
                ),
            )
        }

    fun dailySpO2ToRecords(
        daily: GarminDailySpO2,
        version: Long,
        fallbackZone: ZoneId,
    ): List<OxygenSaturationRecord> = daily.samples
        .filter { it.percentage in 1.0..100.0 }
        .distinctBy { it.time }
        .sortedBy { it.time }
        .map { sample ->
            val offset = daily.zoneOffset ?: fallbackZone.rules.getOffset(sample.time)
            OxygenSaturationRecord(
                time = sample.time,
                zoneOffset = offset,
                percentage = Percentage(sample.percentage),
                metadata = Metadata.autoRecorded(
                    device = garminDevice,
                    clientRecordId = "garmin-spo2-${sample.time.epochSecond}",
                    clientRecordVersion = version,
                ),
            )
        }

    fun weightsToRecords(
        entries: List<GarminWeightEntry>,
        version: Long,
        fallbackZone: ZoneId,
    ): List<Record> {
        val records = mutableListOf<Record>()
        for (entry in entries.distinctBy { it.time }) {
            if (entry.weightGrams !in 1_000.0..500_000.0) continue
            val offset = entry.zoneOffset ?: fallbackZone.rules.getOffset(entry.time)
            val ts = entry.time.epochSecond
            records.add(
                WeightRecord(
                    time = entry.time,
                    zoneOffset = offset,
                    weight = Mass.grams(entry.weightGrams),
                    metadata = Metadata.autoRecorded(
                        device = garminDevice,
                        clientRecordId = "garmin-weight-$ts",
                        clientRecordVersion = version,
                    ),
                ),
            )
            val bodyFat = entry.bodyFatPercent?.takeIf { it in 1.0..99.0 }
            if (bodyFat != null) {
                records.add(
                    BodyFatRecord(
                        time = entry.time,
                        zoneOffset = offset,
                        percentage = Percentage(bodyFat),
                        metadata = Metadata.autoRecorded(
                            device = garminDevice,
                            clientRecordId = "garmin-body-fat-$ts",
                            clientRecordVersion = version,
                        ),
                    ),
                )
                val leanMassGrams = entry.weightGrams * (1.0 - bodyFat / 100.0)
                if (leanMassGrams in 1_000.0..500_000.0) {
                    records.add(
                        LeanBodyMassRecord(
                            time = entry.time,
                            zoneOffset = offset,
                            mass = Mass.grams(leanMassGrams),
                            metadata = Metadata.autoRecorded(
                                device = garminDevice,
                                clientRecordId = "garmin-lbm-$ts",
                                clientRecordVersion = version,
                            ),
                        ),
                    )
                }
            }
            entry.boneMassGrams?.takeIf { it in 100.0..20_000.0 }?.let { boneGrams ->
                records.add(
                    BoneMassRecord(
                        time = entry.time,
                        zoneOffset = offset,
                        mass = Mass.grams(boneGrams),
                        metadata = Metadata.autoRecorded(
                            device = garminDevice,
                            clientRecordId = "garmin-bone-mass-$ts",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }
            entry.bodyWaterPercent?.takeIf { it in 1.0..99.0 }?.let { waterPct ->
                val waterMassGrams = entry.weightGrams * (waterPct / 100.0)
                if (waterMassGrams in 1_000.0..400_000.0) {
                    records.add(
                        BodyWaterMassRecord(
                            time = entry.time,
                            zoneOffset = offset,
                            mass = Mass.grams(waterMassGrams),
                            metadata = Metadata.autoRecorded(
                                device = garminDevice,
                                clientRecordId = "garmin-body-water-$ts",
                                clientRecordVersion = version,
                            ),
                        ),
                    )
                }
            }
        }
        return records
    }

    private fun resolveOffset(gmt: Instant, localWallAsUtc: Instant?, fallbackZone: ZoneId): ZoneOffset {
        if (localWallAsUtc == null) return fallbackZone.rules.getOffset(gmt)
        val diffSeconds = Duration.between(gmt, localWallAsUtc).seconds
        if (diffSeconds !in -18L * 3600L..18L * 3600L) return fallbackZone.rules.getOffset(gmt)
        val roundedSeconds = ((diffSeconds / 60.0).roundToLong() * 60L).coerceIn(-18L * 3600L, 18L * 3600L)
        return ZoneOffset.ofTotalSeconds(roundedSeconds.toInt())
    }
}
