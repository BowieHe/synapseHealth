package dev.synapsehealth.domain

import dev.synapsehealth.data.garmin.GarminDailySteps
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun interface StepsSource {
    suspend fun fetch(start: LocalDate, endInclusive: LocalDate): List<GarminDailySteps>
}

fun interface StepsSink {
    suspend fun write(steps: List<DailySteps>, version: Long)
}

interface StepsSyncProgress {
    fun readNextDay(): LocalDate?
    fun saveNextDay(day: LocalDate)
    fun reserveVersion(): Long
}

data class StepsSyncSummary(
    val daysWritten: Int,
    val actualStart: LocalDate,
    val actualEnd: LocalDate,
)

class StepsSyncCoordinator(
    private val source: StepsSource,
    private val sink: StepsSink,
    private val progress: StepsSyncProgress,
    private val now: () -> Instant = Instant::now,
    private val pace: suspend () -> Unit = {},
) {
    suspend fun sync(
        start: LocalDate,
        endInclusive: LocalDate,
        zone: ZoneId,
        asOf: Instant? = null,
        ignoreCursor: Boolean = false,
        onDailySteps: (GarminDailySteps) -> Unit = {},
    ): StepsSyncSummary {
        require(!endInclusive.isBefore(start))
        var next = if (ignoreCursor) {
            start
        } else {
            val saved = progress.readNextDay()?.coerceAtLeast(start) ?: start
            saved.coerceAtMost(endInclusive.minusDays(2).coerceAtLeast(start))
        }
        val actualStart = next
        var daysWritten = 0

        while (!next.isAfter(endInclusive)) {
            val end = next.plusDays(27).coerceAtMost(endInclusive)
            val records = source.fetch(next, end)
            require(records.all { !it.date.isBefore(next) && !it.date.isAfter(end) })
            records.forEach(onDailySteps)
            val fetchedAt = asOf ?: now()
            val mapped = records.mapNotNull { GarminHealthMapper.steps(it.date, zone, it.count, fetchedAt) }
            val version = progress.reserveVersion()
            sink.write(mapped, version)
            daysWritten += mapped.size
            next = end.plusDays(1)
            progress.saveNextDay(next)
            if (!next.isAfter(endInclusive)) pace()
        }
        return StepsSyncSummary(
            daysWritten = daysWritten,
            actualStart = actualStart,
            actualEnd = endInclusive,
        )
    }
}