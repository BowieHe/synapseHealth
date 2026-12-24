package dev.garminhealthsync.data.healthconnect

import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import dev.garminhealthsync.data.garmin.GarminDailyHeartRate
import dev.garminhealthsync.data.garmin.GarminDailySpO2
import dev.garminhealthsync.data.garmin.GarminSleepSummary
import dev.garminhealthsync.data.garmin.GarminWeightEntry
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
            records.add(
                WeightRecord(
                    time = entry.time,
                    zoneOffset = offset,
                    weight = Mass.grams(entry.weightGrams),
                    metadata = Metadata.autoRecorded(
                        device = garminDevice,
                        clientRecordId = "garmin-weight-${entry.time.epochSecond}",
                        clientRecordVersion = version,
                    ),
                ),
            )
            entry.bodyFatPercent?.takeIf { it in 1.0..99.0 }?.let { bodyFat ->
                records.add(
                    BodyFatRecord(
                        time = entry.time,
                        zoneOffset = offset,
                        percentage = Percentage(bodyFat),
                        metadata = Metadata.autoRecorded(
                            device = garminDevice,
                            clientRecordId = "garmin-body-fat-${entry.time.epochSecond}",
                            clientRecordVersion = version,
                        ),
                    ),
                )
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
