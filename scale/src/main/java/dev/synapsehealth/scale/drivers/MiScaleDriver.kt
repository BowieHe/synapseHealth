/*
 * SynapseHealth — Xiaomi Mi Scale 1/2 & Body Composition Scale 2 Driver
 * Copyright (C) 2026 SynapseHealth contributors
 *
 * Licensed under the GNU General Public License v3.0 or later (GPL-3.0-or-later).
 */
package dev.synapsehealth.scale.drivers

import dev.synapsehealth.scale.api.BroadcastScaleDriver
import dev.synapsehealth.scale.api.ScaleDriverConfig
import dev.synapsehealth.scale.api.ScaleDriverDescriptor
import dev.synapsehealth.scale.api.ScaleDriverRegistry
import dev.synapsehealth.scale.api.ScaleLinkMode
import dev.synapsehealth.scale.api.ScaleReading
import dev.synapsehealth.scale.api.ScaleScanPacket
import dev.synapsehealth.scale.api.ScaleSessionEvent
import java.util.UUID

class MiScaleDriver : BroadcastScaleDriver {

    override val descriptor = ScaleDriverDescriptor(
        id = DRIVER_ID,
        displayName = "Xiaomi Mi Scale 1/2 & Body Composition Scale",
        brand = "Xiaomi",
        linkMode = ScaleLinkMode.BROADCAST,
    )

    private var published = false
    private var lastPayloadHex: String? = null
    private var lockedWeightKg: Double? = null
    private var lockedAtMs: Long? = null
    private var steppedOffAtMs: Long? = null

    override fun matches(packet: ScaleScanPacket): Boolean {
        val name = packet.deviceName.trim().uppercase()
        if (name.contains("S400") || name.contains("XMTZC14")) return false
        if (KNOWN_PREFIXES.any { name.startsWith(it) || name.contains(it) }) return true
        val has181D = SERVICE_181D in packet.serviceData
        val has181B = packet.serviceData[SERVICE_181B]?.size == 13
        return has181D || has181B
    }

    override fun reset() {
        published = false
        lastPayloadHex = null
        lockedWeightKg = null
        lockedAtMs = null
        steppedOffAtMs = null
    }

    override fun onAdvertisement(
        packet: ScaleScanPacket,
        config: ScaleDriverConfig,
        nowMs: Long,
    ): List<ScaleSessionEvent> {
        if (published) return emptyList()

        val data181B = packet.serviceData[SERVICE_181B]
        if (data181B != null && data181B.size >= 13) {
            return parseBodyComp181B(data181B, nowMs)
        }
        val data181D = packet.serviceData[SERVICE_181D]
        if (data181D != null && data181D.size >= 10) {
            return parseWeight181D(data181D)
        }
        return emptyList()
    }

    override fun onTimeout(nowMs: Long): List<ScaleSessionEvent> {
        if (published) return emptyList()
        val weight = lockedWeightKg ?: return emptyList()
        val steppedOffAt = steppedOffAtMs
        if (steppedOffAt != null) {
            // Allow a grace window to step back on and complete body-fat measurement first.
            if (nowMs - steppedOffAt < STEP_OFF_REWEIGH_TIMEOUT_MS) return emptyList()
        } else {
            val lockTime = lockedAtMs ?: return emptyList()
            if (nowMs - lockTime < IMPEDANCE_WAIT_MS) return emptyList()
        }
        published = true
        return listOf(ScaleSessionEvent.Completed(ScaleReading(weightKg = weight)))
    }

    private fun parseWeight181D(data: ByteArray): List<ScaleSessionEvent> {
        val ctrl0 = u8(data[0])
        val removed = (ctrl0 and 0x80) != 0
        if (removed) return emptyList()
        val stabilized = (ctrl0 and 0x20) != 0
        val isLbs = (ctrl0 and 0x01) != 0
        val isJin = (ctrl0 and 0x10) != 0

        val rawWeight = u8(data[1]) or (u8(data[2]) shl 8)
        val weightKg = when {
            isLbs -> (rawWeight / 100.0) * 0.45359237
            isJin -> (rawWeight / 100.0) * 0.5
            else -> rawWeight / 200.0
        }
        if (weightKg !in 1.0..250.0) return emptyList()

        if (!stabilized) {
            return listOf(ScaleSessionEvent.MeasuringWeight(weightKg))
        }
        val signature = data.joinToString("") { "%02x".format(it) }
        if (signature == lastPayloadHex) return emptyList()
        lastPayloadHex = signature
        published = true
        return listOf(ScaleSessionEvent.Completed(ScaleReading(weightKg = weightKg)))
    }

    private fun parseBodyComp181B(data: ByteArray, nowMs: Long): List<ScaleSessionEvent> {
        val ctrl0 = u8(data[0])
        val ctrl1 = u8(data[1])
        val removed = (ctrl1 and 0x80) != 0
        if (removed) {
            if (lockedWeightKg == null) return emptyList()
            if (steppedOffAtMs == null) steppedOffAtMs = nowMs
            lastPayloadHex = null
            return listOf(ScaleSessionEvent.MeasuringWeight(0.0))
        }

        val isLbs = (ctrl0 and 0x01) != 0
        val isJin = (ctrl1 and 0x40) != 0
        val weightStabilized = (ctrl1 and 0x20) != 0
        val hasImpedance = (ctrl1 and 0x02) != 0

        val rawImpedance = u8(data[9]) or (u8(data[10]) shl 8)
        val rawWeight = u8(data[11]) or (u8(data[12]) shl 8)
        val weightKg = when {
            isLbs -> (rawWeight / 100.0) * 0.45359237
            isJin -> (rawWeight / 100.0) * 0.5
            else -> rawWeight / 200.0
        }
        if (weightKg !in 1.0..250.0) return emptyList()

        if (!weightStabilized) {
            return listOf(ScaleSessionEvent.MeasuringWeight(weightKg))
        }
        val impedance = if (hasImpedance && rawImpedance in 100..1500) rawImpedance.toDouble() else null
        if (!hasImpedance) {
            if (lockedWeightKg == null || steppedOffAtMs != null) {
                lockedWeightKg = weightKg
                lockedAtMs = nowMs
                steppedOffAtMs = null
                lastPayloadHex = null
            }
            return listOf(ScaleSessionEvent.MeasuringImpedance(weightKg))
        }

        val signature = data.joinToString("") { "%02x".format(it) }
        if (signature == lastPayloadHex) return emptyList()
        lastPayloadHex = signature
        published = true
        return listOf(ScaleSessionEvent.Completed(ScaleReading(weightKg = weightKg, impedanceOhm = impedance)))
    }

    companion object {
        const val DRIVER_ID = "xiaomi.mi-scale"
        private const val IMPEDANCE_WAIT_MS = 10_000L
        const val STEP_OFF_REWEIGH_TIMEOUT_MS = 60_000L
        val SERVICE_181D: UUID = ScaleDriverRegistry.uuid16(0x181D)
        val SERVICE_181B: UUID = ScaleDriverRegistry.uuid16(0x181B)

        private val KNOWN_PREFIXES = listOf(
            "MI_SCALE",
            "MI SCALE",
            "MIBFS",
            "MIBCS",
            "XMTZC01",
            "XMTZC02",
            "XMTZC04",
            "XMTZC05",
        )

        private fun u8(byte: Byte): Int = byte.toInt() and 0xFF
    }
}
