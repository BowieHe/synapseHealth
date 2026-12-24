package dev.garminhealthsync.data.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.WeightRecord

interface WellnessGateway {
    suspend fun hasWritePermissions(): Boolean
    suspend fun insert(records: List<Record>)
}

class HealthConnectWellnessGateway(private val client: HealthConnectClient) : WellnessGateway {
    override suspend fun hasWritePermissions(): Boolean =
        client.permissionController.getGrantedPermissions().containsAll(WRITE_PERMISSIONS)

    override suspend fun insert(records: List<Record>) {
        if (records.isEmpty()) return
        for (chunk in records.chunked(BATCH_SIZE)) {
            client.insertRecords(chunk)
        }
    }

    companion object {
        private const val BATCH_SIZE = 500
        val WRITE_PERMISSIONS = setOf(
            HealthPermission.getWritePermission(SleepSessionRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(OxygenSaturationRecord::class),
            HealthPermission.getWritePermission(WeightRecord::class),
            HealthPermission.getWritePermission(BodyFatRecord::class),
        )
    }
}

class WellnessWriter(private val gateway: WellnessGateway) {
    suspend fun write(records: List<Record>) {
        check(gateway.hasWritePermissions()) { "Health Connect wellness write permissions are required" }
        if (records.isNotEmpty()) gateway.insert(records)
    }
}
