/*
 * SynapseHealth — AFU-BH-TZ-B1 Body Fat Scale Driver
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

class AfuB1Driver : GattScaleDriver {

    override val descriptor = ScaleDriverDescriptor(
        id = DRIVER_ID,
        displayName = "Ant Afu Boohee B1 (AFU-BH-TZ-B1)",
        brand = "Alibaba Ant Afu / Boohee",
        linkMode = ScaleLinkMode.GATT,
    )

    override val serviceUuid: UUID = SERVICE_UUID
    override val notifyCharacteristicUuids: Set<UUID> = emptySet()
    override val subscribeAllNotifiable: Boolean = true

    private var ageYears = 30
    private var sexCode = 1
    private var handshakeSent = false
    private var profileSent = false
    private var liveWeighStartedAtMs: Long? = null
    private var lockedWeightGrams: Int? = null
    private var lockedAtMs: Long? = null
    private var lastFrameAtMs: Long = 0L
    private var commitRequested = false
    private var published = false

    override fun matches(packet: ScaleScanPacket): Boolean {
        val name = packet.deviceName.trim().uppercase()
        return name.contains("AFU") && SERVICE_UUID in packet.serviceUuids
    }

    override fun reset() {
        handshakeSent = false
        profileSent = false
        liveWeighStartedAtMs = null
        lockedWeightGrams = null
        lockedAtMs = null
        lastFrameAtMs = 0L
        commitRequested = false
        published = false
    }

    override fun buildInitCommands(
        profile: ScaleUserProfile,
        ageYears: Int,
        nowEpochSeconds: Long,
        utcOffsetQuarterHours: Int,
    ): List<GattWriteCommand> {
        this.ageYears = ageYears.coerceIn(10, 99)
        this.sexCode = if (profile.sex == BiologicalSex.MALE) 1 else 0
        handshakeSent = true
        // Deliberately omit history dump (0x8E) on connect to avoid pulling shared-scale partner history.
        return listOf(
            writeCmd(buildTimeSync(nowEpochSeconds)),
            writeCmd(buildSyncRequest(first = true)),
            writeCmd(buildSyncRequest(first = false)),
        )
    }

    override fun onNotification(
        characteristicUuid: UUID,
        data: ByteArray,
        nowMs: Long,
    ): List<ScaleSessionEvent> {
        if (published) return emptyList()
        lastFrameAtMs = nowMs
        if (data.size != FRAME_SIZE || u8(data[0]) != 0xAF || u8(data[1]) != 0x45 || !crcValid(data)) {
            return emptyList()
        }
        val cmd = u8(data[2])
        return when (u8(data[18])) {
            WIRE_LIVE_WEIGHT -> handleLiveWeight(data, nowMs)
            WIRE_STORED_RECORD -> handleStoredRecord(cmd, data, nowMs)
            WIRE_CONTROL -> if (cmd == CMD_BODY_COMP_CHUNK) {
                listOf(ScaleSessionEvent.WriteCommands(listOf(writeCmd(buildAck(CMD_BODY_COMP_CHUNK, 0)))))
            } else {
                emptyList()
            }
            else -> emptyList()
        }
    }

    override fun onTimeout(nowMs: Long): List<ScaleSessionEvent> {
        if (published) return emptyList()
        val weightG = lockedWeightGrams ?: return emptyList()
        val lockTime = lockedAtMs ?: return emptyList()
        if (!commitRequested && nowMs - lastFrameAtMs >= IDLE_DELAY_MS) {
            commitRequested = true
            val nowSec = nowMs / 1000L
            return listOf(
                ScaleSessionEvent.WriteCommands(
                    listOf(
                        writeCmd(buildTimeSync(nowSec)),
                        writeCmd(buildSyncRequest(first = true)),
                        writeCmd(buildSyncRequest(first = false)),
                        writeCmd(buildUserProfile(0x4B, 0xB6, nowSec, ageYears, sexCode)),
                        writeCmd(buildUserProfile(0x5B, 0xD9, nowSec, ageYears, sexCode)),
                        writeCmd(buildFrame(CMD_BODY_COMP_CHUNK, WIRE_CONTROL, ByteArray(15))),
                    ),
                ),
            )
        }
        if (nowMs - lockTime >= COMMIT_TIMEOUT_MS) {
            published = true
            return listOf(ScaleSessionEvent.Completed(ScaleReading(weightKg = weightG / 1000.0)))
        }
        return emptyList()
    }

    private fun handleLiveWeight(data: ByteArray, nowMs: Long): List<ScaleSessionEvent> {
        val weightFlags = convertIntEndian(be32(data, 2))
        val weightGrams = weightFlags and WEIGHT_G_MASK
        val locked = ((weightFlags ushr 31) and 1) == 1
        if (liveWeighStartedAtMs == null) liveWeighStartedAtMs = nowMs

        val events = mutableListOf<ScaleSessionEvent>()
        val writes = mutableListOf<GattWriteCommand>()

        if (!profileSent && handshakeSent) {
            profileSent = true
            writes.add(writeCmd(buildUserProfile(0x3F, 0xB6, nowMs / 1000L, ageYears, sexCode)))
        }
        if (locked && weightGrams > 1_000 && lockedWeightGrams != weightGrams) {
            lockedWeightGrams = weightGrams
            lockedAtMs = nowMs
            commitRequested = false
            writes.add(writeCmd(buildAck(WIRE_LIVE_WEIGHT, 0)))
            events.add(ScaleSessionEvent.MeasuringImpedance(weightGrams / 1000.0))
        } else if (!locked && weightGrams > 1_000) {
            events.add(ScaleSessionEvent.MeasuringWeight(weightGrams / 1000.0))
        }
        if (writes.isNotEmpty()) events.add(ScaleSessionEvent.WriteCommands(writes))
        return events
    }

    private fun handleStoredRecord(cmd: Int, data: ByteArray, nowMs: Long): List<ScaleSessionEvent> {
        val startedMs = liveWeighStartedAtMs ?: return emptyList()
        val liveG = lockedWeightGrams ?: return emptyList()
        val timestampSec = u8(data[3]).toLong() or (u8(data[4]).toLong() shl 8) or
            (u8(data[5]).toLong() shl 16) or (u8(data[6]).toLong() shl 24)
        val weightFlags = convertIntEndian(be32(data, 7))
        val weightGrams = weightFlags and WEIGHT_G_MASK
        val resistance = u8(data[13]) or (u8(data[14]) shl 8)
        val sequence = (cmd ushr 2) and 0x3F

        val isFresh = timestampSec >= (startedMs / 1000L) - 60L &&
            abs((nowMs / 1000L) - timestampSec) <= FRESH_RECORD_WINDOW_S &&
            abs(weightGrams - liveG) <= FRESH_WEIGHT_TOLERANCE_G

        if (!isFresh) return emptyList()

        published = true
        return listOf(
            ScaleSessionEvent.WriteCommands(listOf(writeCmd(buildAck(WIRE_STORED_RECORD, sequence)))),
            ScaleSessionEvent.Completed(
                ScaleReading(
                    weightKg = weightGrams / 1000.0,
                    impedanceOhm = resistance.takeIf { it in 100..1500 }?.toDouble(),
                ),
            ),
        )
    }

    private fun writeCmd(payload: ByteArray) = GattWriteCommand(
        serviceUuid = WRITE_SERVICE,
        characteristicUuid = WRITE_CHARACTERISTIC,
        payload = payload,
        withResponse = true,
    )

    companion object {
        const val DRIVER_ID = "afu.bh-tz-b1"
        val SERVICE_UUID: UUID = ScaleDriverRegistry.uuid16(0xFC50)
        val WRITE_SERVICE: UUID = UUID.fromString("af000000-9f2d-4c8a-8d6f-6a7b45f90000")
        val WRITE_CHARACTERISTIC: UUID = UUID.fromString("af000002-9f2d-4c8a-8d6f-6a7b45f90000")

        private const val FRAME_SIZE = 20
        private const val WIRE_STORED_RECORD = 0x54
        private const val WIRE_LIVE_WEIGHT = 0x51
        private const val WIRE_CONTROL = 0x5F
        private const val WIRE_SYNC_REQUEST = 0x62
        private const val WIRE_USER_PROFILE = 0x61
        private const val CMD_TIME_SYNC = 0x16
        private const val CMD_SYNC_REQUEST = 0x04
        private const val CMD_ACK = 0x12
        private const val CMD_BODY_COMP_CHUNK = 0x14
        private const val WEIGHT_G_MASK = 0x3FFFF
        private const val IDLE_DELAY_MS = 2_000L
        private const val COMMIT_TIMEOUT_MS = 15_000L
        private const val FRESH_RECORD_WINDOW_S = 600L
        private const val FRESH_WEIGHT_TOLERANCE_G = 1_000

        private fun buildTimeSync(nowEpochSeconds: Long): ByteArray =
            buildFrame(CMD_TIME_SYNC, WIRE_CONTROL, time4(nowEpochSeconds) + byteArrayOf(0x20) + ByteArray(10))

        private fun buildSyncRequest(first: Boolean): ByteArray {
            val body = if (first) {
                byteArrayOf(
                    0x00, 0x01, 0xAF.toByte(), 0xB6.toByte(), 0x17, 0x1D, 0x01,
                    0x00, 0x02, 0xB4.toByte(), 0xC6.toByte(), 0x1B, 0x56, 0x01, 0x00,
                )
            } else {
                byteArrayOf(
                    0x01, 0x03, 0xA5.toByte(), 0xF8.toByte(), 0x11, 0x1D, 0x02,
                    0x00, 0x04, 0xB4.toByte(), 0xC6.toByte(), 0x1B, 0x1D, 0x01, 0x00,
                )
            }
            return buildFrame(CMD_SYNC_REQUEST, WIRE_SYNC_REQUEST, body)
        }

        private fun buildUserProfile(
            variantCode: Int,
            openByte: Int,
            nowEpochSeconds: Long,
            age: Int,
            sex: Int,
        ): ByteArray {
            val targetX100 = 6000
            val body = time4(nowEpochSeconds) + byteArrayOf(
                0x00, 0x01,
                0xAF.toByte(), openByte.toByte(), 0x17,
                (age and 0xFF).toByte(), (sex and 0xFF).toByte(),
                (targetX100 and 0xFF).toByte(), ((targetX100 ushr 8) and 0xFF).toByte(),
                0x03, 0x00,
            )
            return buildFrame(variantCode, WIRE_USER_PROFILE, body)
        }

        private fun buildAck(replyWireType: Int, correlationIndex: Int): ByteArray =
            buildFrame(
                CMD_ACK,
                WIRE_CONTROL,
                byteArrayOf((replyWireType and 0xFF).toByte(), 0x00, (correlationIndex and 0xFF).toByte()) + ByteArray(12),
            )

        private fun buildFrame(cmd: Int, wireType: Int, body: ByteArray): ByteArray {
            val b = ByteArray(FRAME_SIZE)
            b[0] = 0xAF.toByte()
            b[1] = 0x45.toByte()
            b[2] = (cmd and 0xFF).toByte()
            body.copyInto(b, 3)
            b[18] = (wireType and 0xFF).toByte()
            var sum = 0
            for (i in 2 until 19) sum += u8(b[i])
            b[19] = (sum and 0x1F).toByte()
            return b
        }

        private fun time4(nowEpochSeconds: Long): ByteArray {
            val v = convertIntEndian((nowEpochSeconds and 0xFFFF_FFFFL).toInt())
            return byteArrayOf(
                ((v ushr 24) and 0xFF).toByte(),
                ((v ushr 16) and 0xFF).toByte(),
                ((v ushr 8) and 0xFF).toByte(),
                (v and 0xFF).toByte(),
            )
        }

        private fun crcValid(raw: ByteArray): Boolean {
            var sum = 0
            for (i in 2 until 19) sum += u8(raw[i])
            return (sum and 0x1F) == (u8(raw[19]) and 0x1F)
        }

        private fun convertIntEndian(v: Int): Int =
            ((v and 0xFF) shl 24) or ((v and 0xFF00) shl 8) or
                ((v ushr 8) and 0xFF00) or ((v ushr 24) and 0xFF)

        private fun be32(raw: ByteArray, start: Int): Int =
            (u8(raw[start]) shl 24) or (u8(raw[start + 1]) shl 16) or
                (u8(raw[start + 2]) shl 8) or u8(raw[start + 3])

        private fun u8(byte: Byte): Int = byte.toInt() and 0xFF
    }
}
