package dev.synapsehealth.domain

import dev.synapsehealth.data.garmin.GarminActivity
import dev.synapsehealth.data.healthconnect.ActivityRecordMapper
import dev.synapsehealth.data.healthconnect.GarminActivityDetail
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
    fun readSyncedFingerprints(): Map<Long, String> = emptyMap()
    fun saveSyncedFingerprints(fingerprints: Map<Long, String>) {}
}

data class ActivitySyncSummary(
    val fetched: Int,
    val written: Int,
    val skippedTypes: Set<String>,
    val actualStart: LocalDate,
    val actualEnd: LocalDate,
)

class ActivitySyncCoordinator(
    private val pageSource: ActivityPageSource,
    private val detailSource: ActivityDetailSource,
    private val sink: ActivitySink,
    private val progress: ActivitySyncProgress,
    private val pace: suspend () -> Unit = {},
) {
    suspend fun sync(
        start: LocalDate,
        endInclusive: LocalDate,
        ignoreCursor: Boolean = false,
        bypassFingerprints: Boolean = false,
    ): ActivitySyncSummary {
        require(!endInclusive.isBefore(start))
        var next = if (ignoreCursor) {
            start
        } else {
            val saved = progress.readNextDay()?.coerceAtLeast(start) ?: start
            saved.coerceAtMost(endInclusive.minusDays(1).coerceAtLeast(start))
        }
        val actualStart = next
        var fetched = 0
        var written = 0
        val skippedTypes = linkedSetOf<String>()
        val syncedFingerprints = progress.readSyncedFingerprints().toMutableMap()

        while (!next.isAfter(endInclusive)) {
            val end = next.plusDays(27).coerceAtMost(endInclusive)
            var offset = 0
            while (true) {
                val page = pageSource.fetchPage(next, end, offset)
                fetched += page.size
                val toSync = mutableListOf<Pair<GarminActivity, String>>()
                for (item in page) {
                    if (ActivityRecordMapper.mapExerciseType(item.typeKey) != null) {
                        val fp = fingerprint(item)
                        if (bypassFingerprints || syncedFingerprints[item.id] != fp) {
                            toSync.add(item to fp)
                        }
                    } else {
                        skippedTypes.add(item.typeKey)
                    }
                }
                val enriched = toSync.mapIndexed { idx, (activity, _) ->
                    if (idx > 0) pace()
                    activity to detailSource.fetchDetail(activity.id)
                }
                if (enriched.isNotEmpty()) {
                    val version = progress.reserveVersion()
                    sink.write(enriched, version)
                    written += enriched.size
                    val newlySynced = toSync.associate { (activity, fp) -> activity.id to fp }
                    syncedFingerprints.putAll(newlySynced)
                    progress.saveSyncedFingerprints(newlySynced)
                }
                if (page.size < PAGE_SIZE) break
                offset += page.size
                pace()
            }
            next = end.plusDays(1)
            progress.saveNextDay(next)
            if (!next.isAfter(endInclusive)) pace()
        }
        return ActivitySyncSummary(
            fetched = fetched,
            written = written,
            skippedTypes = skippedTypes,
            actualStart = actualStart,
            actualEnd = endInclusive,
        )
    }

    private fun fingerprint(activity: GarminActivity): String =
        "${activity.typeKey}|${activity.start.epochSecond}|${activity.durationSeconds}|${activity.elapsedSeconds}|${activity.distanceMeters}|${activity.calories}"

    private companion object {
        const val PAGE_SIZE = 99
    }
}
