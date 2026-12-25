package dev.synapsehealth.home

import dev.synapsehealth.scale.api.ScaleReading
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.time.ZoneId

enum class HapticEvent { WeightLocked, SyncSuccess, PullThreshold }

interface HapticFeedbackDriver {
    fun perform(event: HapticEvent)
}

interface AppForegroundObserver {
    fun observe(onChange: (Boolean) -> Unit): AutoCloseable
}

data class BleScanRequest(
    val profile: ScaleUserProfile,
    val preferredDriverId: String? = null,
    val bindKeyHex: String? = null,
    val rememberedDeviceName: String? = null,
    val rememberedDriverId: String? = null,
    // Android only optional acceleration hint; domain code never requires it.
    val rememberedMacAddress: String? = null,
)

sealed interface BleScaleEvent {
    data object Scanning : BleScaleEvent
    data class Connected(val macAddress: String, val deviceName: String, val driverId: String) : BleScaleEvent
    data class LiveWeight(val weightKg: Double) : BleScaleEvent
    data class WeightLocked(val weightKg: Double) : BleScaleEvent
    data class Completed(
        val macAddress: String,
        val deviceName: String,
        val driverId: String,
        val reading: ScaleReading,
    ) : BleScaleEvent
    data class ConfigRequired(val driverId: String, val key: String) : BleScaleEvent
    data class Error(val message: String) : BleScaleEvent
}

interface BleScaleScanner {
    fun start(request: BleScanRequest, onEvent: (BleScaleEvent) -> Unit)
    fun stop()
}

data class HealthWriteResult(
    val synced: Boolean,
    val bodyFatPercent: Double?,
    val error: Throwable? = null,
)

interface HealthDataWriter {
    suspend fun write(
        reading: ScaleReading,
        profile: ScaleUserProfile,
        driverId: String,
        deviceName: String,
        version: Long,
        zone: ZoneId,
    ): HealthWriteResult

    suspend fun retryUnsynced(version: Long): Int
}
