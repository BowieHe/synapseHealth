package dev.garminhealthsync.domain

import dev.garminhealthsync.data.garmin.GarminActivity
import dev.garminhealthsync.data.healthconnect.ActivityRecordMapper
import dev.garminhealthsync.data.healthconnect.GarminActivityDetail
import java.time.LocalDate

fun interface ActivityPageSource {
    suspend fun fetchPage(start: LocalDate, endInclusive: LocalDate, offset: Int): List<GarminActivity>
}

fun interface ActivityDetailSource {
    suspend fun fetchDetail(activityId: Long): GarminActivityDetail
}

fun interface ActivitySink {
    suspend fun write(items: List<Pair<GarminActivity, GarminActivityDetail?>>, version: Long)
}

interface ActivitySyncProgress {
    fun readNextDay(): LocalDate?
    fun saveNextDay(day: LocalDate)
    fun reserveVersion(): Long
}

class ActivitySyncCoordinator(
    private val pageSource: ActivityPageSource,
    private val detailSource: ActivityDetailSource,
    private val sink: ActivitySink,
    private val progress: ActivitySyncProgress,
    private val pace: suspend () -> Unit = {},
) {
    suspend fun sync(start: LocalDate, endInclusive: LocalDate) {
        require(!endInclusive.isBefore(start))
        var next = progress.readNextDay()?.coerceAtLeast(start) ?: start
        next = next.coerceAtMost(endInclusive.minusDays(2).coerceAtLeast(start))

        while (!next.isAfter(endInclusive)) {
            val end = next.plusDays(27).coerceAtMost(endInclusive)
            var offset = 0
            while (true) {
                val page = pageSource.fetchPage(next, end, offset)
                val supported = page.filter { ActivityRecordMapper.mapExerciseType(it.typeKey) != null }
                val enriched = supported.map { activity ->
                    val detail = if (ActivityRecordMapper.isOutdoorRunning(activity.typeKey)) {
                        pace()
                        detailSource.fetchDetail(activity.id)
                    } else {
                        null
                    }
                    activity to detail
                }
                if (enriched.isNotEmpty()) {
                    val version = progress.reserveVersion()
                    sink.write(enriched, version)
                }
                if (page.size < PAGE_SIZE) break
                offset += page.size
                pace()
            }
            next = end.plusDays(1)
            progress.saveNextDay(next)
            if (!next.isAfter(endInclusive)) pace()
        }
    }

    private companion object {
        const val PAGE_SIZE = 99
    }
}
