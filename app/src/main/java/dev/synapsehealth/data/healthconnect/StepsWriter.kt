package dev.synapsehealth.data.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import dev.synapsehealth.domain.DailySteps
import java.time.ZoneId

interface StepsGateway {
    suspend fun hasWritePermission(): Boolean
    suspend fun insert(records: List<StepsRecord>)
}

class HealthConnectStepsGateway(private val client: HealthConnectClient) : StepsGateway {
    override suspend fun hasWritePermission(): Boolean =
        client.permissionController.getGrantedPermissions().contains(WRITE_PERMISSION)

    override suspend fun insert(records: List<StepsRecord>) {
        client.insertRecords(records)
    }

    companion object {
        val WRITE_PERMISSION = HealthPermission.getWritePermission(StepsRecord::class)
    }
}

class StepsWriter(private val gateway: StepsGateway) {
    suspend fun write(
        steps: List<DailySteps>,
        version: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ) {
        check(gateway.hasWritePermission()) { "Health Connect steps write permission is required" }
        if (steps.isNotEmpty()) gateway.insert(steps.map { StepsRecordMapper.toRecord(it, version, zone) })
    }
}