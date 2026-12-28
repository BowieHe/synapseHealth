package dev.synapsehealth.data.local

import dev.synapsehealth.domain.BodyMeasurement
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleMeasurementLedgerTest {
    private val profile = ScaleUserProfile(heightCm = 175, birthYear = 1995, sex = BiologicalSex.MALE)

    private fun sample(id: String, measuredAt: Instant) = BodyMeasurement(
        id = id,
        measuredAt = measuredAt,
        zoneOffset = ZoneOffset.ofHours(8),
        driverId = "afu.wl-tz-a1",
        deviceName = "AFU-WL-TZ-A1",
        weightKg = 71.3,
        rawImpedanceOhm = 444.0,
        secondaryImpedanceOhm = 410.0,
        heartRateBpm = 68,
        profileSnapshot = profile,
        bmi = 23.3,
        bodyFatPercent = 21.8,
        bmrKcalPerDay = 1660.0,
        leanBodyMassKg = 55.76,
        bodyWaterMassKg = 38.9,
        boneMassKg = 2.9,
        visceralFatIndex = 7.0,
        proteinPercent = 19.6,
        skeletalMusclePercent = 47.5,
    )

    @Test
    fun `round-trips lossless fields prunes entries older than 30 days and supports markSynced delete export`() {
        val dir = Files.createTempDirectory("scale-ledger-test").toFile()
        try {
            val now = Instant.parse("2026-04-10T08:00:00Z")
            val ledger = ScaleMeasurementLedger(
                file = dir.resolve("scale_ledger.json"),
                retentionDays = 30L,
                clock = { now },
            )

            val expired = sample("expired", now.minus(Duration.ofDays(30)).minusSeconds(60))
            val boundaryKept = sample("boundary", now.minus(Duration.ofDays(30)).plusSeconds(60))
            val recent = sample("recent", now.minus(Duration.ofHours(2)))

            ledger.append(StoredScaleMeasurement(expired, emptySet()))
            ledger.append(StoredScaleMeasurement(boundaryKept, emptySet()))
            val active = ledger.append(StoredScaleMeasurement(recent, setOf("health_connect")))

            assertEquals(listOf("recent", "boundary"), active.map { it.measurement.id })
            val loaded = ledger.list()
            assertEquals(2, loaded.size)
            val m = loaded[0].measurement
            assertEquals(444.0, m.rawImpedanceOhm!!, 0.01)
            assertEquals(410.0, m.secondaryImpedanceOhm!!, 0.01)
            assertEquals(68, m.heartRateBpm)
            assertEquals(19.6, m.proteinPercent!!, 0.01)
            assertEquals(profile, m.profileSnapshot)
            assertEquals(setOf("health_connect"), loaded[0].syncedDestinations)

            ledger.markSynced("boundary", "health_connect")
            assertEquals(setOf("health_connect"), ledger.list().first { it.measurement.id == "boundary" }.syncedDestinations)

            val exported = JSONArray(ledger.exportJson())
            assertEquals(2, exported.length())
            assertEquals(444.0, exported.getJSONObject(0).getDouble("rawImpedanceOhm"), 0.01)

            ledger.delete("recent")
            assertEquals(listOf("boundary"), ledger.list().map { it.measurement.id })
            assertTrue(dir.resolve("scale_ledger.json").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `retains measurements older than 30 days when retentionDays is null`() {
        val dir = Files.createTempDirectory("scale-ledger-permanent").toFile()
        try {
            val now = Instant.parse("2026-12-28T08:00:00Z")
            val ledger = ScaleMeasurementLedger(
                file = dir.resolve("scale_ledger.json"),
                retentionDays = null,
                clock = { now },
            )

            val yearOld = sample("year-old", now.minus(Duration.ofDays(400)))
            val recent = sample("recent", now.minus(Duration.ofHours(1)))

            ledger.append(StoredScaleMeasurement(yearOld, setOf("health_connect")))
            val all = ledger.append(StoredScaleMeasurement(recent, emptySet()))

            assertEquals(listOf("recent", "year-old"), all.map { it.measurement.id })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `skips malformed entries in legacy json instead of crashing`() {
        val dir = Files.createTempDirectory("scale-ledger-corrupt").toFile()
        try {
            val file = dir.resolve("scale_ledger.json")
            val validObj = ScaleMeasurementLedger.toJsonObject(
                StoredScaleMeasurement(sample("ok", Instant.parse("2026-12-28T08:00:00Z")), emptySet()),
            )
            file.writeText(
                """[{"id":"corrupt","measuredAt":"2026-12-28T08:00:00Z","zoneOffsetSeconds":9999999,"profile":{"heightCm":175,"birthYear":1995,"sex":"MALE"},"weightKg":"nan","bmi":22.0},$validObj]""",
            )
            val ledger = ScaleMeasurementLedger(file = file, retentionDays = null)
            assertEquals(listOf("ok"), ledger.list().map { it.measurement.id })
        } finally {
            dir.deleteRecursively()
        }
    }
}
