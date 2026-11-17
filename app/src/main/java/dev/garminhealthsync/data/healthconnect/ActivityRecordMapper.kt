package dev.garminhealthsync.data.healthconnect

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import dev.garminhealthsync.data.garmin.GarminActivity
import java.time.Instant
import kotlin.math.roundToLong

data class GarminHeartRateSample(val time: Instant, val bpm: Long)

data class GarminLocationSample(
    val time: Instant,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double? = null,
)

data class GarminActivityDetail(
    val heartRateSamples: List<GarminHeartRateSample> = emptyList(),
    val routeLocations: List<GarminLocationSample> = emptyList(),
)

object ActivityRecordMapper {
    private val garminDevice = Device(type = Device.TYPE_WATCH, manufacturer = "Garmin")

    fun isOutdoorRunning(typeKey: String): Boolean = typeKey == "running"

    fun mapExerciseType(typeKey: String): Int? = when (typeKey) {
        "running" -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        "treadmill_running" -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
        "elliptical" -> ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL
        "strength_training" -> ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        "badminton" -> ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON
        else -> null
    }

    fun toRecords(
        activity: GarminActivity,
        version: Long,
        detail: GarminActivityDetail? = null,
        includeRoute: Boolean = true,
    ): List<Record> {
        val exerciseType = mapExerciseType(activity.typeKey) ?: return emptyList()
        val durationSeconds = activity.elapsedSeconds ?: activity.durationSeconds
        if (durationSeconds <= 0.0) return emptyList()
        val start = activity.start
        val end = start.plusMillis((durationSeconds * 1_000.0).roundToLong())
        if (!end.isAfter(start)) return emptyList()

        val idPrefix = "garmin-activity-${activity.id}"
        val sessionMetadata = Metadata.activelyRecorded(
            device = garminDevice,
            clientRecordId = idPrefix,
            clientRecordVersion = version,
        )

        val route = if (includeRoute && isOutdoorRunning(activity.typeKey) && detail != null) {
            val points = detail.routeLocations
                .filter { !it.time.isBefore(start) && it.time.isBefore(end) }
                .map { point ->
                    ExerciseRoute.Location(
                        time = point.time,
                        latitude = point.latitude,
                        longitude = point.longitude,
                        altitude = point.altitudeMeters?.let(Length::meters),
                    )
                }
            if (points.isNotEmpty()) ExerciseRoute(points) else null
        } else {
            null
        }

        val records = mutableListOf<Record>(
            ExerciseSessionRecord(
                startTime = start,
                startZoneOffset = null,
                endTime = end,
                endZoneOffset = null,
                metadata = sessionMetadata,
                exerciseType = exerciseType,
                title = activity.name,
                exerciseRoute = route,
            ),
        )

        val calories = activity.calories?.takeIf { it > 0.0 }
        if (calories != null) {
            records.add(
                ActiveCaloriesBurnedRecord(
                    startTime = start,
                    startZoneOffset = null,
                    endTime = end,
                    endZoneOffset = null,
                    energy = Energy.kilocalories(calories),
                    metadata = Metadata.activelyRecorded(
                        device = garminDevice,
                        clientRecordId = "$idPrefix-calories",
                        clientRecordVersion = version,
                    ),
                ),
            )
        }

        val distance = activity.distanceMeters?.takeIf { it > 0.0 }
        if (distance != null) {
            records.add(
                DistanceRecord(
                    startTime = start,
                    startZoneOffset = null,
                    endTime = end,
                    endZoneOffset = null,
                    distance = Length.meters(distance),
                    metadata = Metadata.activelyRecorded(
                        device = garminDevice,
                        clientRecordId = "$idPrefix-distance",
                        clientRecordVersion = version,
                    ),
                ),
            )
        }

        if (isOutdoorRunning(activity.typeKey) && detail != null) {
            val samples = detail.heartRateSamples
                .filter { !it.time.isBefore(start) && !it.time.isAfter(end) && it.bpm in 1L..300L }
                .map { HeartRateRecord.Sample(time = it.time, beatsPerMinute = it.bpm) }
            if (samples.isNotEmpty()) {
                records.add(
                    HeartRateRecord(
                        startTime = start,
                        startZoneOffset = null,
                        endTime = end,
                        endZoneOffset = null,
                        samples = samples,
                        metadata = Metadata.activelyRecorded(
                            device = garminDevice,
                            clientRecordId = "$idPrefix-hr",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }
        }

        return records
    }
}
