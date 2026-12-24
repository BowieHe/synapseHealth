package dev.synapsehealth.data.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import dev.synapsehealth.data.garmin.GarminActivity

interface ActivityGateway {
    suspend fun hasRequiredWritePermissions(): Boolean
    suspend fun hasRouteWritePermission(): Boolean
    suspend fun insert(records: List<Record>)
}

class HealthConnectActivityGateway(private val client: HealthConnectClient) : ActivityGateway {
    override suspend fun hasRequiredWritePermissions(): Boolean =
        client.permissionController.getGrantedPermissions().containsAll(REQUIRED_WRITE_PERMISSIONS)

    override suspend fun hasRouteWritePermission(): Boolean =
        client.permissionController.getGrantedPermissions().contains(ROUTE_WRITE_PERMISSION)

    override suspend fun insert(records: List<Record>) {
        if (records.isNotEmpty()) client.insertRecords(records)
    }

    companion object {
        val ROUTE_WRITE_PERMISSION = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE
        val REQUIRED_WRITE_PERMISSIONS = setOf(
            HealthPermission.getWritePermission(ExerciseSessionRecord::class),
            HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
            HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getWritePermission(DistanceRecord::class),
            HealthPermission.getWritePermission(ElevationGainedRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(SpeedRecord::class),
            HealthPermission.getWritePermission(PowerRecord::class),
            HealthPermission.getWritePermission(StepsCadenceRecord::class),
            HealthPermission.getWritePermission(CyclingPedalingCadenceRecord::class),
        )
        val ALL_WRITE_PERMISSIONS = REQUIRED_WRITE_PERMISSIONS + ROUTE_WRITE_PERMISSION
    }
}

class ActivityWriter(private val gateway: ActivityGateway) {
    suspend fun write(items: List<Pair<GarminActivity, GarminActivityDetail?>>, version: Long) {
        check(gateway.hasRequiredWritePermissions()) { "Health Connect exercise write permissions are required" }
        val includeRoute = gateway.hasRouteWritePermission()
        val records = items.flatMap { (activity, detail) ->
            ActivityRecordMapper.toRecords(activity, version, detail, includeRoute = includeRoute)
        }
        if (records.isNotEmpty()) gateway.insert(records)
    }
}
