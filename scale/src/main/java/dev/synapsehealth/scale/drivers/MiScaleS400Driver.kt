/*
 * SynapseHealth — Xiaomi Body Composition Scale S400 Driver
 * Copyright (C) 2026 SynapseHealth contributors
 * Wire protocol and AES-CCM layout adapted from openScale (Copyright (C) 2025 openScale contributors, GPL-3.0-or-later)
 * and lswiderski/mi-scale-exporter.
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class MiScaleS400Driver : BroadcastScaleDriver {

    override val descriptor = ScaleDriverDescriptor(
        id = DRIVER_ID,
        displayName = "Xiaomi Body Composition Scale S400",
        brand = "Xiaomi",
        linkMode = ScaleLinkMode.BROADCAST,
        requiresBindKey = true,
    )

    private var pendingWeightKg: Double? = null
    private var pendingLowOhm: Double? = null
    private var pendingHeartRate: Int? = null
    private var pendingAtMs: Long? = null
    private var consecutiveDecryptFailures = 0
    private var warnedMissingKey = false
    private var published = false

    override fun matches(packet: ScaleScanPacket): Boolean {
        val name = packet.deviceName.trim().uppercase()
        return KNOWN_PATTERNS.any { name.contains(it) }
    }

    override fun reset() {
        pendingWeightKg = null
        pendingLowOhm = null
        pendingHeartRate = null
        pendingAtMs = null
        consecutiveDecryptFailures = 0
        warnedMissingKey = false
        published = false
    }

    override fun onAdvertisement(
        packet: ScaleScanPacket,
        config: ScaleDriverConfig,
        nowMs: Long,
    ): List<ScaleSessionEvent> {
        if (published) return emptyList()

        val bindKey = config.bindKeyHex?.trim()?.lowercase()
        if (bindKey.isNullOrEmpty() || !isValidBindKey(bindKey)) {
            if (!warnedMissingKey) {
                warnedMissingKey = true
                return listOf(ScaleSessionEvent.ConfigRequired("bind_key"))
            }
            return emptyList()
        }

        val serviceData = extractServiceData(packet) ?: return emptyList()
        val decoded = decryptPacket(serviceData, packet.macAddress, bindKey)
        if (decoded == null) {
            consecutiveDecryptFailures++
            if (consecutiveDecryptFailures >= AUTH_FAILURE_THRESHOLD && !warnedMissingKey) {
                warnedMissingKey = true
                return listOf(ScaleSessionEvent.ConfigRequired("bind_key"))
            }
            return emptyList()
        }
        consecutiveDecryptFailures = 0

        if (decoded.weightKg > 0.0) {
            pendingWeightKg = decoded.weightKg
            pendingLowOhm = decoded.impedanceLowOhm
            pendingHeartRate = decoded.heartRateBpm
            if (pendingAtMs == null) pendingAtMs = nowMs
            return listOf(ScaleSessionEvent.MeasuringImpedance(decoded.weightKg))
        }

        val weight = pendingWeightKg ?: return emptyList()
        val highOhm = decoded.impedanceHighOhm ?: return emptyList()
        published = true
        return listOf(
            ScaleSessionEvent.Completed(
                ScaleReading(
                    weightKg = weight,
                    impedanceOhm = pendingLowOhm ?: highOhm,
                    secondaryImpedanceOhm = if (pendingLowOhm != null) highOhm else null,
                    heartRateBpm = pendingHeartRate,
                ),
            ),
        )
    }

    override fun onTimeout(nowMs: Long): List<ScaleSessionEvent> {
        if (published) return emptyList()
        val weight = pendingWeightKg ?: return emptyList()
        val startedAt = pendingAtMs ?: return emptyList()
        if (nowMs - startedAt < PACKET_B_WAIT_MS) return emptyList()
        published = true
        return listOf(
            ScaleSessionEvent.Completed(
                ScaleReading(
                    weightKg = weight,
                    impedanceOhm = pendingLowOhm,
                    heartRateBpm = pendingHeartRate,
                ),
            ),
        )
    }

    private fun extractServiceData(packet: ScaleScanPacket): ByteArray? {
        packet.serviceData[SERVICE_181B]?.takeIf { it.size in 24..26 }?.let { return it }
        packet.serviceData.values.firstOrNull { it.size in 24..26 }?.let { return it }
        return null
    }

    internal data class DecodedS400Packet(
        val weightKg: Double,
        val impedanceLowOhm: Double?,
        val impedanceHighOhm: Double?,
        val heartRateBpm: Int?,
    )

    companion object {
        const val DRIVER_ID = "xiaomi.s400"
        val SERVICE_181B: UUID = ScaleDriverRegistry.uuid16(0x181B)

        private const val BIND_KEY_HEX_LENGTH = 32
        private const val WEIGHT_MASK = 0x7FF
        private const val PACKET_B_WAIT_MS = 10_000L
        private const val AUTH_FAILURE_THRESHOLD = 3
        private val AAD = byteArrayOf(0x11)
        private val KNOWN_PATTERNS = listOf("SCALE S400", "XMTZC14HM")

        fun isValidBindKey(bindKey: String): Boolean =
            bindKey.length == BIND_KEY_HEX_LENGTH &&
                bindKey.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }

        internal fun decryptPacket(
            advertisementData: ByteArray,
            macAddress: String,
            bindKeyHex: String,
        ): DecodedS400Packet? {
            if (!isValidBindKey(bindKeyHex)) return null
            val data = when (advertisementData.size) {
                26 -> advertisementData.copyOfRange(2, 26)
                24 -> advertisementData
                else -> return null
            }
            val macClean = macAddress.replace(":", "").trim()
            if (macClean.length != 12) return null
            val macBytes = hexToBytes(macClean) ?: return null
            val keyBytes = hexToBytes(bindKeyHex) ?: return null

            val nonce = macBytes.reversedArray() +
                data.copyOfRange(2, 5) +
                data.copyOfRange(data.size - 7, data.size - 4)
            val encrypted = data.copyOfRange(5, data.size - 7)
            val mic = data.copyOfRange(data.size - 4, data.size)

            val plaintext = aesCcmDecrypt(keyBytes, nonce, AAD, encrypted + mic, tagLen = 4) ?: return null
            if (plaintext.size < 12) return null

            val value = ByteBuffer.wrap(plaintext, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val weightBits = value and WEIGHT_MASK
            val weightRaw = if (weightBits == WEIGHT_MASK) 0 else weightBits
            val hrRaw = (value ushr 11) and 0x7F
            val impedanceRaw = value ushr 18

            val weightKg = weightRaw / 10.0
            val heartRate = if (hrRaw in 1..126) hrRaw + 50 else null
            val impedanceLow = if (weightRaw != 0 && impedanceRaw != 0) impedanceRaw / 10.0 else null
            val impedanceHigh = if (weightRaw == 0 && impedanceRaw != 0) impedanceRaw / 10.0 else null

            return if (weightRaw != 0 || impedanceHigh != null) {
                DecodedS400Packet(weightKg, impedanceLow, impedanceHigh, heartRate)
            } else {
                null
            }
        }

        /** RFC 3610 AES-CCM encryption (12-byte nonce, short AAD, 4-byte tag) via standard JCA AES/ECB. */
        internal fun aesCcmEncrypt(
            key: ByteArray,
            nonce: ByteArray,
            aad: ByteArray,
            plaintext: ByteArray,
            tagLen: Int,
        ): ByteArray {
            val aes = Cipher.getInstance("AES/ECB/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
            }
            val l = 15 - nonce.size
            val mac = computeCbcMac(aes, nonce, aad, plaintext, tagLen, l)
            val s0 = counterBlock(aes, nonce, l, 0)
            val encryptedTag = ByteArray(tagLen) { i -> (mac[i].toInt() xor s0[i].toInt()).toByte() }
            val cipherText = ctrXor(aes, nonce, l, plaintext)
            return cipherText + encryptedTag
        }

        internal fun aesCcmDecrypt(
            key: ByteArray,
            nonce: ByteArray,
            aad: ByteArray,
            cipherAndTag: ByteArray,
            tagLen: Int,
        ): ByteArray? {
            if (cipherAndTag.size < tagLen) return null
            val aes = Cipher.getInstance("AES/ECB/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
            }
            val l = 15 - nonce.size
            val cipherText = cipherAndTag.copyOfRange(0, cipherAndTag.size - tagLen)
            val receivedTag = cipherAndTag.copyOfRange(cipherAndTag.size - tagLen, cipherAndTag.size)
            val plaintext = ctrXor(aes, nonce, l, cipherText)
            val expectedMac = computeCbcMac(aes, nonce, aad, plaintext, tagLen, l)
            val s0 = counterBlock(aes, nonce, l, 0)
            var diff = 0
            for (i in 0 until tagLen) {
                val expectedTagByte = (expectedMac[i].toInt() xor s0[i].toInt()) and 0xFF
                diff = diff or (expectedTagByte xor (receivedTag[i].toInt() and 0xFF))
            }
            return if (diff == 0) plaintext else null
        }

        private fun computeCbcMac(
            aes: Cipher,
            nonce: ByteArray,
            aad: ByteArray,
            plaintext: ByteArray,
            tagLen: Int,
            l: Int,
        ): ByteArray {
            val b0 = ByteArray(16)
            val hasAad = if (aad.isNotEmpty()) 0x40 else 0
            val mPrime = ((tagLen - 2) / 2) shl 3
            b0[0] = (hasAad or mPrime or (l - 1)).toByte()
            nonce.copyInto(b0, 1)
            var msgLen = plaintext.size
            for (i in 0 until l) {
                b0[15 - i] = (msgLen and 0xFF).toByte()
                msgLen = msgLen ushr 8
            }
            var x = aes.doFinal(b0)

            if (aad.isNotEmpty()) {
                val aadBlock = ByteArray(((2 + aad.size + 15) / 16) * 16)
                aadBlock[0] = ((aad.size ushr 8) and 0xFF).toByte()
                aadBlock[1] = (aad.size and 0xFF).toByte()
                aad.copyInto(aadBlock, 2)
                x = cbcFeed(aes, x, aadBlock)
            }
            if (plaintext.isNotEmpty()) {
                val padded = ByteArray(((plaintext.size + 15) / 16) * 16)
                plaintext.copyInto(padded, 0)
                x = cbcFeed(aes, x, padded)
            }
            return x.copyOfRange(0, tagLen)
        }

        private fun cbcFeed(aes: Cipher, initial: ByteArray, blocks: ByteArray): ByteArray {
            var x = initial
            var offset = 0
            while (offset < blocks.size) {
                val block = ByteArray(16) { i -> (x[i].toInt() xor blocks[offset + i].toInt()).toByte() }
                x = aes.doFinal(block)
                offset += 16
            }
            return x
        }

        private fun ctrXor(aes: Cipher, nonce: ByteArray, l: Int, input: ByteArray): ByteArray {
            val output = ByteArray(input.size)
            var counter = 1
            var offset = 0
            while (offset < input.size) {
                val keystream = counterBlock(aes, nonce, l, counter++)
                val chunk = minOf(16, input.size - offset)
                for (i in 0 until chunk) {
                    output[offset + i] = (input[offset + i].toInt() xor keystream[i].toInt()).toByte()
                }
                offset += chunk
            }
            return output
        }

        private fun counterBlock(aes: Cipher, nonce: ByteArray, l: Int, counter: Int): ByteArray {
            val a = ByteArray(16)
            a[0] = (l - 1).toByte()
            nonce.copyInto(a, 1)
            var c = counter
            for (i in 0 until l) {
                a[15 - i] = (c and 0xFF).toByte()
                c = c ushr 8
            }
            return aes.doFinal(a)
        }

        private fun hexToBytes(hex: String): ByteArray? = runCatching {
            hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }.getOrNull()
    }
}
