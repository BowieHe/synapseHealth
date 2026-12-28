package dev.synapsehealth.data.local

import dev.synapsehealth.domain.BodyMeasurement
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SynapseBackupManagerTest {
    private val profile = ScaleUserProfile(heightCm = 175, birthYear = 1995, sex = BiologicalSex.MALE)

    private class InMemoryScaleStore : ScaleMeasurementStore {
        val items = linkedMapOf<String, StoredScaleMeasurement>()
        override fun list(): List<StoredScaleMeasurement> =
            items.values.sortedByDescending { it.measurement.measuredAt }

        override fun append(entry: StoredScaleMeasurement): List<StoredScaleMeasurement> {
            items[entry.measurement.id] = entry
            return list()
        }

        override fun markSynced(measurementId: String, destinationId: String) {
            val cur = items[measurementId] ?: return
            items[measurementId] = cur.copy(syncedDestinations = cur.syncedDestinations + destinationId)
        }

        override fun delete(measurementId: String) {
            items.remove(measurementId)
        }

        override fun exportJson(): String = ScaleMeasurementLedger.toJsonArray(list()).toString(2)

        fun mergeAll(incoming: List<StoredScaleMeasurement>): Int {
            incoming.forEach { item ->
                items[item.measurement.id] = SynapseBackupCodec.mergeScaleMeasurement(items[item.measurement.id], item)
            }
            return incoming.size
        }
    }

    private class InMemorySyncStateStore : SyncStateStore {
        val cursors = linkedMapOf<SyncStream, SyncCursorRecord>()
        val fingerprints = linkedMapOf<Long, String>()
        val runs = mutableListOf<SyncRunRecord>()
        private var version = 0L
        private var lastSuccess = 0L
        private var backfillDays = 7

        override fun readCursor(stream: SyncStream): SyncCursorRecord? = cursors[stream]
        override fun saveCursor(cursor: SyncCursorRecord) { cursors[cursor.stream] = cursor }
        override fun listCursors(): List<SyncCursorRecord> = cursors.values.toList()
        override fun reserveVersion(): Long = ++version
        override fun readLastSuccess(): Long = lastSuccess
        override fun markSuccess(epochMs: Long) { lastSuccess = maxOf(lastSuccess, epochMs) }
        override fun readSyncedFingerprints(): Map<Long, String> = fingerprints.toMap()
        override fun saveSyncedFingerprints(fingerprints: Map<Long, String>) { this.fingerprints.putAll(fingerprints) }
        override fun saveSyncRun(run: SyncRunRecord) { runs.add(run) }
        override fun readLatestSyncRun(): SyncRunRecord? = runs.maxByOrNull { it.finishedAtEpochMs }
        override fun listSyncRuns(limit: Int): List<SyncRunRecord> =
            runs.sortedByDescending { it.finishedAtEpochMs }.take(limit)

        override fun readBackfillDays(): Int = backfillDays
        override fun saveBackfillDays(days: Int) { backfillDays = days }

        fun mergeFromBackup(
            incomingCursors: List<SyncCursorRecord>,
            incomingFingerprints: Map<Long, String>,
            incomingRuns: List<SyncRunRecord>,
        ): Int {
            incomingCursors.forEach { c ->
                cursors[c.stream] = SynapseBackupCodec.mergeCursor(cursors[c.stream], c)
            }
            fingerprints.putAll(incomingFingerprints)
            var added = 0
            val existingKeys = runs.map { it.finishedAtEpochMs to it.triggerType }.toMutableSet()
            incomingRuns.forEach { run ->
                if (existingKeys.add(run.finishedAtEpochMs to run.triggerType)) {
                    runs.add(run)
                    added++
                }
            }
            return added
        }
    }

    private class InMemoryGarminSummaryStore : GarminSummaryStore {
        val map = linkedMapOf<LocalDate, GarminDailySummary>()
        override fun upsert(summary: GarminDailySummary) {
            val prev = map[summary.calendarDate]
            map[summary.calendarDate] = prev?.mergeWith(summary) ?: summary
        }

        override fun mergeFromBackup(summaries: List<GarminDailySummary>): Int {
            summaries.forEach { incoming ->
                val prev = map[incoming.calendarDate]
                map[incoming.calendarDate] = prev?.mergeFromBackup(incoming) ?: incoming
            }
            return summaries.size
        }

        override fun listAll(): List<GarminDailySummary> =
            map.values.sortedByDescending { it.calendarDate }
    }

    private fun sampleScale(id: String, measuredAt: Instant, synced: Set<String>) = StoredScaleMeasurement(
        measurement = BodyMeasurement(
            id = id,
            measuredAt = measuredAt,
            zoneOffset = ZoneOffset.ofHours(8),
            driverId = "afu.wl-tz-a1",
            deviceName = "AFU-WL-TZ-A1",
            weightKg = 70.0,
            rawImpedanceOhm = 440.0,
            secondaryImpedanceOhm = null,
            heartRateBpm = 62,
            profileSnapshot = profile,
            bmi = 22.9,
            bodyFatPercent = 18.8,
            bmrKcalPerDay = 1650.0,
            leanBodyMassKg = 56.8,
            bodyWaterMassKg = 40.0,
            boneMassKg = 2.9,
            visceralFatIndex = 6.0,
            proteinPercent = 19.5,
            skeletalMusclePercent = 48.0,
        ),
        syncedDestinations = synced,
    )

    @Test
    fun `exports full history and restores without regressing newer cursors or losing synced flags`() {
        val now = Instant.parse("2026-12-28T02:00:00Z")
        val srcScale = InMemoryScaleStore().apply {
            append(sampleScale("old-400d", now.minus(Duration.ofDays(400)), setOf("health_connect")))
            append(sampleScale("shared-id", now.minus(Duration.ofDays(1)), emptySet()))
        }
        val srcSync = InMemorySyncStateStore().apply {
            saveCursor(SyncCursorRecord(SyncStream.WELLNESS, LocalDate.parse("2026-12-20"), 2))
            saveSyncedFingerprints(mapOf(10L to "run-fp"))
            saveSyncRun(
                SyncRunRecord(
                    finishedAtEpochMs = now.toEpochMilli(),
                    triggerType = SyncTrigger.AUTO,
                    actualStartDate = LocalDate.parse("2026-12-19"),
                    actualEndDate = LocalDate.parse("2026-12-20"),
                    stepsDays = 2,
                    activitiesFetched = 1,
                    activitiesWritten = 1,
                    skippedTypes = emptySet(),
                    sleepSessions = 2,
                    heartRateDays = 2,
                    spo2Readings = 5,
                    weightEntries = 1,
                ),
            )
        }
        val srcSummary = InMemoryGarminSummaryStore().apply {
            upsert(
                GarminDailySummary(
                    calendarDate = LocalDate.parse("2026-12-28"),
                    steps = 3_000L,
                    sleepDeepSec = 5400,
                    updatedAtEpochMs = 1_000L,
                ),
            )
        }
        val sourceManager = SynapseBackupManager(
            scaleStore = srcScale,
            mergeScale = srcScale::mergeAll,
            syncStateStore = srcSync,
            mergeSyncState = srcSync::mergeFromBackup,
            garminSummaryStore = srcSummary,
            readProfile = { profile },
            saveProfile = {},
            readRemembered = { RememberedScaleDevice("AA:BB", "AFU", "afu.wl-tz-a1") },
            saveRemembered = {},
            readSelectedDriver = { "afu.wl-tz-a1" },
            saveSelectedDriver = {},
        )

        val backupJson = sourceManager.exportBackupJson(now)

        val dstScale = InMemoryScaleStore().apply {
            append(sampleScale("shared-id", now.minus(Duration.ofDays(1)), setOf("health_connect")))
        }
        val dstSync = InMemorySyncStateStore().apply {
            saveCursor(SyncCursorRecord(SyncStream.WELLNESS, LocalDate.parse("2026-12-29"), 2))
        }
        val dstSummary = InMemoryGarminSummaryStore().apply {
            upsert(
                GarminDailySummary(
                    calendarDate = LocalDate.parse("2026-12-28"),
                    steps = 8800L,
                    updatedAtEpochMs = 2_000L,
                ),
            )
        }
        var restoredProfile: ScaleUserProfile? = null
        val targetManager = SynapseBackupManager(
            scaleStore = dstScale,
            mergeScale = dstScale::mergeAll,
            syncStateStore = dstSync,
            mergeSyncState = dstSync::mergeFromBackup,
            garminSummaryStore = dstSummary,
            readProfile = { restoredProfile },
            saveProfile = { restoredProfile = it },
            readRemembered = { null },
            saveRemembered = {},
            readSelectedDriver = { null },
            saveSelectedDriver = {},
        )

        val result = targetManager.restoreBackupJson(backupJson)

        assertEquals(2, result.scaleMeasurements)
        assertEquals(1, result.garminSummaries)
        assertEquals(1, result.syncRuns)
        assertTrue(result.profileRestored)
        assertEquals(profile, restoredProfile)
        assertEquals(setOf("health_connect"), dstScale.items["shared-id"]!!.syncedDestinations)
        assertEquals(setOf("health_connect"), dstScale.items["old-400d"]!!.syncedDestinations)
        assertEquals(LocalDate.parse("2026-12-29"), dstSync.readCursor(SyncStream.WELLNESS)!!.nextDay)
        val mergedDay = dstSummary.map[LocalDate.parse("2026-12-28")]!!
        assertEquals(8800L, mergedDay.steps)
        assertEquals(5400, mergedDay.sleepDeepSec)

        // Corrupted JSON throws without mutating target
        val countBefore = dstScale.items.size
        assertTrue(runCatching { targetManager.restoreBackupJson("{bad json") }.isFailure)
        assertEquals(countBefore, dstScale.items.size)
    }
}
