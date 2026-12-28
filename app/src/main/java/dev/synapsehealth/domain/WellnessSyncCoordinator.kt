package dev.synapsehealth.domain

import androidx.health.connect.client.records.Record
import dev.synapsehealth.data.garmin.GarminDailyHeartRate
import dev.synapsehealth.data.garmin.GarminDailySpO2
import dev.synapsehealth.data.garmin.GarminHrvEntry
import dev.synapsehealth.data.garmin.GarminHydrationEntry
import dev.synapsehealth.data.garmin.GarminSleepSummary
import dev.synapsehealth.data.garmin.GarminVo2MaxEntry
import dev.synapsehealth.data.garmin.GarminWeightEntry
import dev.synapsehealth.data.healthconnect.WellnessRecordMapper
import dev.synapsehealth.data.local.GarminDailySummary
import java.time.LocalDate
import java.time.ZoneId

fun interface SleepRangeSource {
    suspend fun fetch(start: LocalDate, endInclusive: LocalDate): List<GarminSleepSummary>
}

fun interface DailyHeartRateSource {
    suspend fun fetch(date: LocalDate): GarminDailyHeartRate?
}

fun interface DailySpO2Source {
    suspend fun fetch(date: LocalDate): GarminDailySpO2?
}

fun interface WeightRangeSource {
    suspend fun fetch(start: LocalDate, endInclusive: LocalDate): List<GarminWeightEntry>
}

fun interface Vo2MaxRangeSource {
    suspend fun fetch(start: LocalDate, endInclusive: LocalDate): List<GarminVo2MaxEntry>
}

fun interface HrvRangeSource {
    suspend fun fetch(start: LocalDate, endInclusive: LocalDate): List<GarminHrvEntry>
}

fun interface HydrationRangeSource {
    suspend fun fetch(start: LocalDate, endInclusive: LocalDate): List<GarminHydrationEntry>
}

fun interface WellnessSink {
    suspend fun write(records: List<Record>)
}

interface WellnessSyncProgress {
    fun readNextDay(): LocalDate?
    fun saveNextDay(day: LocalDate)
    fun reserveVersion(): Long
}

data class WellnessSyncSummary(
    val sleepSessions: Int,
    val heartRateDays: Int,
    val spo2Readings: Int,
    val weightEntries: Int,
    val restingHrDays: Int = 0,
    val vo2MaxEntries: Int = 0,
    val hrvDays: Int = 0,
    val hydrationDays: Int = 0,
    val actualStart: LocalDate = LocalDate.EPOCH,
    val actualEnd: LocalDate = LocalDate.EPOCH,
)

