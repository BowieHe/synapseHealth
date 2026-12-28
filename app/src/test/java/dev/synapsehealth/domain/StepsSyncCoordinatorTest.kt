package dev.synapsehealth.domain

import dev.synapsehealth.data.garmin.GarminDailySteps
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StepsSyncCoordinatorTest {
    @Test
    fun `failed window resumes without advancing checkpoint`() = runBlocking {
        val state = FakeProgress()
        val ranges = mutableListOf<Pair<LocalDate, LocalDate>>()
        val source = StepsSource { start, end ->
            ranges.add(start to end)
            listOf(GarminDailySteps(start, 1234))
        }
        var fail = true
        val sink = StepsSink { _, _ -> if (fail && ranges.size == 2) error("write failed") }
        val coordinator = StepsSyncCoordinator(source, sink, state)
        val first = LocalDate.parse("2026-01-01")
        val last = LocalDate.parse("2026-02-05")

        assertTrue(runCatching { coordinator.sync(first, last, ZoneId.of("UTC")) }.isFailure)
        assertEquals(LocalDate.parse("2026-01-29"), state.nextDay)
        fail = false
        coordinator.sync(first, last, ZoneId.of("UTC"))

        assertEquals(LocalDate.parse("2026-01-29"), ranges.last().first)
        assertEquals(LocalDate.parse("2026-02-06"), state.nextDay)
        assertEquals(listOf(1L, 2L, 3L), state.versions)
    }

    @Test
    fun `completed sync refreshes the last three days`() = runBlocking {
        val state = FakeProgress()
        val ranges = mutableListOf<Pair<LocalDate, LocalDate>>()
        val source = StepsSource { start, end -> ranges.add(start to end); emptyList() }
        val coordinator = StepsSyncCoordinator(source, StepsSink { _, _ -> }, state)
        val start = LocalDate.parse("2026-01-01")
        val end = LocalDate.parse("2026-01-10")

        coordinator.sync(start, end, ZoneId.of("UTC"))
        coordinator.sync(start, end, ZoneId.of("UTC"))

        assertEquals(LocalDate.parse("2026-01-08") to end, ranges.last())
    }

    @Test
    fun `next day sync also refreshes the preceding two days`() = runBlocking {
        val state = FakeProgress()
        val ranges = mutableListOf<Pair<LocalDate, LocalDate>>()
        val source = StepsSource { start, end -> ranges.add(start to end); emptyList() }
        val coordinator = StepsSyncCoordinator(source, StepsSink { _, _ -> }, state)
        val start = LocalDate.parse("2026-01-01")

        coordinator.sync(start, LocalDate.parse("2026-01-10"), ZoneId.of("UTC"))
        coordinator.sync(start, LocalDate.parse("2026-01-11"), ZoneId.of("UTC"))

        assertEquals(LocalDate.parse("2026-01-09") to LocalDate.parse("2026-01-11"), ranges.last())
    }

    @Test
    fun `current day interval uses the time after the data is fetched`() = runBlocking {
        val day = LocalDate.parse("2026-03-08")
        var now = Instant.parse("2026-03-08T10:00:00Z")
        var written: DailySteps? = null
        val source = StepsSource { _, _ ->
            now = Instant.parse("2026-03-08T11:00:00Z")
            listOf(GarminDailySteps(day, 1234))
        }
        val sink = StepsSink { records, _ -> written = records.single() }
        val coordinator = StepsSyncCoordinator(source, sink, FakeProgress(), now = { now })

        coordinator.sync(day, day, ZoneId.of("UTC"))

        assertEquals(Instant.parse("2026-03-08T11:00:00Z"), written!!.endTime)
    }

    @Test
    fun `reports actual incremental range supports ignoreCursor backfill and emits fetched daily steps`() = runBlocking {
        val state = FakeProgress()
        val captured = mutableListOf<GarminDailySteps>()
        val source = StepsSource { start, end ->
            listOf(GarminDailySteps(start, 4500L), GarminDailySteps(end, 8200L))
        }
        val coordinator = StepsSyncCoordinator(source, StepsSink { _, _ -> }, state)
        val start = LocalDate.parse("2026-01-01")
        val end = LocalDate.parse("2026-01-10")

        val first = coordinator.sync(start, end, ZoneId.of("UTC"), onDailySteps = { captured.add(it) })
        assertEquals(start, first.actualStart)
        assertEquals(end, first.actualEnd)
        assertTrue(captured.any { it.date == start && it.count == 4500L })

        val incremental = coordinator.sync(start, end, ZoneId.of("UTC"))
        assertEquals(LocalDate.parse("2026-01-08"), incremental.actualStart)
        assertEquals(end, incremental.actualEnd)

        val backfill = coordinator.sync(start, end, ZoneId.of("UTC"), ignoreCursor = true)
        assertEquals(start, backfill.actualStart)
        assertEquals(end, backfill.actualEnd)
    }

    private class FakeProgress : StepsSyncProgress {
        var nextDay: LocalDate? = null
        val versions = mutableListOf<Long>()
        override fun readNextDay() = nextDay
        override fun saveNextDay(day: LocalDate) { nextDay = day }
        override fun reserveVersion(): Long = (versions.size + 1L).also { versions.add(it) }
    }
}