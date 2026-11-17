package dev.garminhealthsync.domain

import dev.garminhealthsync.data.garmin.GarminDailySteps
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
        assertEquals(LocalDate.parse("2026-01-31"), state.nextDay)
        fail = false
        coordinator.sync(first, last, ZoneId.of("UTC"))

        assertEquals(LocalDate.parse("2026-01-31"), ranges.last().first)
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

    private class FakeProgress : StepsSyncProgress {
        var nextDay: LocalDate? = null
        val versions = mutableListOf<Long>()
        override fun readNextDay() = nextDay
        override fun saveNextDay(day: LocalDate) { nextDay = day }
        override fun reserveVersion(): Long = (versions.size + 1L).also { versions.add(it) }
    }
}