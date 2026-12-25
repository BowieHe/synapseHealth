/*
 * SynapseHealth — Modular BLE Body Scale Library
 * Copyright (C) 2026 SynapseHealth contributors
 *
 * Licensed under the GNU General Public License v3.0 or later (GPL-3.0-or-later).
 */
package dev.synapsehealth.scale.api

import java.util.UUID

enum class BiologicalSex { MALE, FEMALE }

data class ScaleUserProfile(
    val heightCm: Int,
    val birthYear: Int,
    val sex: BiologicalSex,
) {
    fun ageYears(currentYear: Int): Int = (currentYear - birthYear).coerceIn(10, 99)
}

enum class ScaleLinkMode {
    GATT,
    BROADCAST,
}

data class ScaleDriverDescriptor(
    val id: String,
    val displayName: String,
    val brand: String,
    val linkMode: ScaleLinkMode,
    val requiresBindKey: Boolean = false,
)

data class ScaleScanPacket(
    val deviceName: String,
    val macAddress: String,
    val serviceUuids: Set<UUID> = emptySet(),
    val serviceData: Map<UUID, ByteArray> = emptyMap(),
    val manufacturerData: Map<Int, ByteArray> = emptyMap(),
    val rawBytes: ByteArray = ByteArray(0),
)

data class ScaleDriverConfig(
    val bindKeyHex: String? = null,
    val preferredDriverId: String? = null,
)

data class ScaleReading(
    val weightKg: Double,
    val impedanceOhm: Double? = null,
    val secondaryImpedanceOhm: Double? = null,
    val heartRateBpm: Int? = null,
)

data class GattWriteCommand(
    val serviceUuid: UUID,
    val characteristicUuid: UUID,
    val payload: ByteArray,
    val withResponse: Boolean = false,
)

sealed interface ScaleSessionEvent {
    data class MeasuringWeight(val liveWeightKg: Double) : ScaleSessionEvent
    data class MeasuringImpedance(val lockedWeightKg: Double) : ScaleSessionEvent
    data class Completed(val reading: ScaleReading) : ScaleSessionEvent
    data class ConfigRequired(val key: String) : ScaleSessionEvent
    data class WriteCommands(val commands: List<GattWriteCommand>) : ScaleSessionEvent
}
