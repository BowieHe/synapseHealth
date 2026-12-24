package dev.garminhealthsync.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.garminhealthsync.data.garmin.PersonalApiException
import dev.garminhealthsync.data.local.StepsSyncState
import dev.garminhealthsync.domain.StepsSyncRunner
import java.io.IOException
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

internal fun isRetryableGarminStatus(statusCode: Int): Boolean =
    statusCode == 408 || statusCode == 429 || statusCode in 500..599

internal fun delayUntilNextDailyWindow(now: ZonedDateTime, targetHour: Int = 9): Duration {
    val todayTarget = now.toLocalDate().atTime(targetHour, 0).atZone(now.zone)
    val nextTarget = if (now.isBefore(todayTarget)) todayTarget else todayTarget.plusDays(1)
    return Duration.between(now, nextTarget)
}

internal fun shouldSkipBackgroundSync(
    lastSuccessMillis: Long,
    nowMillis: Long,
    minIntervalMillis: Long = 6L * 3600L * 1000L,
): Boolean = lastSuccessMillis > 0L && (nowMillis - lastSuccessMillis) in 0L until minIntervalMillis

class StepsSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val lastSuccess = StepsSyncState(applicationContext).lastSuccess()
        if (shouldSkipBackgroundSync(lastSuccess, System.currentTimeMillis())) {
            return Result.success()
        }
        return try {
            StepsSyncRunner(applicationContext).sync()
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
}

object StepsSyncScheduler {
    private const val WORK_NAME = "garmin_steps_daily_sync"

    fun setEnabled(context: Context, enabled: Boolean) {
        val manager = WorkManager.getInstance(context)
        if (!enabled) {
            manager.cancelUniqueWork(WORK_NAME)
            return
        }
        val initialDelay = delayUntilNextDailyWindow(ZonedDateTime.now()).toMillis()
        val request = PeriodicWorkRequestBuilder<StepsSyncWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(initialDelay, TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .build()
        manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}
