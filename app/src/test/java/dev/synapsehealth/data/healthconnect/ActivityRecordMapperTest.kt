package dev.synapsehealth.data.healthconnect

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import dev.synapsehealth.data.garmin.GarminActivity
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityRecordMapperTest {
    private val activity = GarminActivity(
        42L, "Run", "running", Instant.parse("2026-03-08T02:00:00Z"),
        LocalDateTime.parse("2026-03-08T10:00:00"), 1800.0, 1900.0, 5000.0, 320.0, 145.0, 170.0,
    )

    @Test
    fun `maps garmin exercise types to samsung-compatible health connect types`() {
        val types = mapOf(
            "running" to ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            "trail_running" to ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            "treadmill_running" to ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
            "elliptical" to ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL,
            "strength_training" to ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
            "badminton" to ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON,
            "lap_swimming" to ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
            "open_water_swimming" to ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER,
            "cycling" to ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            "road_biking" to ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            "indoor_cycling" to ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
            "walking" to ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
            "hiking" to ExerciseSessionRecord.EXERCISE_TYPE_HIKING,
            "indoor_rowing" to ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE,
            "yoga" to ExerciseSessionRecord.EXERCISE_TYPE_YOGA,
        )
        for ((key, expected) in types) {
            val records = ActivityRecordMapper.toRecords(activity.copy(typeKey = key), 12)
            assertEquals("Failed for $key", expected, records.filterIsInstance<ExerciseSessionRecord>().single().exerciseType)
        }
        assertTrue(ActivityRecordMapper.toRecords(activity.copy(typeKey = "breathwork"), 12).isEmpty())
    }

    @Test
    fun `writes total calories burned and local zone offset without inventing samples`() {
        val records = ActivityRecordMapper.toRecords(activity, 12)
        val session = records.filterIsInstance<ExerciseSessionRecord>().single()
        val calories = records.filterIsInstance<TotalCaloriesBurnedRecord>().single()
        val distance = records.filterIsInstance<DistanceRecord>().single()
        val expectedOffset = ZoneOffset.ofHours(8)

        assertEquals(Instant.parse("2026-03-08T02:31:40Z"), session.endTime)
        assertEquals(expectedOffset, session.startZoneOffset)
        assertEquals(expectedOffset, session.endZoneOffset)
        assertEquals("garmin-activity-42", session.metadata.clientRecordId)
        assertEquals(12L, session.metadata.clientRecordVersion)
        assertEquals(320.0, calories.energy.inKilocalories, 0.01)
        assertEquals(expectedOffset, calories.startZoneOffset)
        assertEquals(5000.0, distance.distance.inMeters, 0.01)
        assertEquals(expectedOffset, distance.startZoneOffset)
        assertEquals(3, records.size)
    }

    @Test
    fun `writes heart rate speed power and route for any activity that has fit detail`() {
        val detail = GarminActivityDetail(
            heartRateSamples = listOf(
                GarminHeartRateSample(Instant.parse("2026-03-08T02:05:00Z"), 150L),
                GarminHeartRateSample(Instant.parse("2026-03-08T02:10:00Z"), 162L),
            ),
            speedSamples = listOf(
                GarminSpeedSample(Instant.parse("2026-03-08T02:05:00Z"), 2.8),
                GarminSpeedSample(Instant.parse("2026-03-08T02:10:00Z"), 3.1),
            ),
            powerSamples = listOf(
                GarminPowerSample(Instant.parse("2026-03-08T02:05:00Z"), 210.0),
            ),
            routeLocations = listOf(
                GarminLocationSample(Instant.parse("2026-03-08T02:05:00Z"), 39.96, 116.35, 50.0),
            ),
        )

        val cycling = ActivityRecordMapper.toRecords(activity.copy(typeKey = "cycling"), 12, detail)
        val cyclingSession = cycling.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(1, cycling.filterIsInstance<HeartRateRecord>().size)
        assertEquals(1, cycling.filterIsInstance<SpeedRecord>().size)
        assertEquals(1, cycling.filterIsInstance<PowerRecord>().size)
        assertTrue(cyclingSession.exerciseRouteResult is ExerciseRouteResult.Data)

        val indoorDetail = detail.copy(routeLocations = emptyList())
        val elliptical = ActivityRecordMapper.toRecords(activity.copy(typeKey = "elliptical"), 12, indoorDetail)
        val ellipticalSession = elliptical.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(1, elliptical.filterIsInstance<HeartRateRecord>().size)
        assertEquals(1, elliptical.filterIsInstance<SpeedRecord>().size)
        assertEquals(1, elliptical.filterIsInstance<PowerRecord>().size)
        assertTrue(ellipticalSession.exerciseRouteResult is ExerciseRouteResult.NoData)
    }

    @Test
    fun `writes active calories elevation gain and sport-specific cadence records when present`() {
        val enriched = activity.copy(
            activeCalories = 285.0,
            elevationGainMeters = 120.5,
        )
        val detail = GarminActivityDetail(
            cadenceSamples = listOf(
                GarminCadenceSample(Instant.parse("2026-03-08T02:05:00Z"), 88.0),
                GarminCadenceSample(Instant.parse("2026-03-08T02:10:00Z"), 92.0),
            ),
        )

        val runRecords = ActivityRecordMapper.toRecords(enriched, 12, detail)
        val activeCal = runRecords.filterIsInstance<ActiveCaloriesBurnedRecord>().single()
        val elevation = runRecords.filterIsInstance<ElevationGainedRecord>().single()
        val stepsCadence = runRecords.filterIsInstance<StepsCadenceRecord>().single()

        assertEquals("garmin-activity-42-active-calories", activeCal.metadata.clientRecordId)
        assertEquals(285.0, activeCal.energy.inKilocalories, 0.01)
        assertEquals("garmin-activity-42-elevation", elevation.metadata.clientRecordId)
        assertEquals(120.5, elevation.elevation.inMeters, 0.01)
        assertEquals("garmin-activity-42-steps-cadence", stepsCadence.metadata.clientRecordId)
        assertEquals(2, stepsCadence.samples.size)
        assertEquals(176.0, stepsCadence.samples[0].rate, 0.01)
        assertEquals(184.0, stepsCadence.samples[1].rate, 0.01)
        assertTrue(runRecords.filterIsInstance<CyclingPedalingCadenceRecord>().isEmpty())

        val bikeRecords = ActivityRecordMapper.toRecords(
            enriched.copy(typeKey = "cycling", elevationGainMeters = null),
            12,
            detail.copy(elevationGainMeters = 45.0),
        )
        val bikeElevation = bikeRecords.filterIsInstance<ElevationGainedRecord>().single()
        val bikeCadence = bikeRecords.filterIsInstance<CyclingPedalingCadenceRecord>().single()
        assertEquals(45.0, bikeElevation.elevation.inMeters, 0.01)
        assertEquals("garmin-activity-42-cycling-cadence", bikeCadence.metadata.clientRecordId)
        assertEquals(2, bikeCadence.samples.size)
        assertEquals(88.0, bikeCadence.samples[0].revolutionsPerMinute, 0.01)
        assertTrue(bikeRecords.filterIsInstance<StepsCadenceRecord>().isEmpty())
    }
}
