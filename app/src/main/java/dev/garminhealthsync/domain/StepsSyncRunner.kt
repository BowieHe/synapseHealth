package dev.garminhealthsync.domain

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import dev.garminhealthsync.data.garmin.FitActivityParser
import dev.garminhealthsync.data.garmin.PersonalApiException
import dev.garminhealthsync.data.garmin.PersonalApiService
import dev.garminhealthsync.data.healthconnect.ActivityWriter
import dev.garminhealthsync.data.healthconnect.GarminActivityDetail
import dev.garminhealthsync.data.healthconnect.HealthConnectActivityGateway
import dev.garminhealthsync.data.healthconnect.HealthConnectStepsGateway
import dev.garminhealthsync.data.healthconnect.HealthConnectWellnessGateway
import dev.garminhealthsync.data.healthconnect.StepsWriter
import dev.garminhealthsync.data.healthconnect.WellnessWriter
import dev.garminhealthsync.data.local.ActivitySyncState
import dev.garminhealthsync.data.local.LatestSyncRecord
import dev.garminhealthsync.data.local.StepsSyncState
import dev.garminhealthsync.data.local.WellnessSyncState
import dev.garminhealthsync.security.PersonalApiKeyStore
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
    private val context = context.applicationContext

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

            onProgress(SyncProgressUpdate("正在验证 Garmin 密钥…", 0.1f))
            val api = PersonalApiService()
            val token = api.obtainAccessToken(key)
            val stepsState = StepsSyncState(context)
            val activityState = ActivitySyncState(context)
            val wellnessState = WellnessSyncState(context)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val (start, end) = activityState.readDateRange(today)
            val timeText = DateTimeFormatter.ofPattern("HH:mm").format(LocalTime.now(zone))

            onProgress(SyncProgressUpdate("正在同步每日步数…", 0.25f))
            val stepsCoordinator = StepsSyncCoordinator(
                StepsSource { s, e -> api.dailySteps(token, s, e) },
                StepsSink { records, version -> StepsWriter(stepsGateway).write(records, version) },
                stepsState,
                pace = { delay(350L) },
            )
            val stepsSummary = stepsCoordinator.sync(start, end, zone)

            onProgress(SyncProgressUpdate("正在同步运动记录…", 0.55f))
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
                " · 跳过: ${activitySummary.skippedTypes.joinToString()}"
            }

            onProgress(SyncProgressUpdate("正在同步睡眠、心率与血氧…", 0.85f))
            val wellnessWriter = WellnessWriter(wellnessGateway)
            val wellnessCoordinator = WellnessSyncCoordinator(
                sleepSource = { s, e -> api.sleepSummaries(token, s, e) },
                heartRateSource = { day -> api.dailyHeartRate(token, day) },
                spo2Source = { day -> api.dailySpO2(token, day) },
                weightSource = { s, e -> api.weightRange(token, s, e) },
                sink = { records -> wellnessWriter.write(records) },
                progress = wellnessState,
                pace = { delay(350L) },
            )
            val wellnessSummary = wellnessCoordinator.sync(start, end, zone)
            activityState.saveLatestRecord(
                LatestSyncRecord(
                    title = "最近同步 · $timeText",
                    summary = "运动 ${activitySummary.written} 条 · 睡眠 ${wellnessSummary.sleepSessions} 条 · 心率 ${wellnessSummary.heartRateDays} 天",
                    details = listOf(
                        "时间范围：$start 至 $end",
                        "每日步数：写入 ${stepsSummary.daysWritten} 天",
                        "运动记录：读取 ${activitySummary.fetched} 条，写入 ${activitySummary.written} 条$skippedNote",
                        "日常健康：睡眠 ${wellnessSummary.sleepSessions} 条 · 心率 ${wellnessSummary.heartRateDays} 天 · 血氧 ${wellnessSummary.spo2Readings} 条 · 体重 ${wellnessSummary.weightEntries} 条",
                    ),
                ),
            )

            stepsState.markSuccess()
            onProgress(SyncProgressUpdate("同步完成", 1.0f))
        }
    }

    private companion object {
        val syncLock = Mutex()
    }
}