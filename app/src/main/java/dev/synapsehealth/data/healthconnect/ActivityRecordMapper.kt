package dev.synapsehealth.data.healthconnect

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Velocity
import dev.synapsehealth.data.garmin.GarminActivity
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.roundToLong

data class GarminHeartRateSample(val time: Instant, val bpm: Long)

data class GarminSpeedSample(val time: Instant, val metersPerSecond: Double)

data class GarminPowerSample(val time: Instant, val watts: Double)

data class GarminCadenceSample(val time: Instant, val ratePerMinute: Double)

data class GarminLocationSample(
    val time: Instant,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double? = null,
)

data class GarminActivityDetail(
    val heartRateSamples: List<GarminHeartRateSample> = emptyList(),
    val speedSamples: List<GarminSpeedSample> = emptyList(),
    val powerSamples: List<GarminPowerSample> = emptyList(),
    val cadenceSamples: List<GarminCadenceSample> = emptyList(),
    val routeLocations: List<GarminLocationSample> = emptyList(),
    val elevationGainMeters: Double? = null,
)

object ActivityRecordMapper {
    private val garminDevice = Device(type = Device.TYPE_WATCH, manufacturer = "Garmin")

    fun mapExerciseType(typeKey: String): Int? = when (typeKey) {
        "running",
        "trail_running",
        "track_running",
        "street_running",
        "ultra_run",
        "obstacle_run",
        -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING

        "treadmill_running",
        "indoor_running",
        "virtual_run",
        -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL

        "elliptical" -> ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL

        // Samsung Health maps EXERCISE_TYPE_STRENGTH_TRAINING to "Other workout";
        // EXERCISE_TYPE_WEIGHTLIFTING matches Samsung Health's "Weight machines".
        "strength_training" -> ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING

        "badminton" -> ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON

        "lap_swimming",
        "swimming",
        -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL

        "open_water_swimming" -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER

        "cycling",
        "road_biking",
        "mountain_biking",
        "gravel_cycling",
        "cyclocross",
        "track_cycling",
        "bmx",
        "recumbent_cycling",
        "e_bike_fitness",
        "e_bike_mountain",
        -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING

        "indoor_cycling",
        "virtual_ride",
        -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY

        "walking",
        "casual_walking",
        "speed_walking",
        -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING

        "hiking" -> ExerciseSessionRecord.EXERCISE_TYPE_HIKING

        "indoor_rowing",
        "rowing_v2",
        -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE

        "rowing" -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING

        "stair_climbing" -> ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE

        "yoga" -> ExerciseSessionRecord.EXERCISE_TYPE_YOGA
        "pilates" -> ExerciseSessionRecord.EXERCISE_TYPE_PILATES
        "hiit",
        "indoor_cardio",
        "cardio_training",
        -> ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING

        "tennis",
        "tennis_v2",
        -> ExerciseSessionRecord.EXERCISE_TYPE_TENNIS

        "table_tennis" -> ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS
        "squash" -> ExerciseSessionRecord.EXERCISE_TYPE_SQUASH
        "basketball" -> ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL
        "soccer" -> ExerciseSessionRecord.EXERCISE_TYPE_SOCCER
        "volleyball" -> ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL
        "golf" -> ExerciseSessionRecord.EXERCISE_TYPE_GOLF
        "boxing" -> ExerciseSessionRecord.EXERCISE_TYPE_BOXING

        "rock_climbing",
        "indoor_climbing",
        "bouldering",
        -> ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING

        "resort_skiing",
        "resort_skiing_snowboarding_ws",
        "backcountry_skiing",
        "cross_country_skiing_ws",
        -> ExerciseSessionRecord.EXERCISE_TYPE_SKIING

        "snowboarding_ws",
        "resort_snowboarding",
        -> ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING

        "skating_ws",
        "inline_skating",
        -> ExerciseSessionRecord.EXERCISE_TYPE_SKATING

        "stand_up_paddleboarding_v2",
        "kayaking_v2",
        -> ExerciseSessionRecord.EXERCISE_TYPE_PADDLING

        else -> null
    }

    internal fun resolveZoneOffset(start: Instant, localStart: LocalDateTime): ZoneOffset {
        val diffSeconds = Duration.between(start, localStart.toInstant(ZoneOffset.UTC)).seconds
        return ZoneOffset.ofTotalSeconds(diffSeconds.coerceIn(-18L * 3600L, 18L * 3600L).toInt())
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
        val zoneOffset = resolveZoneOffset(start, activity.localStart)

        val idPrefix = "garmin-activity-${activity.id}"
        val sessionMetadata = Metadata.activelyRecorded(
            device = garminDevice,
            clientRecordId = idPrefix,
            clientRecordVersion = version,
        )

        val route = if (includeRoute && detail != null) {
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
                startZoneOffset = zoneOffset,
                endTime = end,
                endZoneOffset = zoneOffset,
                metadata = sessionMetadata,
                exerciseType = exerciseType,
                title = activity.name,
                exerciseRoute = route,
            ),
        )

        val calories = activity.calories?.takeIf { it > 0.0 }
        if (calories != null) {
            records.add(
                TotalCaloriesBurnedRecord(
                    startTime = start,
                    startZoneOffset = zoneOffset,
                    endTime = end,
                    endZoneOffset = zoneOffset,
                    energy = Energy.kilocalories(calories),
                    metadata = Metadata.activelyRecorded(
                        device = garminDevice,
                        clientRecordId = "$idPrefix-calories",
                        clientRecordVersion = version,
                    ),
                ),
            )
        }

