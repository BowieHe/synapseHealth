package dev.synapsehealth.domain

import dev.synapsehealth.scale.api.ScaleUserProfile
import java.time.Instant
import java.time.ZoneOffset

data class BodyMeasurement(
    val id: String,
    val measuredAt: Instant,
    val zoneOffset: ZoneOffset,
    val driverId: String,
    val deviceName: String,
    val weightKg: Double,
    val rawImpedanceOhm: Double?,
    val secondaryImpedanceOhm: Double?,
    val heartRateBpm: Int?,
    val profileSnapshot: ScaleUserProfile,
    val bmi: Double,
    val bodyFatPercent: Double?,
    val bmrKcalPerDay: Double?,
    val leanBodyMassKg: Double?,
    val bodyWaterMassKg: Double?,
    val boneMassKg: Double?,
    val visceralFatIndex: Double?,
    val proteinPercent: Double?,
    val skeletalMusclePercent: Double?,
)
