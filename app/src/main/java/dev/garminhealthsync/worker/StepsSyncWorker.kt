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
import dev.garminhealthsync.domain.StepsSyncRunner
import java.io.IOException
import java.util.concurrent.TimeUnit

internal fun isRetryableGarminStatus(statusCode: Int): Boolean =
    statusCode == 408 || statusCode == 429 || statusCode in 500..599

class StepsSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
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

object StepsSyncScheduler {
    private const val WORK_NAME = "garmin_steps_daily_sync"

    fun setEnabled(context: Context, enabled: Boolean) {
        val manager = WorkManager.getInstance(context)
        if (!enabled) {
            manager.cancelUniqueWork(WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<StepsSyncWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}