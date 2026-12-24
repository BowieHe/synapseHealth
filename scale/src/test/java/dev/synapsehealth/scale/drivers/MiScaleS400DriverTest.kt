package dev.synapsehealth.scale.drivers

import dev.synapsehealth.scale.api.ScaleDriverConfig
import dev.synapsehealth.scale.api.ScaleDriverRegistry
import dev.synapsehealth.scale.api.ScaleScanPacket
import dev.synapsehealth.scale.api.ScaleSessionEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiScaleS400DriverTest {
    private val svc181B = ScaleDriverRegistry.uuid16(0x181B)
    private val mac = "A4:C1:38:12:34:56"
    private val bindKey = "00112233445566778899aabbccddeeff"

    private fun buildEncryptedS400Packet(
        weightRaw: Int,
        heartRateRaw: Int,
        impedanceRaw: Int,
        counter: Byte,
    ): ByteArray {
        val packed = (weightRaw and 0x7FF) or ((heartRateRaw and 0x7F) shl 11) or (impedanceRaw shl 18)
        val plaintext = ByteArray(12)
        ByteBuffer.wrap(plaintext, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(packed)

        val headerPrefix = byteArrayOf(0x58, 0x58, 0x45, 0x1A, counter)
        val counterTail = byteArrayOf(0x01, 0x02, 0x03)
        val macBytes = mac.replace(":", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val nonce = macBytes.reversedArray() + headerPrefix.copyOfRange(2, 5) + counterTail
        val keyBytes = bindKey.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val cipherAndMic = MiScaleS400Driver.aesCcmEncrypt(keyBytes, nonce, byteArrayOf(0x11), plaintext, tagLen = 4)
        val cipher = cipherAndMic.copyOfRange(0, plaintext.size)
        val mic = cipherAndMic.copyOfRange(plaintext.size, cipherAndMic.size)
        return headerPrefix + cipher + counterTail + mic
    }

    @Test
    fun `emits ConfigRequired when bind key is missing or invalid`() {
        val driver = MiScaleS400Driver()
        val raw = buildEncryptedS400Packet(weightRaw = 705, heartRateRaw = 22, impedanceRaw = 5120, counter = 1)
        val packet = ScaleScanPacket("Xiaomi Scale S400 3456", mac, serviceData = mapOf(svc181B to raw))

        val events = driver.onAdvertisement(packet, ScaleDriverConfig(bindKeyHex = ""), nowMs = 1_000L)
        val required = events.single() as ScaleSessionEvent.ConfigRequired
        assertEquals("bind_key", required.key)
    }

    @Test
    fun `decrypts Packet A and Packet B into complete dual-frequency reading with heart rate and rejects tampered tag`() {
        val driver = MiScaleS400Driver()
        val cfg = ScaleDriverConfig(bindKeyHex = bindKey)

        // Tampered packet must be silently rejected
        val badRaw = buildEncryptedS400Packet(weightRaw = 705, heartRateRaw = 22, impedanceRaw = 5120, counter = 1)
        badRaw[badRaw.lastIndex] = (badRaw.last().toInt() xor 0xFF).toByte()
        assertTrue(
            driver.onAdvertisement(
                ScaleScanPacket("Xiaomi Scale S400 3456", mac, serviceData = mapOf(svc181B to badRaw)),
                cfg,
                nowMs = 1_000L,
            ).isEmpty(),
        )

        // Packet A: 70.5 kg (705), HR = 72 bpm (22 + 50), low-freq impedance = 512.0 Ohm (5120)
        val packetA = buildEncryptedS400Packet(weightRaw = 705, heartRateRaw = 22, impedanceRaw = 5120, counter = 2)
        val eventsA = driver.onAdvertisement(
            ScaleScanPacket("Xiaomi Scale S400 3456", mac, serviceData = mapOf(svc181B to packetA)),
            cfg,
            nowMs = 2_000L,
        )
        assertTrue(eventsA.single() is ScaleSessionEvent.MeasuringImpedance)

        // Packet B: weight = 0, high-freq impedance = 440.0 Ohm (4400)
        val packetB = buildEncryptedS400Packet(weightRaw = 0, heartRateRaw = 0, impedanceRaw = 4400, counter = 3)
        val done = driver.onAdvertisement(
            ScaleScanPacket("Xiaomi Scale S400 3456", mac, serviceData = mapOf(svc181B to packetB)),
            cfg,
            nowMs = 3_000L,
        ).single() as ScaleSessionEvent.Completed

        assertEquals(70.5, done.reading.weightKg, 0.01)
        assertEquals(512.0, done.reading.impedanceOhm!!, 0.01)
        assertEquals(440.0, done.reading.secondaryImpedanceOhm!!, 0.01)
        assertEquals(72, done.reading.heartRateBpm)
    }

    @Test
    fun `emits weight-and-low-impedance fallback on timeout when Packet B never arrives and surfaces wrong bind key`() {
        val driver = MiScaleS400Driver()
        val cfg = ScaleDriverConfig(bindKeyHex = bindKey)
        val packetA = buildEncryptedS400Packet(weightRaw = 705, heartRateRaw = 22, impedanceRaw = 5120, counter = 4)

        driver.onAdvertisement(
            ScaleScanPacket("Xiaomi Scale S400 3456", mac, serviceData = mapOf(svc181B to packetA)),
            cfg,
            nowMs = 1_000L,
        )
        assertTrue(driver.onTimeout(nowMs = 6_000L).isEmpty())
        val fallback = driver.onTimeout(nowMs = 11_500L).single() as ScaleSessionEvent.Completed
        assertEquals(70.5, fallback.reading.weightKg, 0.01)
        assertEquals(512.0, fallback.reading.impedanceOhm!!, 0.01)
        assertEquals(72, fallback.reading.heartRateBpm)

        // Wrong 32-hex bind key must report ConfigRequired after repeated auth failures
        driver.reset()
        val wrongCfg = ScaleDriverConfig(bindKeyHex = "ffffffffffffffffffffffffffffffff")
        val packet = ScaleScanPacket("Xiaomi Scale S400 3456", mac, serviceData = mapOf(svc181B to packetA))
        assertTrue(driver.onAdvertisement(packet, wrongCfg, nowMs = 1_000L).isEmpty())
        assertTrue(driver.onAdvertisement(packet, wrongCfg, nowMs = 2_000L).isEmpty())
        val authErr = driver.onAdvertisement(packet, wrongCfg, nowMs = 3_000L).single() as ScaleSessionEvent.ConfigRequired
        assertEquals("bind_key", authErr.key)
    }
}
