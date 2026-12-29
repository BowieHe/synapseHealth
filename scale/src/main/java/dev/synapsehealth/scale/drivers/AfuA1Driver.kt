/*
 * SynapseHealth — AFU-WL-TZ-A1 Body Fat Scale Driver
 * Copyright (C) 2026 SynapseHealth contributors
 * Wire protocol references adapted from openScale (Copyright (C) 2026 openScale contributors, GPL-3.0-or-later).
 *
 * Licensed under the GNU General Public License v3.0 or later (GPL-3.0-or-later).
 */
package dev.synapsehealth.scale.drivers

import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.GattScaleDriver
import dev.synapsehealth.scale.api.GattWriteCommand
import dev.synapsehealth.scale.api.ScaleDriverDescriptor
import dev.synapsehealth.scale.api.ScaleDriverRegistry
import dev.synapsehealth.scale.api.ScaleLinkMode
import dev.synapsehealth.scale.api.ScaleReading
import dev.synapsehealth.scale.api.ScaleScanPacket
import dev.synapsehealth.scale.api.ScaleSessionEvent
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.util.UUID
import kotlin.math.abs

class AfuA1Driver : GattScaleDriver {

    override val descriptor = ScaleDriverDescriptor(
        id = DRIVER_ID,
        displayName = "Ant Afu Welland A1 (AFU-WL-TZ-A1)",
        brand = "Alibaba Ant Afu / Welland",
        linkMode = ScaleLinkMode.GATT,
    )

    override val serviceUuid: UUID = SERVICE_UUID
    override val notifyCharacteristicUuids: Set<UUID> = setOf(NOTIFY_UUID)

    private var lockedWeightKg: Double? = null
    private var lockedAtMs: Long? = null
    private var pendingPrimaryOhm: Double? = null
    private var pendingSecondaryOhm: Double? = null
    private var steppedOffAtMs: Long? = null
    private var published = false

    override fun matches(packet: ScaleScanPacket): Boolean {
        val name = packet.deviceName.trim().uppercase()
        if (name.startsWith("AFU-WL-TZ-A1")) return true
        if (!name.startsWith("AFU-WL")) return false
        return SERVICE_UUID in packet.serviceUuids || SUBTYPE_SERVICE_UUID in packet.serviceData
    }

    override fun reset() {
        lockedWeightKg = null
        lockedAtMs = null
        pendingPrimaryOhm = null
        pendingSecondaryOhm = null
        steppedOffAtMs = null
        published = false
    }

    override fun buildInitCommands(
        profile: ScaleUserProfile,
        ageYears: Int,
        nowEpochSeconds: Long,
        utcOffsetQuarterHours: Int,
    ): List<GattWriteCommand> {
        val payload = buildProfileCommand(
            epochSeconds = nowEpochSeconds,
            utcOffsetQuarterHours = utcOffsetQuarterHours,
            heightCm = profile.heightCm,
            ageYears = ageYears,
            sexCode = if (profile.sex == BiologicalSex.MALE) 1 else 2,
        )
        return listOf(
            GattWriteCommand(
                serviceUuid = SERVICE_UUID,
                characteristicUuid = WRITE_UUID,
                payload = payload,
                withResponse = false,
            ),
        )
    }

