package dev.synapsehealth.data.healthconnect

import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import dev.synapsehealth.domain.DailySteps
import java.time.ZoneId

object StepsRecordMapper {
    fun toRecord(
        steps: DailySteps,
        version: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): StepsRecord = StepsRecord(
        startTime = steps.startTime,
        startZoneOffset = zone.rules.getOffset(steps.startTime),
        endTime = steps.endTime,
        endZoneOffset = zone.rules.getOffset(steps.endTime),
        count = steps.count,
        metadata = Metadata.unknownRecordingMethod(
            clientRecordId = steps.clientRecordId,
            clientRecordVersion = version,
        ),
    )
}