class WellnessSyncCoordinator(
    private val sleepSource: SleepRangeSource,
    private val heartRateSource: DailyHeartRateSource,
    private val spo2Source: DailySpO2Source,
    private val weightSource: WeightRangeSource,
    private val sink: WellnessSink,
    private val progress: WellnessSyncProgress,
    private val vo2MaxSource: Vo2MaxRangeSource = Vo2MaxRangeSource { _, _ -> emptyList() },
    private val hrvSource: HrvRangeSource = HrvRangeSource { _, _ -> emptyList() },
    private val hydrationSource: HydrationRangeSource = HydrationRangeSource { _, _ -> emptyList() },
    private val pace: suspend () -> Unit = {},
) {
    suspend fun sync(
        start: LocalDate,
        endInclusive: LocalDate,
        zone: ZoneId,
        ignoreCursor: Boolean = false,
        onDailySummary: (GarminDailySummary) -> Unit = {},
    ): WellnessSyncSummary {
        require(!endInclusive.isBefore(start))
        val next = if (ignoreCursor) {
            start
        } else {
            val saved = progress.readNextDay()?.coerceAtLeast(start) ?: start
            saved.coerceAtMost(endInclusive.minusDays(1).coerceAtLeast(start))
        }
        val actualStart = next

        var sleepSessions = 0
        var heartRateDays = 0
        var restingHrDays = 0
        var spo2Readings = 0
        var weightEntries = 0
        var vo2MaxEntries = 0
        var hrvDays = 0
        var hydrationDays = 0
        val updatedAtMs = System.currentTimeMillis()

        val rangeVersion = progress.reserveVersion()
        val fetchedSleeps = sleepSource.fetch(next, endInclusive)
        val sleepRecords = fetchedSleeps.flatMap { WellnessRecordMapper.sleepToRecords(it, rangeVersion, zone) }
        if (sleepRecords.isNotEmpty()) {
            sink.write(sleepRecords)
            sleepSessions += sleepRecords.size
        }
        fetchedSleeps.forEach { sleep ->
            onDailySummary(
                GarminDailySummary(
                    calendarDate = sleep.calendarDate,
                    sleepStartEpochMs = sleep.start.toEpochMilli(),
                    sleepEndEpochMs = sleep.end.toEpochMilli(),
                    sleepDeepSec = sleep.deepSeconds,
                    sleepLightSec = sleep.lightSeconds,
                    sleepRemSec = sleep.remSeconds,
                    sleepAwakeSec = sleep.awakeSeconds,
                    updatedAtEpochMs = updatedAtMs,
                ),
            )
        }
        pace()

        val weights = weightSource.fetch(next, endInclusive)
        val weightRecords = WellnessRecordMapper.weightsToRecords(weights, rangeVersion, zone)
        if (weightRecords.isNotEmpty()) {
            sink.write(weightRecords)
            weightEntries += weights.size
        }
        weights.sortedBy { it.time }.forEach { entry ->
            val date = entry.time.atZone(entry.zoneOffset ?: zone).toLocalDate()
            onDailySummary(
                GarminDailySummary(
                    calendarDate = date,
                    weightGrams = entry.weightGrams,
                    bodyFatPercent = entry.bodyFatPercent,
                    updatedAtEpochMs = updatedAtMs,
                ),
            )
        }
        pace()

        val fetchedVo2 = vo2MaxSource.fetch(next, endInclusive)
        val vo2Records = WellnessRecordMapper.vo2MaxToRecords(fetchedVo2, rangeVersion, zone)
        if (vo2Records.isNotEmpty()) {
            sink.write(vo2Records)
            vo2MaxEntries += vo2Records.size
        }
        fetchedVo2.forEach { entry ->
            onDailySummary(
                GarminDailySummary(
                    calendarDate = entry.calendarDate,
                    vo2Max = entry.vo2Max,
                    updatedAtEpochMs = updatedAtMs,
                ),
            )
        }
        pace()

        val fetchedHrv = hrvSource.fetch(next, endInclusive)
        val hrvRecords = WellnessRecordMapper.hrvToRecords(fetchedHrv, rangeVersion, zone)
        if (hrvRecords.isNotEmpty()) {
            sink.write(hrvRecords)
            hrvDays += hrvRecords.size
        }
        fetchedHrv.forEach { entry ->
            onDailySummary(
                GarminDailySummary(
                    calendarDate = entry.calendarDate,
                    hrvLastNightAvgMs = entry.lastNightAvgMs,
                    updatedAtEpochMs = updatedAtMs,
                ),
            )
        }
        pace()

        val fetchedHydration = hydrationSource.fetch(next, endInclusive)
        val hydrationRecords = WellnessRecordMapper.hydrationToRecords(fetchedHydration, rangeVersion, zone)
        if (hydrationRecords.isNotEmpty()) {
            sink.write(hydrationRecords)
            hydrationDays += hydrationRecords.size
        }
        fetchedHydration.forEach { entry ->
            onDailySummary(
                GarminDailySummary(
                    calendarDate = entry.calendarDate,
                    hydrationMl = entry.valueInMl,
                    updatedAtEpochMs = updatedAtMs,
                ),
            )
        }

        var day = next
        while (!day.isAfter(endInclusive)) {
            pace()
            val dayRecords = mutableListOf<Record>()
            val dayVersion = progress.reserveVersion()

            heartRateSource.fetch(day)?.let { dailyHr ->
                WellnessRecordMapper.dailyHeartRateToRecord(dailyHr, dayVersion, zone)?.let { record ->
                    dayRecords.add(record)
                    heartRateDays++
                }
                WellnessRecordMapper.restingHeartRateToRecord(dailyHr, dayVersion, zone)?.let { rhr ->
                    dayRecords.add(rhr)
                    restingHrDays++
                }
                dailyHr.restingHeartRate?.let { rhrBpm ->
                    onDailySummary(
                        GarminDailySummary(
                            calendarDate = dailyHr.calendarDate,
                            restingHrBpm = rhrBpm,
                            updatedAtEpochMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            pace()

            spo2Source.fetch(day)?.let { dailySpO2 ->
                val spo2List = WellnessRecordMapper.dailySpO2ToRecords(dailySpO2, dayVersion, zone)
                if (spo2List.isNotEmpty()) {
                    dayRecords.addAll(spo2List)
                    spo2Readings += spo2List.size
                }
            }

            if (dayRecords.isNotEmpty()) {
                sink.write(dayRecords)
            }
            day = day.plusDays(1)
            progress.saveNextDay(day)
        }

        return WellnessSyncSummary(
            sleepSessions = sleepSessions,
            heartRateDays = heartRateDays,
            spo2Readings = spo2Readings,
            weightEntries = weightEntries,
            restingHrDays = restingHrDays,
            vo2MaxEntries = vo2MaxEntries,
            hrvDays = hrvDays,
            hydrationDays = hydrationDays,
            actualStart = actualStart,
            actualEnd = endInclusive,
        )
    }
}
