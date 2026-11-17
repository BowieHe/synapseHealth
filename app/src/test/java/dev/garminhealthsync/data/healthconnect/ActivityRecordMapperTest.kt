package dev.garminhealthsync.data.healthconnect

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import dev.garminhealthsync.data.garmin.GarminActivity
import java.time.Instant
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityRecordMapperTest {
    private val activity = GarminActivity(
        42L, "Run", "running", Instant.parse("2026-03-08T02:00:00Z"),
        LocalDateTime.parse("2026-03-08T10:00:00"), 1800.0, 1900.0, 5000.0, 320.0, 145.0, 170.0,
    )

    @Test
    fun `maps requested activity types and ignores unrelated activities`() {
        val types = mapOf(
            "running" to ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            "treadmill_running" to ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
            "elliptical" to ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL,
            "strength_training" to ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            "badminton" to ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON,
        )
        for ((key, expected) in types) {
            val records = ActivityRecordMapper.toRecords(activity.copy(typeKey = key), 12)
            assertEquals(expected, records.filterIsInstance<ExerciseSessionRecord>().single().exerciseType)
        }
        assertTrue(ActivityRecordMapper.toRecords(activity.copy(typeKey = "cycling"), 12).isEmpty())
    }

    @Test
    fun `maps elapsed interval and stable identifiers without inventing heart rate samples`() {
        val records = ActivityRecordMapper.toRecords(activity, 12)
        val session = records.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(Instant.parse("2026-03-08T02:31:40Z"), session.endTime)
        assertEquals("garmin-activity-42", session.metadata.clientRecordId)
        assertEquals(12L, session.metadata.clientRecordVersion)
        assertEquals(1, records.filterIsInstance<ActiveCaloriesBurnedRecord>().size)
        assertEquals(1, records.filterIsInstance<DistanceRecord>().size)
        assertEquals(3, records.size)
    }

    @Test
    fun `includes heart rate curve and gps route only for outdoor running`() {
        val detail = GarminActivityDetail(
            heartRateSamples = listOf(
                GarminHeartRateSample(Instant.parse("2026-03-08T02:05:00Z"), 150L),
                GarminHeartRateSample(Instant.parse("2026-03-08T02:10:00Z"), 162L),
            ),
            routeLocations = listOf(
                GarminLocationSample(Instant.parse("2026-03-08T02:05:00Z"), 39.96, 116.35, 50.0),
            ),
        )

        val outdoor = ActivityRecordMapper.toRecords(activity.copy(typeKey = "running"), 12, detail)
        val outdoorSession = outdoor.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(1, outdoor.filterIsInstance<androidx.health.connect.client.records.HeartRateRecord>().size)
        assertTrue(outdoorSession.exerciseRouteResult is androidx.health.connect.client.records.ExerciseRouteResult.Data)

        val treadmill = ActivityRecordMapper.toRecords(activity.copy(typeKey = "treadmill_running"), 12, detail)
        val treadmillSession = treadmill.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(0, treadmill.filterIsInstance<androidx.health.connect.client.records.HeartRateRecord>().size)
        assertTrue(treadmillSession.exerciseRouteResult is androidx.health.connect.client.records.ExerciseRouteResult.NoData)
    }
}