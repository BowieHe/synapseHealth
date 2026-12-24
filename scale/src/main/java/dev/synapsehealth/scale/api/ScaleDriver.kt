/*
 * SynapseHealth — Modular BLE Body Scale Library
 * Copyright (C) 2026 SynapseHealth contributors
 *
 * Licensed under the GNU General Public License v3.0 or later (GPL-3.0-or-later).
 */
package dev.synapsehealth.scale.api

import java.util.UUID

interface ScaleDriver {
    val descriptor: ScaleDriverDescriptor
    fun matches(packet: ScaleScanPacket): Boolean
    fun reset()
}

interface GattScaleDriver : ScaleDriver {
    val serviceUuid: UUID
    val notifyCharacteristicUuids: Set<UUID>
    val subscribeAllNotifiable: Boolean get() = false

    fun buildInitCommands(
        profile: ScaleUserProfile,
        ageYears: Int,
        nowEpochSeconds: Long,
        utcOffsetQuarterHours: Int,
    ): List<GattWriteCommand>

    fun onNotification(
        characteristicUuid: UUID,
        data: ByteArray,
        nowMs: Long,
    ): List<ScaleSessionEvent>

    fun onTimeout(nowMs: Long): List<ScaleSessionEvent> = emptyList()
}

interface BroadcastScaleDriver : ScaleDriver {
    fun onAdvertisement(
        packet: ScaleScanPacket,
        config: ScaleDriverConfig,
        nowMs: Long,
    ): List<ScaleSessionEvent>
}

class ScaleDriverRegistry(
    private val factories: List<() -> ScaleDriver>,
) {
    private val catalog: List<Pair<ScaleDriverDescriptor, () -> ScaleDriver>> =
        factories.map { factory -> factory().descriptor to factory }

    fun allDescriptors(): List<ScaleDriverDescriptor> = catalog.map { it.first }

    fun identify(packet: ScaleScanPacket): ScaleDriver? {
        for (factory in factories) {
            val driver = factory()
            if (driver.matches(packet)) return driver
        }
        return null
    }

    fun byId(driverId: String): ScaleDriver? =
        catalog.firstOrNull { it.first.id == driverId }?.second?.invoke()

    companion object {
        fun uuid16(shortUuid: Int): UUID =
            UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", shortUuid and 0xFFFF))

        fun defaultRegistry(): ScaleDriverRegistry = ScaleDriverRegistry(
            listOf(
                { dev.synapsehealth.scale.drivers.AfuA1Driver() },
                { dev.synapsehealth.scale.drivers.AfuB1Driver() },
                { dev.synapsehealth.scale.drivers.MiScaleS400Driver() },
                { dev.synapsehealth.scale.drivers.MiScaleDriver() },
            ),
        )
    }
}
