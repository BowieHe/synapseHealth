package dev.garminhealthsync.data.healthconnect

import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import dev.garminhealthsync.domain.DailySteps

object StepsRecordMapper {
    fun toRecord(steps: DailySteps, version: Long): StepsRecord = StepsRecord(
        startTime = steps.startTime,
        startZoneOffset = null,
        endTime = steps.endTime,
        endZoneOffset = null,
        count = steps.count,
        metadata = Metadata.unknownRecordingMethod(
            clientRecordId = steps.clientRecordId,
            clientRecordVersion = version,
        ),
    )
}