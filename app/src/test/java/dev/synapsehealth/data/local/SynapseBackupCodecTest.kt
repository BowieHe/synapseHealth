package dev.synapsehealth.data.local

import dev.synapsehealth.domain.BodyMeasurement
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SynapseBackupCodecTest {
    private val profile = ScaleUserProfile(heightCm = 175, birthYear = 1995, sex = BiologicalSex.MALE)

    private fun measurement(id: String, measuredAt: Instant, synced: Set<String>) = StoredScaleMeasurement(
        measurement = BodyMeasurement(
            id = id,
            measuredAt = measuredAt,
            zoneOffset = ZoneOffset.ofHours(8),
            driverId = "afu.wl-tz-a1",
            deviceName = "AFU-WL-TZ-A1",
            weightKg = 70.4,
            rawImpedanceOhm = 432.5,
            secondaryImpedanceOhm = 405.0,
            heartRateBpm = 64,
            profileSnapshot = profile,
            bmi = 23.0,
            bodyFatPercent = 19.5,
            bmrKcalPerDay = 1650.0,
            leanBodyMassKg = 56.67,
            bodyWaterMassKg = 40.1,
            boneMassKg = 2.9,
            visceralFatIndex = 6.0,
            proteinPercent = 19.8,
            skeletalMusclePercent = 48.2,
        ),
        syncedDestinations = synced,
    )

    @Test
    fun `round-trips full backup bundle without exporting secrets`() {
        val now = Instant.parse("2026-12-28T02:00:00Z")
        val bundle = SynapseBackupBundle(
            formatVersion = SynapseBackupCodec.CURRENT_FORMAT_VERSION,
            exportedAt = now,
            scaleProfile = profile,
            rememberedScale = RememberedScaleDevice("AA:BB:CC:DD:EE:FF", "AFU-WL-TZ-A1", "afu.wl-tz-a1"),
            selectedScaleDriverId = "afu.wl-tz-a1",
            scaleMeasurements = listOf(
                measurement("recent", now.minus(Duration.ofHours(2)), setOf("health_connect")),
                measurement("old-400d", now.minus(Duration.ofDays(400)), emptySet()),
            ),
            syncCursors = listOf(
                SyncCursorRecord(SyncStream.STEPS, LocalDate.parse("2026-12-29"), 1),
                SyncCursorRecord(SyncStream.ACTIVITY, LocalDate.parse("2026-12-29"), 2),
                SyncCursorRecord(SyncStream.WELLNESS, LocalDate.parse("2026-12-29"), 2),
            ),
            syncedActivityFingerprints = mapOf(101L to "running|1|1800.0|1800.0|5000.0|320.0", 202L to "cycling|2|3600.0|3600.0|20000.0|600.0"),
            syncRuns = listOf(
                SyncRunRecord(
                    finishedAtEpochMs = now.toEpochMilli(),
                    triggerType = SyncTrigger.AUTO,
                    actualStartDate = LocalDate.parse("2026-12-27"),
                    actualEndDate = LocalDate.parse("2026-12-28"),
                    stepsDays = 3,
                    activitiesFetched = 1,
                    activitiesWritten = 1,
                    skippedTypes = setOf("breathwork"),
                    sleepSessions = 2,
                    heartRateDays = 2,
                    spo2Readings = 10,
                    weightEntries = 1,
                    restingHrDays = 2,
                    vo2MaxEntries = 1,
                    hrvDays = 2,
                    hydrationDays = 1,
                    scaleRetried = 1,
                ),
                SyncRunRecord(
                    finishedAtEpochMs = now.minusSeconds(3600).toEpochMilli(),
                    triggerType = SyncTrigger.BACKFILL,
                    actualStartDate = LocalDate.parse("2026-12-01"),
                    actualEndDate = LocalDate.parse("2026-12-28"),
                    stepsDays = 28,
                    activitiesFetched = 10,
                    activitiesWritten = 10,
                    skippedTypes = emptySet(),
                    sleepSessions = 28,
                    heartRateDays = 28,
                    spo2Readings = 140,
                    weightEntries = 5,
                ),
            ),
            garminDailySummaries = listOf(
                GarminDailySummary(
                    calendarDate = LocalDate.parse("2026-12-28"),
                    steps = 9200L,
                    sleepStartEpochMs = 1_766_880_000_000L,
                    sleepEndEpochMs = 1_766_908_800_000L,
                    sleepDeepSec = 5400,
                    sleepLightSec = 14400,
                    sleepRemSec = 4800,
                    sleepAwakeSec = 900,
                    restingHrBpm = 53L,
                    vo2Max = 49.5,
                    hrvLastNightAvgMs = 64.0,
                    hydrationMl = 2100.0,
                    weightGrams = 70400.0,
                    bodyFatPercent = 19.5,
                    updatedAtEpochMs = now.toEpochMilli(),
                ),
                GarminDailySummary(
                    calendarDate = LocalDate.parse("2026-12-27"),
                    steps = 7300L,
                    updatedAtEpochMs = now.minusSeconds(60).toEpochMilli(),
                ),
            ),
        )

        val encoded = SynapseBackupCodec.encode(bundle)
        assertFalse(encoded.contains("apiKey", ignoreCase = true))
        assertFalse(encoded.contains("api_key", ignoreCase = true))
        assertFalse(encoded.contains("bindKey", ignoreCase = true))
        assertFalse(encoded.contains("s400_bind_key", ignoreCase = true))

        val decoded = SynapseBackupCodec.decode(encoded)
        assertEquals(bundle, decoded)
    }

    @Test
    fun `rejects malformed json empty string unsupported version and wrong inner field types`() {
        assertTrue(runCatching { SynapseBackupCodec.decode("") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { SynapseBackupCodec.decode("{not-json") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(
            runCatching {
                SynapseBackupCodec.decode("""{"formatVersion":99,"exportedAt":"2026-12-28T00:00:00Z"}""")
            }.exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching {
                SynapseBackupCodec.decode(
                    """{"formatVersion":1,"exportedAt":"2026-12-28T00:00:00Z","garminDailySummaries":[{"calendarDate":"2026-12-28","steps":"not-a-number"}]}""",
                )
            }.exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching {
                SynapseBackupCodec.decode(
                    """{"formatVersion":1,"exportedAt":"2026-12-28T00:00:00Z","syncRuns":[{"finishedAtEpochMs":"bad","triggerType":"AUTO","actualStartDate":"2026-12-27","actualEndDate":"2026-12-28"}]}""",
                )
            }.exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun `mergeScaleMeasurement unions synced destinations and preserves existing synced markers`() {
        val now = Instant.parse("2026-12-28T02:00:00Z")
        val existingSynced = measurement("m1", now, setOf("health_connect"))
        val incomingUnsynced = measurement("m1", now, emptySet())
        val incomingSynced = measurement("m2", now, setOf("health_connect"))

        val mergedExisting = SynapseBackupCodec.mergeScaleMeasurement(existingSynced, incomingUnsynced)
        assertEquals(setOf("health_connect"), mergedExisting.syncedDestinations)

        val mergedNew = SynapseBackupCodec.mergeScaleMeasurement(null, incomingSynced)
        assertEquals(setOf("health_connect"), mergedNew.syncedDestinations)
    }

    @Test
    fun `mergeCursor keeps later nextDay and higher schemaVersion regardless of order`() {
        val older = SyncCursorRecord(SyncStream.WELLNESS, LocalDate.parse("2026-12-20"), 1)
        val newer = SyncCursorRecord(SyncStream.WELLNESS, LocalDate.parse("2026-12-29"), 2)

        assertEquals(newer, SynapseBackupCodec.mergeCursor(newer, older))
        assertEquals(newer, SynapseBackupCodec.mergeCursor(older, newer))
    }
}
