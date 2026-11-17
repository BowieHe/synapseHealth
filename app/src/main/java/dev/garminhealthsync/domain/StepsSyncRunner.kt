package dev.garminhealthsync.domain

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import dev.garminhealthsync.data.garmin.PersonalApiService
import dev.garminhealthsync.data.healthconnect.HealthConnectStepsGateway
import dev.garminhealthsync.data.healthconnect.StepsWriter
import dev.garminhealthsync.data.local.StepsSyncState
import dev.garminhealthsync.security.PersonalApiKeyStore
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class StepsSyncRunner(context: Context) {
    private val context = context.applicationContext

    suspend fun sync() = syncLock.withLock {
        withContext(Dispatchers.IO) {
            check(HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) {
                "Health Connect is unavailable"
            }
            val key = PersonalApiKeyStore(context).read() ?: error("Garmin API key is missing")
            val gateway = HealthConnectStepsGateway(HealthConnectClient.getOrCreate(context))
            check(gateway.hasWritePermission()) { "Health Connect steps write permission is required" }
            val api = PersonalApiService()
            val token = api.obtainAccessToken(key)
            val writer = StepsWriter(gateway)
            val state = StepsSyncState(context)
            val coordinator = StepsSyncCoordinator(
                StepsSource { start, end -> api.dailySteps(token, start, end) },
                StepsSink { records, version -> writer.write(records, version) },
                state,
            )
            val zone = ZoneId.systemDefault()
            coordinator.sync(LocalDate.of(2010, 1, 1), LocalDate.now(zone).minusDays(1), zone)
            state.markSuccess()
        }
    }

    private companion object {
        val syncLock = Mutex()
    }
}