        val activeCalories = activity.activeCalories?.takeIf { it > 0.0 }
        if (activeCalories != null) {
            records.add(
                ActiveCaloriesBurnedRecord(
                    startTime = start,
                    startZoneOffset = zoneOffset,
                    endTime = end,
                    endZoneOffset = zoneOffset,
                    energy = Energy.kilocalories(activeCalories),
                    metadata = Metadata.activelyRecorded(
                        device = garminDevice,
                        clientRecordId = "$idPrefix-active-calories",
                        clientRecordVersion = version,
                    ),
                ),
            )
        }

        val elevationGain = (activity.elevationGainMeters ?: detail?.elevationGainMeters)?.takeIf { it > 0.0 }
        if (elevationGain != null) {
            records.add(
                ElevationGainedRecord(
                    startTime = start,
                    startZoneOffset = zoneOffset,
                    endTime = end,
                    endZoneOffset = zoneOffset,
                    elevation = Length.meters(elevationGain),
                    metadata = Metadata.activelyRecorded(
                        device = garminDevice,
                        clientRecordId = "$idPrefix-elevation",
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
                    startZoneOffset = zoneOffset,
                    endTime = end,
                    endZoneOffset = zoneOffset,
                    distance = Length.meters(distance),
                    metadata = Metadata.activelyRecorded(
                        device = garminDevice,
                        clientRecordId = "$idPrefix-distance",
                        clientRecordVersion = version,
                    ),
                ),
            )
        }

        if (detail != null) {
            val hrSamples = detail.heartRateSamples
                .filter { !it.time.isBefore(start) && !it.time.isAfter(end) && it.bpm in 1L..300L }
                .map { HeartRateRecord.Sample(time = it.time, beatsPerMinute = it.bpm) }
            if (hrSamples.isNotEmpty()) {
                records.add(
                    HeartRateRecord(
                        startTime = start,
                        startZoneOffset = zoneOffset,
                        endTime = end,
                        endZoneOffset = zoneOffset,
                        samples = hrSamples,
                        metadata = Metadata.activelyRecorded(
                            device = garminDevice,
                            clientRecordId = "$idPrefix-hr",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }

            val speedSamples = detail.speedSamples
                .filter {
                    !it.time.isBefore(start) &&
                        !it.time.isAfter(end) &&
                        it.metersPerSecond.isFinite() &&
                        it.metersPerSecond in 0.0..100.0
                }
                .map { SpeedRecord.Sample(time = it.time, speed = Velocity.metersPerSecond(it.metersPerSecond)) }
            if (speedSamples.isNotEmpty()) {
                records.add(
                    SpeedRecord(
                        startTime = start,
                        startZoneOffset = zoneOffset,
                        endTime = end,
                        endZoneOffset = zoneOffset,
                        samples = speedSamples,
                        metadata = Metadata.activelyRecorded(
                            device = garminDevice,
                            clientRecordId = "$idPrefix-speed",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }

            val powerSamples = detail.powerSamples
                .filter {
                    !it.time.isBefore(start) &&
                        !it.time.isAfter(end) &&
                        it.watts.isFinite() &&
                        it.watts in 0.0..10_000.0
                }
                .map { PowerRecord.Sample(time = it.time, power = Power.watts(it.watts)) }
            if (powerSamples.isNotEmpty()) {
                records.add(
                    PowerRecord(
                        startTime = start,
                        startZoneOffset = zoneOffset,
                        endTime = end,
                        endZoneOffset = zoneOffset,
                        samples = powerSamples,
                        metadata = Metadata.activelyRecorded(
                            device = garminDevice,
                            clientRecordId = "$idPrefix-power",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }

            val cadenceSamples = detail.cadenceSamples.filter {
                !it.time.isBefore(start) &&
                    !it.time.isAfter(end) &&
                    it.ratePerMinute.isFinite() &&
                    it.ratePerMinute in 1.0..300.0
            }
            if (cadenceSamples.isNotEmpty()) {
                when (exerciseType) {
                    ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
                    ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
                    -> records.add(
                        CyclingPedalingCadenceRecord(
                            startTime = start,
                            startZoneOffset = zoneOffset,
                            endTime = end,
                            endZoneOffset = zoneOffset,
                            samples = cadenceSamples.map {
                                CyclingPedalingCadenceRecord.Sample(
                                    time = it.time,
                                    revolutionsPerMinute = it.ratePerMinute,
                                )
                            },
                            metadata = Metadata.activelyRecorded(
                                device = garminDevice,
                                clientRecordId = "$idPrefix-cycling-cadence",
                                clientRecordVersion = version,
                            ),
                        ),
                    )

                    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
                    ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
                    ExerciseSessionRecord.EXERCISE_TYPE_HIKING,
                    ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE,
                    -> records.add(
                        StepsCadenceRecord(
                            startTime = start,
                            startZoneOffset = zoneOffset,
                            endTime = end,
                            endZoneOffset = zoneOffset,
                            samples = cadenceSamples.map {
                                // Garmin FIT running/walking cadence is single-foot strides/min;
                                // Health Connect StepsCadenceRecord expects steps/min (both feet = 2x).
                                StepsCadenceRecord.Sample(
                                    time = it.time,
                                    rate = (it.ratePerMinute * 2.0).coerceIn(1.0, 400.0),
                                )
                            },
                            metadata = Metadata.activelyRecorded(
                                device = garminDevice,
                                clientRecordId = "$idPrefix-steps-cadence",
                                clientRecordVersion = version,
                            ),
                        ),
                    )
                }
            }
        }

        return records
    }
}
