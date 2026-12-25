/*
 * SynapseHealth — On-Demand Android 12+ BLE Controller for Modular Scale Drivers
 * Copyright (C) 2026 SynapseHealth contributors
 *
 * Licensed under the GNU General Public License v3.0 or later (GPL-3.0-or-later).
 */
package dev.synapsehealth.scale.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import dev.synapsehealth.scale.api.BroadcastScaleDriver
import dev.synapsehealth.scale.api.GattScaleDriver
import dev.synapsehealth.scale.api.GattWriteCommand
import dev.synapsehealth.scale.api.ScaleDriver
import dev.synapsehealth.scale.api.ScaleDriverConfig
import dev.synapsehealth.scale.api.ScaleDriverRegistry
import dev.synapsehealth.scale.api.ScaleReading
import dev.synapsehealth.scale.api.ScaleScanPacket
import dev.synapsehealth.scale.api.ScaleSessionEvent
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.ArrayDeque
import java.util.UUID

data class RememberedTarget(
    val macAddress: String,
    val name: String,
    val driverId: String,
)

interface ScaleBleCallbacks {
    fun onScanning()
    fun onDeviceConnected(macAddress: String, deviceName: String, driverId: String)
    fun onMeasuringWeight(liveWeightKg: Double)
    fun onMeasuringImpedance(lockedWeightKg: Double)
    fun onCompleted(macAddress: String, deviceName: String, driverId: String, reading: ScaleReading)
    fun onConfigRequired(driverId: String, key: String)
    fun onError(message: String)
}

/**
 * Main-thread-confined Android 12+ BLE controller supporting both GATT and Broadcast scale drivers.
 * All BluetoothGattCallback events are marshaled to [mainHandler] so driver state and [opQueue]
 * are never touched concurrently from Binder threads.
 */
