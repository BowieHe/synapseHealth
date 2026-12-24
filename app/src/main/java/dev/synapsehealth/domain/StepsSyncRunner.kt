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
import dev.synapsehealth.data.healthconnect.HealthConnectStepsGateway
import dev.synapsehealth.data.healthconnect.HealthConnectWellnessGateway
import dev.synapsehealth.data.healthconnect.StepsWriter
import dev.synapsehealth.data.healthconnect.WellnessWriter
import dev.synapsehealth.data.local.ActivitySyncState
import dev.synapsehealth.data.local.AppLanguageStore
import dev.synapsehealth.data.local.LatestSyncRecord
import dev.synapsehealth.data.local.StepsSyncState
import dev.synapsehealth.data.local.WellnessSyncState
import dev.synapsehealth.security.PersonalApiKeyStore
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SyncProgressUpdate(val phase: String, val fraction: Float)

class StepsSyncRunner(context: Context) {
    private val context = AppLanguageStore.wrapContext(context.applicationContext)

    suspend fun sync(onProgress: (SyncProgressUpdate) -> Unit = {}) = syncLock.withLock {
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
            val stepsState = StepsSyncState(context)
            val activityState = ActivitySyncState(context)
            val wellnessState = WellnessSyncState(context)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val (start, end) = activityState.readDateRange(today)
            val timeText = DateTimeFormatter.ofPattern("HH:mm").format(LocalTime.now(zone))

            onProgress(SyncProgressUpdate(context.getString(R.string.progress_steps), 0.25f))
            val stepsCoordinator = StepsSyncCoordinator(
                StepsSource { s, e -> api.dailySteps(token, s, e) },
                StepsSink { records, version -> StepsWriter(stepsGateway).write(records, version, zone) },
                stepsState,
                pace = { delay(350L) },
            )
            val stepsSummary = stepsCoordinator.sync(start, end, zone)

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
                activityState,
                pace = { delay(350L) },
            )
            val activitySummary = activityCoordinator.sync(start, end)
            val skippedNote = if (activitySummary.skippedTypes.isEmpty()) {
                ""
            } else {
                context.getString(R.string.record_detail_skipped, activitySummary.skippedTypes.joinToString())
            }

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
                progress = wellnessState,
                pace = { delay(350L) },
            )
            val wellnessSummary = wellnessCoordinator.sync(start, end, zone)
            activityState.saveLatestRecord(
                LatestSyncRecord(
                    title = context.getString(R.string.record_title, timeText),
                    summary = context.getString(
                        R.string.record_summary,
                        activitySummary.written,
                        wellnessSummary.sleepSessions,
                        wellnessSummary.heartRateDays,
                    ),
                    details = listOf(
                        context.getString(R.string.record_detail_range, start.toString(), end.toString()),
                        context.getString(R.string.record_detail_steps, stepsSummary.daysWritten),
                        context.getString(
                            R.string.record_detail_activities,
                            activitySummary.fetched,
                            activitySummary.written,
                            skippedNote,
                        ),
                        context.getString(
                            R.string.record_detail_wellness,
                            wellnessSummary.sleepSessions,
                            wellnessSummary.heartRateDays,
                            wellnessSummary.spo2Readings,
                            wellnessSummary.weightEntries,
                        ),
                        context.getString(
                            R.string.record_detail_wellness_extra,
                            wellnessSummary.restingHrDays,
                            wellnessSummary.vo2MaxEntries,
                            wellnessSummary.hrvDays,
                            wellnessSummary.hydrationDays,
                        ),
                    ),
                ),
            )

            stepsState.markSuccess()
            onProgress(SyncProgressUpdate(context.getString(R.string.progress_done), 1.0f))
        }
    }

    private companion object {
        val syncLock = Mutex()
    }
}