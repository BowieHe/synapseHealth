package dev.synapsehealth.data.local

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

interface ScaleMeasurementStore {
    fun list(): List<StoredScaleMeasurement>
    fun append(entry: StoredScaleMeasurement): List<StoredScaleMeasurement>
    fun markSynced(measurementId: String, destinationId: String)
    fun delete(measurementId: String)
    fun exportJson(): String
}

enum class SyncTrigger { AUTO, MANUAL, BACKFILL }

enum class SyncStream { STEPS, ACTIVITY, WELLNESS }

data class SyncCursorRecord(
    val stream: SyncStream,
    val nextDay: LocalDate?,
    val schemaVersion: Int,
)

data class SyncRunRecord(
    val finishedAtEpochMs: Long,
    val triggerType: SyncTrigger,
    val actualStartDate: LocalDate,
    val actualEndDate: LocalDate,
    val stepsDays: Int,
    val activitiesFetched: Int,
    val activitiesWritten: Int,
    val skippedTypes: Set<String>,
    val sleepSessions: Int,
    val heartRateDays: Int,
    val spo2Readings: Int,
    val weightEntries: Int,
    val restingHrDays: Int = 0,
    val vo2MaxEntries: Int = 0,
    val hrvDays: Int = 0,
    val hydrationDays: Int = 0,
    val scaleRetried: Int = 0,
)

data class GarminDailySummary(
    val calendarDate: LocalDate,
    val steps: Long? = null,
    val sleepStartEpochMs: Long? = null,
    val sleepEndEpochMs: Long? = null,
    val sleepDeepSec: Int? = null,
    val sleepLightSec: Int? = null,
    val sleepRemSec: Int? = null,
    val sleepAwakeSec: Int? = null,
    val restingHrBpm: Long? = null,
    val vo2Max: Double? = null,
    val hrvLastNightAvgMs: Double? = null,
    val hydrationMl: Double? = null,
    val weightGrams: Double? = null,
    val bodyFatPercent: Double? = null,
    val updatedAtEpochMs: Long = 0L,
) {
    fun mergeWith(update: GarminDailySummary): GarminDailySummary {
        require(calendarDate == update.calendarDate) {
            "Cannot merge GarminDailySummary for different dates: $calendarDate vs ${update.calendarDate}"
        }
        return GarminDailySummary(
            calendarDate = calendarDate,
            steps = update.steps ?: steps,
            sleepStartEpochMs = update.sleepStartEpochMs ?: sleepStartEpochMs,
            sleepEndEpochMs = update.sleepEndEpochMs ?: sleepEndEpochMs,
            sleepDeepSec = update.sleepDeepSec ?: sleepDeepSec,
            sleepLightSec = update.sleepLightSec ?: sleepLightSec,
            sleepRemSec = update.sleepRemSec ?: sleepRemSec,
            sleepAwakeSec = update.sleepAwakeSec ?: sleepAwakeSec,
            restingHrBpm = update.restingHrBpm ?: restingHrBpm,
            vo2Max = update.vo2Max ?: vo2Max,
            hrvLastNightAvgMs = update.hrvLastNightAvgMs ?: hrvLastNightAvgMs,
            hydrationMl = update.hydrationMl ?: hydrationMl,
            weightGrams = update.weightGrams ?: weightGrams,
            bodyFatPercent = update.bodyFatPercent ?: bodyFatPercent,
            updatedAtEpochMs = maxOf(updatedAtEpochMs, update.updatedAtEpochMs),
        )
    }

    fun mergeFromBackup(incoming: GarminDailySummary): GarminDailySummary {
        require(calendarDate == incoming.calendarDate) {
            "Cannot merge GarminDailySummary for different dates: $calendarDate vs ${incoming.calendarDate}"
        }
        return if (incoming.updatedAtEpochMs >= updatedAtEpochMs) {
            mergeWith(incoming)
        } else {
            incoming.mergeWith(this)
        }
    }
}

interface SyncStateStore {
    fun readCursor(stream: SyncStream): SyncCursorRecord?
    fun saveCursor(cursor: SyncCursorRecord)
    fun listCursors(): List<SyncCursorRecord>
    fun reserveVersion(): Long
    fun readLastSuccess(): Long
    fun markSuccess(epochMs: Long)
    fun readSyncedFingerprints(): Map<Long, String>
    fun saveSyncedFingerprints(fingerprints: Map<Long, String>)
    fun saveSyncRun(run: SyncRunRecord)
    fun readLatestSyncRun(): SyncRunRecord?
    fun listSyncRuns(limit: Int = 500): List<SyncRunRecord>
    fun readBackfillDays(): Int
    fun saveBackfillDays(days: Int)
}

interface GarminSummaryStore {
    fun upsert(summary: GarminDailySummary)
    fun mergeFromBackup(summaries: List<GarminDailySummary>): Int
    fun listAll(): List<GarminDailySummary>
}

object SyncRunFormatter {
    private val dateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private val timeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun formatTimestampTitle(prefix: String, finishedAtEpochMs: Long, zone: ZoneId): String {
        val zoned = Instant.ofEpochMilli(finishedAtEpochMs).atZone(zone)
        return "$prefix · ${dateTimeFormatter.format(zoned)}"
    }

    fun formatTime(finishedAtEpochMs: Long, zone: ZoneId): String =
        timeFormatter.format(Instant.ofEpochMilli(finishedAtEpochMs).atZone(zone))

    fun formatRangeLine(
        run: SyncRunRecord,
        zone: ZoneId,
        modeLabel: String,
        rangeSeparator: String = "至",
        openParen: String = "（",
        closeParen: String = "）",
    ): String {
        val time = formatTime(run.finishedAtEpochMs, zone)
        val spaceBeforeParen = if (openParen == "(") " " else ""
        return "${run.actualStartDate} $rangeSeparator ${run.actualEndDate} · $time$spaceBeforeParen$openParen$modeLabel$closeParen"
    }
}
