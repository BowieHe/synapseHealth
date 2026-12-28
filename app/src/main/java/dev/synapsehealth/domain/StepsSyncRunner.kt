package dev.synapsehealth.domain

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import dev.synapsehealth.R
import dev.synapsehealth.data.garmin.FitActivityParser
import dev.synapsehealth.data.garmin.PersonalApiException
import dev.synapsehealth.data.garmin.PersonalApiService
import dev.synapsehealth.data.healthconnect.ActivityWriter
import dev.synapsehealth.data.healthconnect.GarminActivityDetail
import dev.synapsehealth.data.healthconnect.HealthConnectActivityGateway
import dev.synapsehealth.data.healthconnect.HealthConnectBodyMeasurementDestination
import dev.synapsehealth.data.healthconnect.HealthConnectStepsGateway
import dev.synapsehealth.data.healthconnect.HealthConnectWellnessGateway
import dev.synapsehealth.data.healthconnect.StepsWriter
import dev.synapsehealth.data.healthconnect.WellnessWriter
import dev.synapsehealth.data.local.AppLanguageStore
import dev.synapsehealth.data.local.GarminDailySummary
import dev.synapsehealth.data.local.ScaleMeasurementLedger
import dev.synapsehealth.data.local.SqliteGarminSummaryStore
import dev.synapsehealth.data.local.SqliteScaleMeasurementStore
import dev.synapsehealth.data.local.SqliteSyncStateStore
import dev.synapsehealth.data.local.SyncRunRecord
import dev.synapsehealth.data.local.SyncTrigger
import dev.synapsehealth.data.local.SynapseHealthDatabase
import dev.synapsehealth.data.local.resolveBackfillRange
import dev.synapsehealth.data.local.resolveIncrementalOuterRange
import dev.synapsehealth.security.PersonalApiKeyStore
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SyncProgressUpdate(val phase: String, val fraction: Float)

class StepsSyncRunner(context: Context) {
    private val context = AppLanguageStore.wrapContext(context.applicationContext)

