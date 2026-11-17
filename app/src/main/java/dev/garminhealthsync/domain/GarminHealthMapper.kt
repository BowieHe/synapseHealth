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
    fun steps(date: LocalDate, zone: ZoneId, count: Long?, asOf: Instant? = null): DailySteps? {
        if (count == null || count !in 1..1_000_000) return null
        val start = date.atStartOfDay(zone).toInstant()
        val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant()
        val end = asOf?.let { minOf(it, dayEnd) } ?: dayEnd
        if (!end.isAfter(start)) return null
        return DailySteps(
            clientRecordId = "garmin-steps-$date",
            count = count,
            startTime = start,
            endTime = end,
        )
    }
}