    override fun onNotification(
        characteristicUuid: UUID,
        data: ByteArray,
        nowMs: Long,
    ): List<ScaleSessionEvent> {
        if (characteristicUuid != NOTIFY_UUID) return emptyList()
        return when (val frame = parseFrame(data)) {
            is Frame.Weight -> handleWeight(frame, nowMs)
            is Frame.Impedance -> handleImpedance(frame)
            Frame.Ignored, null -> emptyList()
        }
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

    private fun handleWeight(frame: Frame.Weight, nowMs: Long): List<ScaleSessionEvent> {
        if (published) return emptyList()

        if (frame.weightKg <= STEP_OFF_KG) {
            if (lockedWeightKg == null) return emptyList()
            if (steppedOffAtMs == null) steppedOffAtMs = nowMs
            return listOf(ScaleSessionEvent.MeasuringWeight(0.0))
        }

        if (!frame.stable) {
            return listOf(ScaleSessionEvent.MeasuringWeight(frame.weightKg))
        }

        val previous = lockedWeightKg
        if (previous != null && steppedOffAtMs == null && abs(previous - frame.weightKg) < STABLE_REPEAT_TOLERANCE_KG) {
            return emptyList()
        }

        lockedWeightKg = frame.weightKg
        lockedAtMs = nowMs
        steppedOffAtMs = null
        val primary = pendingPrimaryOhm
        if (primary != null) {
            published = true
            return listOf(
                ScaleSessionEvent.Completed(
                    ScaleReading(
                        weightKg = frame.weightKg,
                        impedanceOhm = primary,
                        secondaryImpedanceOhm = pendingSecondaryOhm,
                    ),
                ),
            )
        }
        return listOf(ScaleSessionEvent.MeasuringImpedance(frame.weightKg))
    }

    private fun handleImpedance(frame: Frame.Impedance): List<ScaleSessionEvent> {
        if (published || steppedOffAtMs != null) return emptyList()
        val primary = frame.primaryOhm ?: return emptyList()
        pendingPrimaryOhm = primary
        pendingSecondaryOhm = frame.secondaryOhm
        val weight = lockedWeightKg ?: frame.weightKg ?: return emptyList()
        published = true
        return listOf(
            ScaleSessionEvent.Completed(
                ScaleReading(
                    weightKg = weight,
                    impedanceOhm = primary,
                    secondaryImpedanceOhm = frame.secondaryOhm,
                ),
            ),
        )
    }

    internal sealed interface Frame {
        data class Weight(val weightKg: Double, val stable: Boolean) : Frame
        data class Impedance(
            val primaryOhm: Double?,
            val secondaryOhm: Double?,
            val weightKg: Double?,
        ) : Frame

        data object Ignored : Frame
    }

    companion object {
        const val DRIVER_ID = "afu.wl-tz-a1"
        const val IMPEDANCE_WAIT_MS = 12_000L
        const val STEP_OFF_REWEIGH_TIMEOUT_MS = 60_000L

        private const val HEADER = 0xAC
        private const val OPCODE_WEIGHT = 0xD5
        private const val OPCODE_IMPEDANCE = 0xD6
        private const val OPCODE_HISTORY = 0xD8
        private const val OPCODE_SETTINGS = 0xDF
        private const val WRAPPED_FRAME_SIZE = 20
        private const val WRAPPED_OPCODE_INDEX = 18
        private const val STEP_OFF_KG = 1.0
        private const val STABLE_REPEAT_TOLERANCE_KG = 0.1
        private const val MIN_OHM = 100
        private const val MAX_OHM = 1500

        val SERVICE_UUID: UUID = ScaleDriverRegistry.uuid16(0xFFB0)
        val WRITE_UUID: UUID = ScaleDriverRegistry.uuid16(0xFFB1)
        val NOTIFY_UUID: UUID = ScaleDriverRegistry.uuid16(0xFFB2)
        private val SUBTYPE_SERVICE_UUID: UUID = ScaleDriverRegistry.uuid16(0x27AC)

        internal fun buildProfileCommand(
            epochSeconds: Long,
            utcOffsetQuarterHours: Int,
            heightCm: Int,
            ageYears: Int,
            sexCode: Int,
        ): ByteArray {
            val ts = epochSeconds.coerceIn(0L, 0xFFFF_FFFFL).toInt()
            val body = byteArrayOf(
                HEADER.toByte(), 0x27,
                (ts ushr 24).toByte(), (ts ushr 16).toByte(), (ts ushr 8).toByte(), ts.toByte(),
                utcOffsetQuarterHours.toByte(),
                0x00, 0x01,
                heightCm.coerceIn(0, 255).toByte(),
                0x00, 0x00,
                ageYears.coerceIn(0, 255).toByte(),
                sexCode.coerceIn(1, 2).toByte(),
                0x00, 0x00, 0x03, 0x00,
                0xD0.toByte(),
            )
            var sum = 0
            for (i in 2 until WRAPPED_OPCODE_INDEX + 1) sum += u8(body[i])
            return body + (sum and 0xFF).toByte()
        }

        internal fun parseFrame(data: ByteArray): Frame? {
            if (data.isEmpty()) return null
            return when (u8(data[0])) {
                HEADER -> parseWrapped(data)
                OPCODE_WEIGHT -> parseLegacyWeight(data)
                OPCODE_IMPEDANCE -> parseLegacyImpedance(data)
                OPCODE_HISTORY, OPCODE_SETTINGS -> Frame.Ignored
                else -> null
            }
        }

        private fun parseWrapped(data: ByteArray): Frame? {
            if (data.size < 7) return null
            if (data.size < WRAPPED_FRAME_SIZE) {
                return if (u8(data[3]) in 0x68..0x6E) parseWrappedWeight(data) else null
            }
            return when (u8(data[WRAPPED_OPCODE_INDEX])) {
                OPCODE_WEIGHT -> parseWrappedWeight(data)
                OPCODE_IMPEDANCE -> parseWrappedImpedance(data)
                OPCODE_HISTORY, OPCODE_SETTINGS -> Frame.Ignored
                else -> null
            }
        }

        private fun parseWrappedWeight(data: ByteArray): Frame.Weight? {
            val high = u8(data[3])
            if (high !in 0x68..0x6E) return null
            val rawGrams = ((high - 0x68) shl 16) or (u8(data[4]) shl 8) or u8(data[5])
            val weightKg = rawGrams / 1000.0
            if (weightKg > 350.0) return null
            // Bit 7 of byte 2 indicates locked/stable weight; byte 6 stays 0x02 during swinging frames.
            val stable = (u8(data[2]) and 0x80) != 0
            return Frame.Weight(weightKg = weightKg, stable = stable)
        }

        private fun parseLegacyWeight(data: ByteArray): Frame.Weight? {
            if (data.size < 5) return null
            val payload = u8(data[1]) or (u8(data[2]) shl 8) or (u8(data[3]) shl 16) or (u8(data[4]) shl 24)
            val weightKg = (payload and 0x0003_FFFF) / 1000.0
            if (weightKg > 350.0) return null
            return Frame.Weight(weightKg = weightKg, stable = (payload and Int.MIN_VALUE) != 0)
        }

        private fun parseWrappedImpedance(data: ByteArray): Frame.Impedance? {
            val count = u8(data[2])
            if (count <= 0 || 4 + count * 2 > data.size) return null
            val adcs = (0 until count).map { i -> (u8(data[4 + i * 2]) shl 8) or u8(data[5 + i * 2]) }
            val validAdcs = adcs.filter { it in MIN_OHM..MAX_OHM }
            val weightKg = if (data.size >= 13) {
                val encoded = (u8(data[9]) shl 24) or (u8(data[10]) shl 16) or (u8(data[11]) shl 8) or u8(data[12])
                val kg = (encoded and 0x0003_FFFF) / 1000.0
                if (kg in 1.0..350.0) kg else null
            } else {
                null
            }
            return Frame.Impedance(
                primaryOhm = validAdcs.getOrNull(0)?.toDouble(),
                secondaryOhm = validAdcs.getOrNull(1)?.toDouble(),
                weightKg = weightKg,
            )
        }

        private fun parseLegacyImpedance(data: ByteArray): Frame.Impedance? {
            if (data.size < 3) return null
            val adc = (u8(data[1]) shl 8) or u8(data[2])
            return Frame.Impedance(
                primaryOhm = adc.takeIf { it in MIN_OHM..MAX_OHM }?.toDouble(),
                secondaryOhm = null,
                weightKg = null,
            )
        }

        private fun u8(byte: Byte): Int = byte.toInt() and 0xFF
    }
}
