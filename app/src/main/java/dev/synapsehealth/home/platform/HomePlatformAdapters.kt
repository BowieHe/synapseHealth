package dev.synapsehealth.home.platform

import android.content.Context
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.synapsehealth.data.healthconnect.HealthConnectBodyMeasurementDestination
import dev.synapsehealth.data.local.ScaleMeasurementLedger
import dev.synapsehealth.data.local.ScaleProfileStore
import dev.synapsehealth.domain.BodyMeasurementDestination
import dev.synapsehealth.domain.ScaleWeighInCoordinator
import dev.synapsehealth.home.AppForegroundObserver
import dev.synapsehealth.home.BleScaleEvent
import dev.synapsehealth.home.BleScaleScanner
import dev.synapsehealth.home.BleScanRequest
import dev.synapsehealth.home.HapticEvent
import dev.synapsehealth.home.HapticFeedbackDriver
import dev.synapsehealth.home.HealthDataWriter
import dev.synapsehealth.home.HealthWriteResult
import dev.synapsehealth.scale.api.ScaleReading
import dev.synapsehealth.scale.api.ScaleUserProfile
import dev.synapsehealth.scale.ble.RememberedTarget
import dev.synapsehealth.scale.ble.ScaleBleCallbacks
import dev.synapsehealth.scale.ble.ScaleBleController
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ComposeHapticFeedbackDriver(
    private val haptic: HapticFeedback,
) : HapticFeedbackDriver {
    override fun perform(event: HapticEvent) {
        val type = when (event) {
            HapticEvent.WeightLocked -> HapticFeedbackType.LongPress
            HapticEvent.SyncSuccess -> HapticFeedbackType.ContextClick
            HapticEvent.PullThreshold -> HapticFeedbackType.TextHandleMove
        }
        haptic.performHapticFeedback(type)
    }
}

class AndroidLifecycleForegroundObserver(
    private val lifecycle: Lifecycle,
) : AppForegroundObserver {
    override fun observe(onChange: (Boolean) -> Unit): AutoCloseable {
        var lastResumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        onChange(lastResumed)
        val observer = LifecycleEventObserver { _, _ ->
            val resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (resumed != lastResumed) {
                lastResumed = resumed
                onChange(resumed)
            }
        }
        lifecycle.addObserver(observer)
        return AutoCloseable { lifecycle.removeObserver(observer) }
    }
}

class AndroidBleScaleScanner(
    context: Context,
) : BleScaleScanner {
    private val controller = ScaleBleController(context)

    override fun start(request: BleScanRequest, onEvent: (BleScaleEvent) -> Unit) {
        val remembered = if (
            request.rememberedMacAddress != null &&
            request.rememberedDriverId != null
        ) {
            RememberedTarget(
                macAddress = request.rememberedMacAddress,
                name = request.rememberedDeviceName.orEmpty(),
                driverId = request.rememberedDriverId,
            )
        } else {
            null
        }
        controller.startWeighIn(
            profile = request.profile,
            remembered = remembered,
            driverConfig = dev.synapsehealth.scale.api.ScaleDriverConfig(
                bindKeyHex = request.bindKeyHex,
                preferredDriverId = request.preferredDriverId,
            ),
            callbacks = object : ScaleBleCallbacks {
                override fun onScanning() { onEvent(BleScaleEvent.Scanning) }
                override fun onDeviceConnected(macAddress: String, deviceName: String, driverId: String) {
                    onEvent(BleScaleEvent.Connected(macAddress, deviceName, driverId))
                }

                override fun onMeasuringWeight(liveWeightKg: Double) {
                    onEvent(BleScaleEvent.LiveWeight(liveWeightKg))
                }

                override fun onMeasuringImpedance(lockedWeightKg: Double) {
                    onEvent(BleScaleEvent.WeightLocked(lockedWeightKg))
                }

                override fun onConfigRequired(driverId: String, key: String) {
                    onEvent(BleScaleEvent.ConfigRequired(driverId, key))
                }

                override fun onError(message: String) {
                    onEvent(BleScaleEvent.Error(message))
                }

                override fun onCompleted(
                    macAddress: String,
                    deviceName: String,
                    driverId: String,
                    reading: ScaleReading,
                ) {
                    onEvent(BleScaleEvent.Completed(macAddress, deviceName, driverId, reading))
                }
            },
            autoListen = true,
        )
    }

    override fun stop() {
        controller.stop()
    }
}

class AndroidHealthDataWriter(
    context: Context,
    private val profileStore: ScaleProfileStore,
    private val ledger: ScaleMeasurementLedger,
    private val healthConnectAvailable: () -> Boolean,
) : HealthDataWriter {
    private val appContext = context.applicationContext

    override suspend fun write(
        reading: ScaleReading,
        profile: ScaleUserProfile,
        driverId: String,
        deviceName: String,
        version: Long,
        zone: ZoneId,
    ): HealthWriteResult = withContext(Dispatchers.IO) {
        try {
            val destination = if (healthConnectAvailable()) {
                HealthConnectBodyMeasurementDestination(HealthConnectClient.getOrCreate(appContext))
            } else {
                UnavailableDestination
            }
            val coordinator = ScaleWeighInCoordinator(ledger = ledger, destination = destination)
            val result = coordinator.recordAndSync(
                reading = reading,
                profile = profile,
                driverId = driverId,
                deviceName = deviceName,
                version = version,
                zone = zone,
            )
            HealthWriteResult(
                synced = result.synced,
                bodyFatPercent = result.stored.measurement.bodyFatPercent,
                error = result.syncError,
            )
        } catch (error: Exception) {
            HealthWriteResult(synced = false, bodyFatPercent = null, error = error)
        }
    }

    override suspend fun retryUnsynced(version: Long): Int = withContext(Dispatchers.IO) {
        if (!healthConnectAvailable()) return@withContext -1
        try {
            val destination = HealthConnectBodyMeasurementDestination(HealthConnectClient.getOrCreate(appContext))
            if (!destination.hasWritePermissions()) return@withContext -1
            ScaleWeighInCoordinator(ledger = ledger, destination = destination)
                .retryUnsynced(version)
        } catch (error: Exception) {
            -1
        }
    }
}

private object UnavailableDestination : BodyMeasurementDestination {
    override val id: String = HealthConnectBodyMeasurementDestination.DESTINATION_ID
    override suspend fun write(measurements: List<dev.synapsehealth.domain.BodyMeasurement>, version: Long) {
        error("Health Connect is unavailable")
    }
}
