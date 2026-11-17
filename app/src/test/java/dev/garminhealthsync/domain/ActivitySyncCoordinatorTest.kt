package dev.garminhealthsync.domain

import dev.garminhealthsync.data.garmin.GarminActivity
import dev.garminhealthsync.data.healthconnect.GarminActivityDetail
import dev.garminhealthsync.data.healthconnect.GarminHeartRateSample
import dev.garminhealthsync.data.healthconnect.GarminLocationSample
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ActivitySyncCoordinatorTest {
    @Test
    fun `downloads detail only for outdoor running and advances cursor after write`() = runBlocking {
        val state = FakeProgress()
        val fetchedDetails = mutableListOf<Long>()
        val written = mutableListOf<Pair<GarminActivity, GarminActivityDetail?>>()
        val run = activity(1L, "running")
        val treadmill = activity(2L, "treadmill_running")
        val cycling = activity(3L, "cycling")
        val pageSource = ActivityPageSource { _, _, _ -> listOf(run, treadmill, cycling) }
        val detailSource = ActivityDetailSource { id ->
            fetchedDetails.add(id)
            GarminActivityDetail(
                heartRateSamples = listOf(GarminHeartRateSample(Instant.parse("2026-03-08T02:05:00Z"), 150L)),
                routeLocations = listOf(GarminLocationSample(Instant.parse("2026-03-08T02:05:00Z"), 39.96, 116.35)),
            )
        }
        val sink = ActivitySink { items, _ -> written.addAll(items) }
        val coordinator = ActivitySyncCoordinator(pageSource, detailSource, sink, state)

        val summary = coordinator.sync(LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-10"))

        assertEquals(3, summary.fetched)
        assertEquals(2, summary.written)
        assertEquals(setOf("cycling"), summary.skippedTypes)
        assertEquals(listOf(1L), fetchedDetails)
        assertEquals(2, written.size)
        assertEquals(1L, written[0].first.id)
        assertEquals(1, written[0].second!!.heartRateSamples.size)
        assertEquals(2L, written[1].first.id)
        assertEquals(null, written[1].second)
        assertEquals(LocalDate.parse("2026-03-11"), state.nextDay)
    }

    private fun activity(id: Long, typeKey: String) = GarminActivity(
        id = id,
        name = typeKey,
        typeKey = typeKey,
        start = Instant.parse("2026-03-08T02:00:00Z"),
        localStart = LocalDateTime.parse("2026-03-08T10:00:00"),
        durationSeconds = 1800.0,
        elapsedSeconds = 1800.0,
        distanceMeters = 3000.0,
        calories = 250.0,
        averageHeartRate = 140.0,
        maxHeartRate = 165.0,
    )

    private class FakeProgress : ActivitySyncProgress {
        var nextDay: LocalDate? = null
        var version = 0L
        override fun readNextDay(): LocalDate? = nextDay
        override fun saveNextDay(day: LocalDate) { nextDay = day }
        override fun reserveVersion(): Long = ++version
    }
}
