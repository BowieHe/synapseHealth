package dev.synapsehealth.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.synapsehealth.data.garmin.PersonalApiException
import dev.synapsehealth.data.local.SqliteSyncStateStore
import dev.synapsehealth.data.local.SyncTrigger
import dev.synapsehealth.data.local.SynapseHealthDatabase
import dev.synapsehealth.domain.StepsSyncRunner
import java.io.IOException
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

internal val DEFAULT_SYNC_TIME: LocalTime = LocalTime.of(10, 0)
internal const val MAX_DAILY_SYNC_TIMES: Int = 4
private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

internal fun isRetryableGarminStatus(statusCode: Int): Boolean =
    statusCode == 408 || statusCode == 429 || statusCode in 500..599

internal fun parseSyncTimes(raw: String?): List<LocalTime> {
    if (raw.isNullOrBlank()) return listOf(DEFAULT_SYNC_TIME)
    val parsed = raw.split(',')
        .mapNotNull { token -> runCatching { LocalTime.parse(token.trim(), TIME_FORMATTER) }.getOrNull() }
        .distinct()
        .sorted()
        .take(MAX_DAILY_SYNC_TIMES)
    return if (parsed.isEmpty()) listOf(DEFAULT_SYNC_TIME) else parsed
}

internal fun formatSyncTimes(times: List<LocalTime>): String =
    times.distinct().sorted().take(MAX_DAILY_SYNC_TIMES)
        .ifEmpty { listOf(DEFAULT_SYNC_TIME) }
        .joinToString(",") { TIME_FORMATTER.format(it) }

internal fun nextScheduledDateTime(now: ZonedDateTime, times: List<LocalTime>): ZonedDateTime {
    val sorted = times.distinct().sorted().ifEmpty { listOf(DEFAULT_SYNC_TIME) }
    val today = now.toLocalDate()
    val nextToday = sorted
        .map { today.atTime(it).atZone(now.zone) }
        .firstOrNull { now.isBefore(it) }
    return nextToday ?: today.plusDays(1).atTime(sorted.first()).atZone(now.zone)
}

internal fun delayUntilNextSync(now: ZonedDateTime, times: List<LocalTime>): Duration =
    Duration.between(now, nextScheduledDateTime(now, times))

internal fun shouldSkipBackgroundSync(
    lastSuccessMillis: Long,
    nowMillis: Long,
    minIntervalMillis: Long = 30L * 60L * 1000L,
): Boolean = lastSuccessMillis > 0L && (nowMillis - lastSuccessMillis) in 0L until minIntervalMillis

class StepsSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val syncStateStore = SqliteSyncStateStore(
            SynapseHealthDatabase.getInstance(applicationContext),
            applicationContext,
        )
        val lastSuccess = syncStateStore.readLastSuccess()
        val result = if (shouldSkipBackgroundSync(lastSuccess, System.currentTimeMillis())) {
            Result.success()
        } else {
            try {
                StepsSyncRunner(applicationContext).sync(trigger = SyncTrigger.AUTO)
                Result.success()
            } catch (error: PersonalApiException) {
                if (isRetryableGarminStatus(error.statusCode)) Result.retry() else Result.failure()
            } catch (error: IOException) {
                Result.retry()
            } catch (error: IllegalStateException) {
                Result.failure()
            } catch (error: SecurityException) {
                Result.failure()
            }
        }
        if (result !is Result.Retry && StepsSyncScheduler.isEnabled(applicationContext)) {
            StepsSyncScheduler.scheduleNext(applicationContext)
        }
        return result
    }
}

object StepsSyncScheduler {
    private const val LEGACY_PERIODIC_WORK_NAME = "garmin_steps_daily_sync"
    private const val NEXT_SYNC_WORK_NAME = "garmin_daily_sync_next"
    private const val PREFS_NAME = "settings"
    private const val KEY_ENABLED = "daily_sync"
    private const val KEY_SYNC_TIMES = "daily_sync_times"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun readSyncTimes(context: Context): List<LocalTime> {
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SYNC_TIMES, null)
        return parseSyncTimes(raw)
    }

    fun saveSyncTimes(context: Context, times: List<LocalTime>): List<LocalTime> {
        val normalized = times.distinct().sorted().take(MAX_DAILY_SYNC_TIMES).ifEmpty { listOf(DEFAULT_SYNC_TIME) }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SYNC_TIMES, formatSyncTimes(normalized))
            .apply()
        if (isEnabled(context)) {
            scheduleNext(context, normalized)
        }
        return normalized
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        val manager = WorkManager.getInstance(appContext)
        manager.cancelUniqueWork(LEGACY_PERIODIC_WORK_NAME)
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
        if (!enabled) {
            manager.cancelUniqueWork(NEXT_SYNC_WORK_NAME)
            return
        }
        scheduleNext(appContext)
    }

    fun scheduleNext(context: Context, times: List<LocalTime> = readSyncTimes(context)) {
        val appContext = context.applicationContext
        val manager = WorkManager.getInstance(appContext)
        manager.cancelUniqueWork(LEGACY_PERIODIC_WORK_NAME)
        val initialDelayMillis = delayUntilNextSync(ZonedDateTime.now(), times).toMillis()
        val request = OneTimeWorkRequestBuilder<StepsSyncWorker>()
            .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .build()
        manager.enqueueUniqueWork(NEXT_SYNC_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }
}
