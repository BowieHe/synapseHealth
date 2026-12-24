package dev.synapsehealth.domain

import dev.synapsehealth.data.local.ScaleMeasurementLedger
import dev.synapsehealth.data.local.StoredScaleMeasurement
import dev.synapsehealth.scale.api.ScaleReading
import dev.synapsehealth.scale.api.ScaleUserProfile
import dev.synapsehealth.scale.bia.BodyCompositionCalculator
import java.time.Instant
import java.time.ZoneId

data class WeighInRecordResult(
    val stored: StoredScaleMeasurement,
    val synced: Boolean,
    val syncError: Throwable? = null,
)

class ScaleWeighInCoordinator(
    private val ledger: ScaleMeasurementLedger,
    private val destination: BodyMeasurementDestination,
) {
    suspend fun recordAndSync(
        reading: ScaleReading,
        profile: ScaleUserProfile,
        driverId: String,
        deviceName: String,
        version: Long,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): WeighInRecordResult {
        val ageYears = profile.ageYears(now.atZone(zone).year)
        val composition = BodyCompositionCalculator.calculate(
            weightKg = reading.weightKg,
            impedanceOhm = reading.impedanceOhm,
            profile = profile,
            ageYears = ageYears,
        )
        val measurement = BodyMeasurement(
            id = "${driverId}-${now.epochSecond}",
            measuredAt = now,
            zoneOffset = zone.rules.getOffset(now),
            driverId = driverId,
            deviceName = deviceName,
            weightKg = reading.weightKg,
            rawImpedanceOhm = reading.impedanceOhm,
            secondaryImpedanceOhm = reading.secondaryImpedanceOhm,
            heartRateBpm = reading.heartRateBpm,
            profileSnapshot = profile,
            bmi = composition.bmi,
            bodyFatPercent = composition.bodyFatPercent,
            bmrKcalPerDay = composition.bmrKcalPerDay,
            leanBodyMassKg = composition.leanBodyMassKg,
            bodyWaterMassKg = composition.bodyWaterMassKg,
            boneMassKg = composition.boneMassKg,
            visceralFatIndex = composition.visceralFatIndex,
            proteinPercent = composition.proteinPercent,
            skeletalMusclePercent = composition.skeletalMusclePercent,
        )
        val initial = StoredScaleMeasurement(measurement = measurement, syncedDestinations = emptySet())
        ledger.append(initial)

        return try {
            destination.write(listOf(measurement), version)
            ledger.markSynced(measurement.id, destination.id)
            WeighInRecordResult(
                stored = initial.copy(syncedDestinations = setOf(destination.id)),
                synced = true,
            )
        } catch (error: Throwable) {
            WeighInRecordResult(
                stored = initial,
                synced = false,
                syncError = error,
            )
        }
    }

    suspend fun retryUnsynced(version: Long): Int {
        val unsynced = ledger.list().filter { destination.id !in it.syncedDestinations }
        if (unsynced.isEmpty()) return 0
        destination.write(unsynced.map { it.measurement }, version)
        for (item in unsynced) {
            ledger.markSynced(item.measurement.id, destination.id)
        }
        return unsynced.size
    }
}