@SuppressLint("MissingPermission")
class ScaleBleController(
    context: Context,
    private val registry: ScaleDriverRegistry = ScaleDriverRegistry.defaultRegistry(),
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var gatt: BluetoothGatt? = null
    private var activeDriver: ScaleDriver? = null
    private var activeMac: String = ""
    private var activeName: String = ""
    private var activeProfile: ScaleUserProfile? = null
    private var activeDriverConfig: ScaleDriverConfig = ScaleDriverConfig()
    private var activeCallbacks: ScaleBleCallbacks? = null
    private var sessionActive = false
    private var directConnectAttempted = false
    private var pendingCloseAfterWrites = false
    private var activeAutoListen = false

    private sealed interface GattOp {
        data class EnableNotify(val characteristic: BluetoothGattCharacteristic) : GattOp
        data class Write(val command: GattWriteCommand) : GattOp
    }

    private val opQueue = ArrayDeque<GattOp>()
    private var opInFlight = false

    private val directConnectFallback = Runnable {
        if (!sessionActive) return@Runnable
        directConnectAttempted = false
        if (gatt != null && activeDriver is GattScaleDriver) {
            closeGattOnly()
            startActiveScan()
        }
    }

    private val writeGuardTimeout = Runnable {
        if (!sessionActive && !pendingCloseAfterWrites) return@Runnable
        opInFlight = false
        val g = gatt
        if (g != null) drainGattQueue(g)
    }

    private val deferredCloseTimeout = Runnable {
        if (pendingCloseAfterWrites) {
            pendingCloseAfterWrites = false
            opQueue.clear()
            opInFlight = false
            closeGattOnly()
        }
    }

    private val timeoutTicker = object : Runnable {
        override fun run() {
            if (!sessionActive) return
            activeDriver?.let { driver ->
                dispatchEvents(driver.onTimeout(System.currentTimeMillis()))
            }
            if (sessionActive) {
                mainHandler.postDelayed(this, 1_000L)
            }
        }
    }

    private val scanSessionTimeout = Runnable {
        if (!sessionActive) return@Runnable
        val cb = activeCallbacks
        stop()
        cb?.onError("Scale not found nearby. Step on the scale to wake it and try again.")
    }

    fun startWeighIn(
        profile: ScaleUserProfile,
        remembered: RememberedTarget?,
        driverConfig: ScaleDriverConfig,
        callbacks: ScaleBleCallbacks,
        autoListen: Boolean = false,
    ) {
        stop()
        val btAdapter = adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            callbacks.onError("Bluetooth is off. Please enable Bluetooth and retry.")
            return
        }

        sessionActive = true
        activeProfile = profile
        activeDriverConfig = driverConfig
        activeCallbacks = callbacks
        directConnectAttempted = false
        pendingCloseAfterWrites = false
        activeAutoListen = autoListen

        val preferredDriverId = driverConfig.preferredDriverId
        val rememberedDriver = remembered?.let { registry.byId(it.driverId) }
        val rememberedMatchesPreferred = preferredDriverId == null ||
            remembered?.driverId == preferredDriverId
        if (remembered != null && rememberedMatchesPreferred && rememberedDriver is GattScaleDriver) {
            directConnectAttempted = true
            activeDriver = rememberedDriver.apply { reset() }
            activeMac = remembered.macAddress
            activeName = remembered.name.ifBlank { rememberedDriver.descriptor.displayName }
            callbacks.onScanning()
            val remote = runCatching { btAdapter.getRemoteDevice(remembered.macAddress) }.getOrNull()
            if (remote != null) {
                connectGatt(remote)
                mainHandler.postDelayed(directConnectFallback, DIRECT_CONNECT_TIMEOUT_MS)
                mainHandler.postDelayed(timeoutTicker, 1_000L)
                return
            }
        }

        startActiveScan()
        mainHandler.postDelayed(timeoutTicker, 1_000L)
    }

    fun stop() {
        sessionActive = false
        pendingCloseAfterWrites = false
        directConnectAttempted = false
        mainHandler.removeCallbacks(directConnectFallback)
        mainHandler.removeCallbacks(timeoutTicker)
        mainHandler.removeCallbacks(scanSessionTimeout)
        mainHandler.removeCallbacks(writeGuardTimeout)
        mainHandler.removeCallbacks(deferredCloseTimeout)
        stopScanOnly()
        closeGattOnly()
        opQueue.clear()
        opInFlight = false
        activeDriver?.reset()
        activeDriver = null
        activeCallbacks = null
    }

    private fun startActiveScan() {
        val btScanner = adapter?.bluetoothLeScanner
        if (btScanner == null) {
            val cb = activeCallbacks
            stop()
            cb?.onError("Bluetooth LE scanner is unavailable.")
            return
        }
        stopScanOnly()
        scanner = btScanner
        activeCallbacks?.onScanning()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (!sessionActive) return
                handleScanResult(result)
            }

            override fun onBatchScanResults(results: List<ScanResult>) {
                if (!sessionActive) return
                results.forEach(::handleScanResult)
            }

            override fun onScanFailed(errorCode: Int) {
                if (!sessionActive) return
                val cb = activeCallbacks
                stop()
                cb?.onError("BLE scan failed (code $errorCode).")
            }
        }
        scanCallback = callback
        val scanMode = if (activeAutoListen) {
            ScanSettings.SCAN_MODE_BALANCED
        } else {
            ScanSettings.SCAN_MODE_LOW_LATENCY
        }
        val settings = ScanSettings.Builder()
            .setScanMode(scanMode)
            .build()
        val filters = if (activeAutoListen) autoScanFilters() else null
        btScanner.startScan(filters, settings, callback)
        mainHandler.removeCallbacks(scanSessionTimeout)
        mainHandler.postDelayed(scanSessionTimeout, SCAN_TIMEOUT_MS)
    }

    private fun handleScanResult(result: ScanResult) {
        val packet = toScanPacket(result)
        val current = activeDriver
        if (current is BroadcastScaleDriver && packet.macAddress == activeMac) {
            dispatchEvents(current.onAdvertisement(packet, activeDriverConfig, System.currentTimeMillis()))
            return
        }
        if (gatt != null || current is BroadcastScaleDriver) return

        val matched = registry.identify(packet) ?: return
        val preferredDriverId = activeDriverConfig.preferredDriverId
        if (preferredDriverId != null && matched.descriptor.id != preferredDriverId) return
        matched.reset()
        activeDriver = matched
        activeMac = packet.macAddress
        activeName = packet.deviceName.ifBlank { matched.descriptor.displayName }

        when (matched) {
            is BroadcastScaleDriver -> {
                // Keep scanSessionTimeout armed until actual measurement progress occurs.
                activeCallbacks?.onDeviceConnected(activeMac, activeName, matched.descriptor.id)
                dispatchEvents(matched.onAdvertisement(packet, activeDriverConfig, System.currentTimeMillis()))
            }

            is GattScaleDriver -> {
                stopScanOnly()
                mainHandler.removeCallbacks(scanSessionTimeout)
                connectGatt(result.device)
            }
        }
    }

    private fun connectGatt(device: BluetoothDevice) {
        closeGattOnly()
        gatt = device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            mainHandler.post { handleConnectionStateChange(g, status, newState) }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            mainHandler.post { handleServicesDiscovered(g, status) }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            mainHandler.post { handleOpFinished(g) }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            mainHandler.post { handleOpFinished(g) }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            @Suppress("DEPRECATION")
            val bytes = characteristic.value?.copyOf() ?: return
            val uuid = characteristic.uuid
            mainHandler.post { handleNotificationOnMain(g, uuid, bytes) }
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            val copy = value.copyOf()
            val uuid = characteristic.uuid
            mainHandler.post { handleNotificationOnMain(g, uuid, copy) }
        }
    }

    private fun handleConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
        if (pendingCloseAfterWrites && g == gatt && newState == BluetoothProfile.STATE_DISCONNECTED) {
            pendingCloseAfterWrites = false
            mainHandler.removeCallbacks(deferredCloseTimeout)
            closeGattOnly()
            return
        }
        if (!sessionActive || g != gatt) {
            runCatching { g.close() }
            return
        }
        if (status != BluetoothGatt.GATT_SUCCESS) {
            closeGattOnly()
            if (directConnectAttempted) {
                directConnectAttempted = false
                mainHandler.removeCallbacks(directConnectFallback)
                startActiveScan()
                return
            }
            handleUnexpectedGattDrop("Bluetooth connection interrupted (status $status).")
            return
        }
        if (newState == BluetoothProfile.STATE_CONNECTED) {
            directConnectAttempted = false
            mainHandler.removeCallbacks(directConnectFallback)
            mainHandler.removeCallbacks(scanSessionTimeout)
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            g.discoverServices()
        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            closeGattOnly()
            handleUnexpectedGattDrop("Scale disconnected before measurement finished.")
        }
    }

    private fun handleUnexpectedGattDrop(errorMessage: String) {
        val driver = activeDriver
        if (driver != null) {
            val flushed = driver.onTimeout(System.currentTimeMillis() + 60_000L)
            if (flushed.any { it is ScaleSessionEvent.Completed }) {
                dispatchEvents(flushed)
                return
            }
        }
        val cb = activeCallbacks
        stop()
        cb?.onError(errorMessage)
    }

    private fun handleServicesDiscovered(g: BluetoothGatt, status: Int) {
        if (!sessionActive || g != gatt) return
        if (status != BluetoothGatt.GATT_SUCCESS) {
            val cb = activeCallbacks
            stop()
            cb?.onError("Failed to discover scale BLE services (status $status).")
            return
        }
        val driver = activeDriver as? GattScaleDriver ?: return
        val profile = activeProfile ?: return

        activeCallbacks?.onDeviceConnected(activeMac, activeName, driver.descriptor.id)

        opQueue.clear()
        opInFlight = false

        if (driver.subscribeAllNotifiable) {
            for (service in g.services) {
                for (chr in service.characteristics) {
                    val props = chr.properties
                    if ((props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
                        (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                    ) {
                        opQueue.add(GattOp.EnableNotify(chr))
                    }
                }
            }
        } else {
            val svc = g.getService(driver.serviceUuid)
            for (notifyUuid in driver.notifyCharacteristicUuids) {
                svc?.getCharacteristic(notifyUuid)?.let { opQueue.add(GattOp.EnableNotify(it)) }
            }
        }

        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val offsetQuarters = zone.rules.getOffset(now).totalSeconds / 900
        val ageYears = profile.ageYears(LocalDate.now(zone).year)
        driver.buildInitCommands(profile, ageYears, now.epochSecond, offsetQuarters).forEach { cmd ->
            opQueue.add(GattOp.Write(cmd))
        }
        drainGattQueue(g)
    }

    private fun handleOpFinished(g: BluetoothGatt) {
        if (g != gatt) return
        mainHandler.removeCallbacks(writeGuardTimeout)
        opInFlight = false
        if (sessionActive || pendingCloseAfterWrites) {
            drainGattQueue(g)
        }
    }

    private fun handleNotificationOnMain(g: BluetoothGatt, characteristicUuid: UUID, data: ByteArray) {
        if (!sessionActive || g != gatt) return
        val driver = activeDriver as? GattScaleDriver ?: return
        dispatchEvents(driver.onNotification(characteristicUuid, data, System.currentTimeMillis()))
    }

    private fun dispatchEvents(events: List<ScaleSessionEvent>) {
        if (!sessionActive) return
        val driver = activeDriver ?: return
        for (event in events) {
            when (event) {
                is ScaleSessionEvent.MeasuringWeight -> {
                    mainHandler.removeCallbacks(scanSessionTimeout)
                    activeCallbacks?.onMeasuringWeight(event.liveWeightKg)
                }

                is ScaleSessionEvent.MeasuringImpedance -> {
                    mainHandler.removeCallbacks(scanSessionTimeout)
                    activeCallbacks?.onMeasuringImpedance(event.lockedWeightKg)
                }

                is ScaleSessionEvent.ConfigRequired -> {
                    val cb = activeCallbacks
                    val driverId = driver.descriptor.id
                    stop()
                    cb?.onConfigRequired(driverId, event.key)
                    return
                }

                is ScaleSessionEvent.WriteCommands -> {
                    val g = gatt ?: continue
                    event.commands.forEach { opQueue.add(GattOp.Write(it)) }
                    drainGattQueue(g)
                }

                is ScaleSessionEvent.Completed -> {
                    val cb = activeCallbacks
                    val mac = activeMac
                    val name = activeName
                    val driverId = driver.descriptor.id
                    val hasPendingWrites = gatt != null && (opInFlight || opQueue.isNotEmpty())
                    if (hasPendingWrites) {
                        sessionActive = false
                        pendingCloseAfterWrites = true
                        mainHandler.removeCallbacks(directConnectFallback)
                        mainHandler.removeCallbacks(timeoutTicker)
                        mainHandler.removeCallbacks(scanSessionTimeout)
                        stopScanOnly()
                        activeDriver?.reset()
                        activeDriver = null
                        activeCallbacks = null
                        mainHandler.postDelayed(deferredCloseTimeout, DEFERRED_CLOSE_MS)
                    } else {
                        stop()
                    }
                    cb?.onCompleted(mac, name, driverId, event.reading)
                    return
                }
            }
        }
    }

    private fun drainGattQueue(g: BluetoothGatt) {
        if (opInFlight) return
        val next = opQueue.pollFirst()
        if (next == null) {
            if (pendingCloseAfterWrites) {
                pendingCloseAfterWrites = false
                mainHandler.removeCallbacks(deferredCloseTimeout)
                closeGattOnly()
            }
            return
        }
        opInFlight = true
        when (next) {
            is GattOp.EnableNotify -> {
                g.setCharacteristicNotification(next.characteristic, true)
                val cccd = next.characteristic.getDescriptor(CCCD_UUID)
                if (cccd == null) {
                    opInFlight = false
                    drainGattQueue(g)
                    return
                }
                val isIndicate = (next.characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 &&
                    (next.characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) == 0
                val enableBytes = if (isIndicate) {
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                } else {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                }
                val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, enableBytes) == BluetoothGatt.GATT_SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    run {
                        cccd.value = enableBytes
                        g.writeDescriptor(cccd)
                    }
                }
                if (!started) {
                    opInFlight = false
                    drainGattQueue(g)
                } else {
                    mainHandler.postDelayed(writeGuardTimeout, WRITE_GUARD_MS)
                }
            }

            is GattOp.Write -> {
                val chr = findCharacteristic(g, next.command.serviceUuid, next.command.characteristicUuid)
                if (chr == null) {
                    opInFlight = false
                    drainGattQueue(g)
                    return
                }
                val writeType = if (next.command.withResponse) {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                }
                val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(chr, next.command.payload, writeType) == BluetoothGatt.GATT_SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    run {
                        chr.writeType = writeType
                        chr.value = next.command.payload
                        g.writeCharacteristic(chr)
                    }
                }
                if (!started) {
                    opInFlight = false
                    drainGattQueue(g)
                } else {
                    mainHandler.postDelayed(writeGuardTimeout, WRITE_GUARD_MS)
                }
            }
        }
    }

    private fun findCharacteristic(
        g: BluetoothGatt,
        serviceUuid: UUID,
        characteristicUuid: UUID,
    ): BluetoothGattCharacteristic? {
        g.getService(serviceUuid)?.getCharacteristic(characteristicUuid)?.let { return it }
        for (svc in g.services) {
            svc.getCharacteristic(characteristicUuid)?.let { return it }
        }
        return null
    }

    private fun toScanPacket(result: ScanResult): ScaleScanPacket {
        val record = result.scanRecord
        val serviceUuids = record?.serviceUuids?.map { it.uuid }?.toSet().orEmpty()
        val serviceData = record?.serviceData?.mapKeys { it.key.uuid }.orEmpty()
        val manufacturerData = mutableMapOf<Int, ByteArray>()
        record?.manufacturerSpecificData?.let { sparse ->
            for (i in 0 until sparse.size()) {
                manufacturerData[sparse.keyAt(i)] = sparse.valueAt(i)
            }
        }
        val name = record?.deviceName ?: runCatching { result.device.name }.getOrNull().orEmpty()
        return ScaleScanPacket(
            deviceName = name,
            macAddress = result.device.address,
            serviceUuids = serviceUuids,
            serviceData = serviceData,
            manufacturerData = manufacturerData,
            rawBytes = record?.bytes ?: ByteArray(0),
        )
    }

    private fun autoScanFilters(): List<ScanFilter> {
        val filters = mutableListOf<ScanFilter>()
        listOf(0x181B, 0x181D, 0xFFB0, 0xFC50, 0x27AC).forEach { shortUuid ->
            filters.add(
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(ScaleDriverRegistry.uuid16(shortUuid)))
                    .build(),
            )
        }
        // AFU-WL-TZ-A1 advertises an Apple iBeacon manufacturer payload (0x004C: 02 15 ...).
        filters.add(
            ScanFilter.Builder()
                .setManufacturerData(0x004C, byteArrayOf(0x02, 0x15))
                .build(),
        )
        return filters
    }

    private fun stopScanOnly() {
        val cb = scanCallback
        if (cb != null) {
            runCatching { scanner?.stopScan(cb) }
        }
        scanCallback = null
        scanner = null
    }

    private fun closeGattOnly() {
        val g = gatt
        gatt = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
    }

    companion object {
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val DIRECT_CONNECT_TIMEOUT_MS = 10_000L
        private const val SCAN_TIMEOUT_MS = 30_000L
        private const val WRITE_GUARD_MS = 400L
        private const val DEFERRED_CLOSE_MS = 500L
    }
}
