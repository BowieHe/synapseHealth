package dev.synapsehealth.data.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import dev.synapsehealth.domain.BodyMeasurement
import dev.synapsehealth.domain.BodyMeasurementDestination

class HealthConnectBodyMeasurementDestination(
    private val client: HealthConnectClient,
) : BodyMeasurementDestination {

    override val id: String = DESTINATION_ID

    suspend fun hasWritePermissions(): Boolean =
        client.permissionController.getGrantedPermissions().containsAll(WRITE_PERMISSIONS)

    override suspend fun write(measurements: List<BodyMeasurement>, version: Long) {
        check(hasWritePermissions()) { "Health Connect body composition write permissions are required" }
        val records = measurements.flatMap { toRecords(it, version) }
        if (records.isEmpty()) return
        for (chunk in records.chunked(BATCH_SIZE)) {
            client.insertRecords(chunk)
        }
    }

    companion object {
        const val DESTINATION_ID = "health_connect"
        private const val BATCH_SIZE = 500

        val WRITE_PERMISSIONS = setOf(
            HealthPermission.getWritePermission(WeightRecord::class),
            HealthPermission.getWritePermission(BodyFatRecord::class),
            HealthPermission.getWritePermission(BasalMetabolicRateRecord::class),
            HealthPermission.getWritePermission(LeanBodyMassRecord::class),
            HealthPermission.getWritePermission(BodyWaterMassRecord::class),
            HealthPermission.getWritePermission(BoneMassRecord::class),
        )

        fun toRecords(measurement: BodyMeasurement, version: Long): List<Record> {
            if (measurement.weightKg !in 1.0..350.0) return emptyList()
            val device = Device(
                type = Device.TYPE_SCALE,
                manufacturer = manufacturerFor(measurement.driverId),
                model = measurement.deviceName.takeIf { it.isNotBlank() },
            )
            val prefix = "scale-${measurement.id}"
            val records = mutableListOf<Record>(
                WeightRecord(
                    time = measurement.measuredAt,
                    zoneOffset = measurement.zoneOffset,
                    weight = Mass.kilograms(measurement.weightKg),
                    metadata = Metadata.activelyRecorded(
                        device = device,
                        clientRecordId = "$prefix-weight",
                        clientRecordVersion = version,
                    ),
                ),
            )
            measurement.bodyFatPercent?.takeIf { it in 1.0..99.0 }?.let { pct ->
                records.add(
                    BodyFatRecord(
                        time = measurement.measuredAt,
                        zoneOffset = measurement.zoneOffset,
                        percentage = Percentage(pct),
                        metadata = Metadata.activelyRecorded(
                            device = device,
                            clientRecordId = "$prefix-body-fat",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }
            measurement.bmrKcalPerDay?.takeIf { it in 300.0..10_000.0 }?.let { kcal ->
                records.add(
                    BasalMetabolicRateRecord(
                        time = measurement.measuredAt,
                        zoneOffset = measurement.zoneOffset,
                        basalMetabolicRate = Power.kilocaloriesPerDay(kcal),
                        metadata = Metadata.activelyRecorded(
                            device = device,
                            clientRecordId = "$prefix-bmr",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }
            measurement.leanBodyMassKg?.takeIf { it in 1.0..350.0 }?.let { kg ->
                records.add(
                    LeanBodyMassRecord(
                        time = measurement.measuredAt,
                        zoneOffset = measurement.zoneOffset,
                        mass = Mass.kilograms(kg),
                        metadata = Metadata.activelyRecorded(
                            device = device,
                            clientRecordId = "$prefix-lbm",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }
            measurement.bodyWaterMassKg?.takeIf { it in 1.0..300.0 }?.let { kg ->
                records.add(
                    BodyWaterMassRecord(
                        time = measurement.measuredAt,
                        zoneOffset = measurement.zoneOffset,
                        mass = Mass.kilograms(kg),
                        metadata = Metadata.activelyRecorded(
                            device = device,
                            clientRecordId = "$prefix-body-water",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }
            measurement.boneMassKg?.takeIf { it in 0.2..20.0 }?.let { kg ->
                records.add(
                    BoneMassRecord(
                        time = measurement.measuredAt,
                        zoneOffset = measurement.zoneOffset,
                        mass = Mass.kilograms(kg),
                        metadata = Metadata.activelyRecorded(
                            device = device,
                            clientRecordId = "$prefix-bone-mass",
                            clientRecordVersion = version,
                        ),
                    ),
                )
            }
            return records
        }

        private fun manufacturerFor(driverId: String): String = when {
            driverId.startsWith("afu.wl") -> "Welland"
            driverId.startsWith("afu.bh") -> "Boohee"
            driverId.startsWith("xiaomi") -> "Xiaomi"
            else -> "SynapseHealth"
        }
    }
}
