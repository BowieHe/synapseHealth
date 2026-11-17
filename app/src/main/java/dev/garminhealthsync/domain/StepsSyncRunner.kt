package dev.garminhealthsync.domain

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import dev.garminhealthsync.data.garmin.FitActivityParser
import dev.garminhealthsync.data.garmin.PersonalApiService
import dev.garminhealthsync.data.healthconnect.ActivityWriter
import dev.garminhealthsync.data.healthconnect.HealthConnectActivityGateway
import dev.garminhealthsync.data.healthconnect.HealthConnectStepsGateway
import dev.garminhealthsync.data.healthconnect.StepsWriter
import dev.garminhealthsync.data.local.ActivitySyncState
import dev.garminhealthsync.data.local.StepsSyncState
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
            check(stepsGateway.hasWritePermission()) { "Health Connect steps write permission is required" }
            check(activityGateway.hasRequiredWritePermissions()) { "Health Connect exercise write permissions are required" }

            onProgress(SyncProgressUpdate("正在验证 Garmin 密钥…", 0.1f))
            val api = PersonalApiService()
            val token = api.obtainAccessToken(key)
            val stepsState = StepsSyncState(context)
            val activityState = ActivitySyncState(context)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val (start, end) = activityState.readDateRange(today)
            val timeText = DateTimeFormatter.ofPattern("HH:mm").format(LocalTime.now(zone))

            onProgress(SyncProgressUpdate("正在同步每日步数…", 0.35f))
            val stepsCoordinator = StepsSyncCoordinator(
                StepsSource { s, e -> api.dailySteps(token, s, e) },
                StepsSink { records, version -> StepsWriter(stepsGateway).write(records, version) },
                stepsState,
                pace = { delay(350L) },
            )
            val stepsSummary = stepsCoordinator.sync(start, end, zone)
            activityState.appendEvent("步数已更新", "写入 ${stepsSummary.daysWritten} 天 ($start 至 $end) · $timeText")

            onProgress(SyncProgressUpdate("正在同步运动记录…", 0.7f))
            val activityWriter = ActivityWriter(activityGateway)
            val activityCoordinator = ActivitySyncCoordinator(
                ActivityPageSource { s, e, offset -> api.activityPage(token, s, e, offset) },
                ActivityDetailSource { activityId -> FitActivityParser.parse(api.activityFile(token, activityId)) },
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
            activityState.appendEvent(
                "运动记录已更新",
                "读取 ${activitySummary.fetched} 条，写入 ${activitySummary.written} 条$skippedNote · $timeText",
            )

            stepsState.markSuccess()
            onProgress(SyncProgressUpdate("同步完成", 1.0f))
        }
    }

    private companion object {
        val syncLock = Mutex()
    }
}