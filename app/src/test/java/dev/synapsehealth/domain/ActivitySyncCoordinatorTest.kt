package dev.synapsehealth.domain

import dev.synapsehealth.data.garmin.GarminActivity
import dev.synapsehealth.data.healthconnect.GarminActivityDetail
import dev.synapsehealth.data.healthconnect.GarminHeartRateSample
import dev.synapsehealth.data.healthconnect.GarminLocationSample
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ActivitySyncCoordinatorTest {
    @Test
    fun `downloads detail for all supported activities and advances cursor after write`() = runBlocking {
        val state = FakeProgress()
        val fetchedDetails = mutableListOf<Long>()
        val written = mutableListOf<Pair<GarminActivity, GarminActivityDetail?>>()
        val run = activity(1L, "running")
        val elliptical = activity(2L, "elliptical")
        val strength = activity(3L, "strength_training")
        val unsupported = activity(4L, "breathwork")
        val pageSource = ActivityPageSource { _, _, _ -> listOf(run, elliptical, strength, unsupported) }
        val detailSource = ActivityDetailSource { id ->
            fetchedDetails.add(id)
            GarminActivityDetail(
                heartRateSamples = listOf(GarminHeartRateSample(Instant.parse("2026-03-08T02:05:00Z"), 150L)),
                routeLocations = if (id == 1L) {
                    listOf(GarminLocationSample(Instant.parse("2026-03-08T02:05:00Z"), 39.96, 116.35))
                } else {
                    emptyList()
                },
            )
        }
        val sink = ActivitySink { items, _ -> written.addAll(items) }
        val coordinator = ActivitySyncCoordinator(pageSource, detailSource, sink, state)

        val summary = coordinator.sync(LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-10"))

        assertEquals(4, summary.fetched)
        assertEquals(3, summary.written)
        assertEquals(setOf("breathwork"), summary.skippedTypes)
        assertEquals(listOf(1L, 2L, 3L), fetchedDetails)
        assertEquals(3, written.size)
        assertEquals(1, written[0].second!!.heartRateSamples.size)
        assertEquals(1, written[1].second!!.heartRateSamples.size)
        assertEquals(1, written[2].second!!.heartRateSamples.size)
        assertEquals(LocalDate.parse("2026-03-11"), state.nextDay)
    }

    @Test
    fun `skips downloading fit detail for unchanged activities that were already synced`() = runBlocking {
        val state = FakeProgress()
        val fetchedDetails = mutableListOf<Long>()
        val written = mutableListOf<Long>()
        val run = activity(1L, "running")
        val elliptical = activity(2L, "elliptical")
        val pageSource = ActivityPageSource { _, _, _ -> listOf(run, elliptical) }
        val detailSource = ActivityDetailSource { id ->
            fetchedDetails.add(id)
            GarminActivityDetail(
                heartRateSamples = listOf(GarminHeartRateSample(Instant.parse("2026-03-08T02:05:00Z"), 150L)),
            )
        }
        val sink = ActivitySink { items, _ -> items.forEach { written.add(it.first.id) } }
        val coordinator = ActivitySyncCoordinator(pageSource, detailSource, sink, state)

        coordinator.sync(LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-10"))
        assertEquals(listOf(1L, 2L), fetchedDetails)
        assertEquals(listOf(1L, 2L), written)

        fetchedDetails.clear()
        written.clear()

        val secondSummary = coordinator.sync(LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-10"))
        assertEquals(2, secondSummary.fetched)
        assertEquals(0, secondSummary.written)
        assertEquals(LocalDate.parse("2026-03-09"), secondSummary.actualStart)
        assertEquals(LocalDate.parse("2026-03-10"), secondSummary.actualEnd)
        assertEquals(emptyList<Long>(), fetchedDetails)
        assertEquals(emptyList<Long>(), written)

        val backfill = coordinator.sync(
            LocalDate.parse("2026-03-08"),
            LocalDate.parse("2026-03-10"),
            ignoreCursor = true,
            bypassFingerprints = true,
        )
        assertEquals(LocalDate.parse("2026-03-08"), backfill.actualStart)
        assertEquals(LocalDate.parse("2026-03-10"), backfill.actualEnd)
        assertEquals(2, backfill.written)
        assertEquals(listOf(1L, 2L), fetchedDetails)

        fetchedDetails.clear()
        val nextDay = coordinator.sync(LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-11"))
        assertEquals(LocalDate.parse("2026-03-10"), nextDay.actualStart)
        assertEquals(LocalDate.parse("2026-03-11"), nextDay.actualEnd)
        assertEquals(0, nextDay.written)
        assertEquals(emptyList<Long>(), fetchedDetails)
    }

    @Test
    fun `saves only newly synced activity fingerprints incrementally`() = runBlocking {
        val state = FakeProgress()
        val firstRun = activity(1L, "running")
        val secondRun = activity(2L, "cycling")
        var currentPage = listOf(firstRun)
        val coordinator = ActivitySyncCoordinator(
            pageSource = { _, _, _ -> currentPage },
            detailSource = { GarminActivityDetail() },
            sink = { _, _ -> },
            progress = state,
        )

        coordinator.sync(LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-09"))
        assertEquals(listOf(setOf(1L)), state.savedBatches.map { it.keys })

        currentPage = listOf(firstRun, secondRun)
        coordinator.sync(LocalDate.parse("2026-03-08"), LocalDate.parse("2026-03-10"))
        assertEquals(listOf(setOf(1L), setOf(2L)), state.savedBatches.map { it.keys })
        assertEquals(setOf(1L, 2L), state.fingerprints.keys)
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
        var fingerprints: Map<Long, String> = emptyMap()
        val savedBatches = mutableListOf<Map<Long, String>>()
        override fun readNextDay(): LocalDate? = nextDay
        override fun saveNextDay(day: LocalDate) { nextDay = day }
        override fun reserveVersion(): Long = ++version
        override fun readSyncedFingerprints(): Map<Long, String> = fingerprints
        override fun saveSyncedFingerprints(fingerprints: Map<Long, String>) {
            savedBatches.add(fingerprints)
            this.fingerprints = this.fingerprints + fingerprints
        }
    }
}
