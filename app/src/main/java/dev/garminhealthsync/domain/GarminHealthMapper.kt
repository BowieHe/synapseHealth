package dev.garminhealthsync.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class DailySteps(
    val clientRecordId: String,
    val count: Long,
    val startTime: Instant,
    val endTime: Instant,
)

object GarminHealthMapper {
    fun steps(date: LocalDate, zone: ZoneId, count: Long?): DailySteps? {
        if (count == null || count !in 1..1_000_000) return null
        return DailySteps(
            clientRecordId = "garmin-steps-$date",
            count = count,
            startTime = date.atStartOfDay(zone).toInstant(),
            endTime = date.plusDays(1).atStartOfDay(zone).toInstant(),
        )
    }
}