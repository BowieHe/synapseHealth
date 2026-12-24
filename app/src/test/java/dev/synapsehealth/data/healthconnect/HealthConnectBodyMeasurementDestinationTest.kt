package dev.synapsehealth.data.healthconnect

import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.WeightRecord
import dev.synapsehealth.domain.BodyMeasurement
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectBodyMeasurementDestinationTest {
    private val profile = ScaleUserProfile(heightCm = 168, birthYear = 1997, sex = BiologicalSex.MALE)
    private val fullMeasurement = BodyMeasurement(
        id = "m-1770000000",
        measuredAt = Instant.parse("2026-03-09T00:00:00Z"),
        zoneOffset = ZoneOffset.ofHours(8),
        driverId = "afu.wl-tz-a1",
        deviceName = "AFU-WL-TZ-A1",
        weightKg = 71.3,
        rawImpedanceOhm = 444.0,
        secondaryImpedanceOhm = null,
        heartRateBpm = null,
        profileSnapshot = profile,
        bmi = 25.26,
        bodyFatPercent = 22.4,
        bmrKcalPerDay = 1630.0,
        leanBodyMassKg = 55.3,
        bodyWaterMassKg = 38.2,
        boneMassKg = 2.88,
        visceralFatIndex = 8.0,
        proteinPercent = 19.5,
        skeletalMusclePercent = 47.2,
    )

    @Test
    fun `maps full body measurement into all 6 Health Connect body composition records with deterministic IDs`() {
        val records = HealthConnectBodyMeasurementDestination.toRecords(fullMeasurement, version = 5L)

        assertEquals(6, records.size)
        val weight = records.filterIsInstance<WeightRecord>().single()
        val fat = records.filterIsInstance<BodyFatRecord>().single()
        val bmr = records.filterIsInstance<BasalMetabolicRateRecord>().single()
        val lbm = records.filterIsInstance<LeanBodyMassRecord>().single()
        val water = records.filterIsInstance<BodyWaterMassRecord>().single()
        val bone = records.filterIsInstance<BoneMassRecord>().single()

        assertEquals("scale-m-1770000000-weight", weight.metadata.clientRecordId)
        assertEquals(71.3, weight.weight.inKilograms, 0.01)
        assertEquals("scale-m-1770000000-body-fat", fat.metadata.clientRecordId)
        assertEquals(22.4, fat.percentage.value, 0.01)
        assertEquals("scale-m-1770000000-bmr", bmr.metadata.clientRecordId)
        assertEquals(1630.0, bmr.basalMetabolicRate.inKilocaloriesPerDay, 0.1)
        assertEquals("scale-m-1770000000-lbm", lbm.metadata.clientRecordId)
        assertEquals(55.3, lbm.mass.inKilograms, 0.01)
        assertEquals("scale-m-1770000000-body-water", water.metadata.clientRecordId)
        assertEquals(38.2, water.mass.inKilograms, 0.01)
        assertEquals("scale-m-1770000000-bone-mass", bone.metadata.clientRecordId)
        assertEquals(2.88, bone.mass.inKilograms, 0.01)
    }

    @Test
    fun `maps weight-only measurement without inventing composition records`() {
        val weightOnly = fullMeasurement.copy(
            rawImpedanceOhm = null,
            bodyFatPercent = null,
            bmrKcalPerDay = null,
            leanBodyMassKg = null,
            bodyWaterMassKg = null,
            boneMassKg = null,
        )
        val records = HealthConnectBodyMeasurementDestination.toRecords(weightOnly, version = 5L)

        assertEquals(1, records.size)
        assertTrue(records.single() is WeightRecord)
    }
}