    suspend fun sync(
        trigger: SyncTrigger = SyncTrigger.MANUAL,
        backfillDays: Int? = null,
        onProgress: (SyncProgressUpdate) -> Unit = {},
    ): SyncRunRecord = syncLock.withLock {
        withContext(Dispatchers.IO) {
            check(HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) {
                "Health Connect is unavailable"
            }
            val key = PersonalApiKeyStore(context).read() ?: error("Garmin API key is missing")
            val client = HealthConnectClient.getOrCreate(context)
            val stepsGateway = HealthConnectStepsGateway(client)
            val activityGateway = HealthConnectActivityGateway(client)
            val wellnessGateway = HealthConnectWellnessGateway(client)
            check(stepsGateway.hasWritePermission()) { "Health Connect steps write permission is required" }
            check(activityGateway.hasRequiredWritePermissions()) { "Health Connect exercise write permissions are required" }
            check(wellnessGateway.hasWritePermissions()) { "Health Connect wellness write permissions are required" }

            onProgress(SyncProgressUpdate(context.getString(R.string.progress_auth), 0.1f))
            val api = PersonalApiService()
            val token = api.obtainAccessToken(key)

            val db = SynapseHealthDatabase.getInstance(context)
            val syncStateStore = SqliteSyncStateStore(db, context)
            val summaryStore = SqliteGarminSummaryStore(db)
            val scaleStore = SqliteScaleMeasurementStore(db, File(context.filesDir, ScaleMeasurementLedger.FILE_NAME))

            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val isBackfill = trigger == SyncTrigger.BACKFILL && backfillDays != null
            val (start, end) = if (isBackfill) {
                resolveBackfillRange(backfillDays!!, today)
            } else {
                resolveIncrementalOuterRange(today)
            }

            onProgress(SyncProgressUpdate(context.getString(R.string.progress_steps), 0.25f))
            val stepsCoordinator = StepsSyncCoordinator(
                StepsSource { s, e -> api.dailySteps(token, s, e) },
                StepsSink { records, version -> StepsWriter(stepsGateway).write(records, version, zone) },
                syncStateStore.stepsProgress(),
                pace = { delay(350L) },
            )
            val stepsSummary = stepsCoordinator.sync(
                start = start,
                endInclusive = end,
                zone = zone,
                ignoreCursor = isBackfill,
                onDailySteps = { item ->
                    item.count?.let { count ->
                        summaryStore.upsert(
                            GarminDailySummary(
                                calendarDate = item.date,
                                steps = count,
                                updatedAtEpochMs = System.currentTimeMillis(),
                            ),
                        )
                    }
                },
            )

            onProgress(SyncProgressUpdate(context.getString(R.string.progress_activities), 0.55f))
            val activityWriter = ActivityWriter(activityGateway)
            val activityCoordinator = ActivitySyncCoordinator(
                ActivityPageSource { s, e, offset -> api.activityPage(token, s, e, offset) },
                ActivityDetailSource { activityId ->
                    try {
                        FitActivityParser.parse(api.activityFile(token, activityId))
                    } catch (error: PersonalApiException) {
                        if (error.statusCode == 404) GarminActivityDetail() else throw error
                    }
                },
                ActivitySink { items, version -> activityWriter.write(items, version) },
                syncStateStore.activityProgress(),
                pace = { delay(350L) },
            )
            val activitySummary = activityCoordinator.sync(
                start = start,
                endInclusive = end,
                ignoreCursor = isBackfill,
                bypassFingerprints = isBackfill,
            )

            onProgress(SyncProgressUpdate(context.getString(R.string.progress_wellness), 0.85f))
            val wellnessWriter = WellnessWriter(wellnessGateway)
            val wellnessCoordinator = WellnessSyncCoordinator(
                sleepSource = { s, e -> api.sleepSummaries(token, s, e) },
                heartRateSource = { day -> api.dailyHeartRate(token, day) },
                spo2Source = { day -> api.dailySpO2(token, day) },
                weightSource = { s, e -> api.weightRange(token, s, e) },
                vo2MaxSource = { s, e -> api.vo2MaxRange(token, s, e) },
                hrvSource = { s, e -> api.hrvRange(token, s, e) },
                hydrationSource = { s, e -> api.hydrationRange(token, s, e) },
                sink = { records -> wellnessWriter.write(records) },
                progress = syncStateStore.wellnessProgress(),
                pace = { delay(350L) },
            )
            val wellnessSummary = wellnessCoordinator.sync(
                start = start,
                endInclusive = end,
                zone = zone,
                ignoreCursor = isBackfill,
                onDailySummary = { summaryStore.upsert(it) },
            )

            val scaleRetried = try {
                val scaleDestination = HealthConnectBodyMeasurementDestination(client)
                if (scaleDestination.hasWritePermissions()) {
                    ScaleWeighInCoordinator(scaleStore, scaleDestination)
                        .retryUnsynced(syncStateStore.reserveVersion())
                } else {
                    0
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                0
            }

            val finishedAtMs = System.currentTimeMillis()
            val actualStart = minOf(activitySummary.actualStart, wellnessSummary.actualStart)
            val runRecord = SyncRunRecord(
                finishedAtEpochMs = finishedAtMs,
                triggerType = trigger,
                actualStartDate = actualStart,
                actualEndDate = end,
                stepsDays = stepsSummary.daysWritten,
                activitiesFetched = activitySummary.fetched,
                activitiesWritten = activitySummary.written,
                skippedTypes = activitySummary.skippedTypes,
                sleepSessions = wellnessSummary.sleepSessions,
                heartRateDays = wellnessSummary.heartRateDays,
                spo2Readings = wellnessSummary.spo2Readings,
                weightEntries = wellnessSummary.weightEntries,
                restingHrDays = wellnessSummary.restingHrDays,
                vo2MaxEntries = wellnessSummary.vo2MaxEntries,
                hrvDays = wellnessSummary.hrvDays,
                hydrationDays = wellnessSummary.hydrationDays,
                scaleRetried = scaleRetried,
            )
            syncStateStore.saveSyncRun(runRecord)
            syncStateStore.markSuccess(finishedAtMs)
            onProgress(SyncProgressUpdate(context.getString(R.string.progress_done), 1.0f))
            runRecord
        }
    }

    private companion object {
        val syncLock = Mutex()
    }
}
