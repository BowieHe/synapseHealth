package dev.synapsehealth.scale.drivers

import dev.synapsehealth.scale.api.ScaleDriverConfig
import dev.synapsehealth.scale.api.ScaleDriverRegistry
import dev.synapsehealth.scale.api.ScaleScanPacket
import dev.synapsehealth.scale.api.ScaleSessionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiScaleDriverTest {
    private val svc181D = ScaleDriverRegistry.uuid16(0x181D)
    private val svc181B = ScaleDriverRegistry.uuid16(0x181B)

    @Test
    fun `matches Xiaomi Mi Scale 1 and 2 names and ignores S400`() {
        val driver = MiScaleDriver()
        assertTrue(driver.matches(ScaleScanPacket("MI_SCALE", "11:22:33:44:55:66")))
        assertTrue(driver.matches(ScaleScanPacket("MIBFS", "11:22:33:44:55:66")))
        assertTrue(driver.matches(ScaleScanPacket("MIBCS", "11:22:33:44:55:66")))
        assertTrue(driver.matches(ScaleScanPacket("XMTZC05HM", "11:22:33:44:55:66")))
        assertFalse(driver.matches(ScaleScanPacket("Xiaomi Scale S400 8E8B", "11:22:33:44:55:66")))
    }

    @Test
    fun `parses Mi Scale 1 0x181D weight in kg and jin and ignores unstable or removed load`() {
        val driver = MiScaleDriver()
        val cfg = ScaleDriverConfig()

        // Stabilized kg: ctrl0 = 0x22 (bit 5 stabilized, kg = 0x00), weight = 70.50 kg -> 14100 (0x3714) LE
        val stabilizedKg = byteArrayOf(0x22, 0x14, 0x37, 0xEA.toByte(), 0x07, 0x03, 0x08, 0x0A, 0x00, 0x00)
        val unstableKg = byteArrayOf(0x02, 0x14, 0x37, 0xEA.toByte(), 0x07, 0x03, 0x08, 0x0A, 0x00, 0x00)
        val removedLoad = byteArrayOf(0xA2.toByte(), 0x14, 0x37, 0xEA.toByte(), 0x07, 0x03, 0x08, 0x0A, 0x00, 0x00)

        val liveEvent = driver.onAdvertisement(
            ScaleScanPacket("MI_SCALE", "11:22:33:44:55:66", serviceData = mapOf(svc181D to unstableKg)),
            cfg,
            nowMs = 1_000L,
        ).single() as ScaleSessionEvent.MeasuringWeight
        assertEquals(70.5, liveEvent.liveWeightKg, 0.01)

        assertTrue(
            driver.onAdvertisement(
                ScaleScanPacket("MI_SCALE", "11:22:33:44:55:66", serviceData = mapOf(svc181D to removedLoad)),
                cfg,
                nowMs = 1_500L,
            ).isEmpty(),
        )

        val done = driver.onAdvertisement(
            ScaleScanPacket("MI_SCALE", "11:22:33:44:55:66", serviceData = mapOf(svc181D to stabilizedKg)),
            cfg,
            nowMs = 2_000L,
        ).single() as ScaleSessionEvent.Completed
        assertEquals(70.5, done.reading.weightKg, 0.01)
        assertNull(done.reading.impedanceOhm)

        // Jin unit (bit 4 set in ctrl0): 141.00 jin = 70.50 kg -> raw = 14100 (0x3714)
        driver.reset()
        val stabilizedJin = byteArrayOf(0x30, 0x14, 0x37, 0xEA.toByte(), 0x07, 0x03, 0x08, 0x0A, 0x00, 0x00)
        val doneJin = driver.onAdvertisement(
            ScaleScanPacket("MI_SCALE", "11:22:33:44:55:66", serviceData = mapOf(svc181D to stabilizedJin)),
            cfg,
            nowMs = 3_000L,
        ).single() as ScaleSessionEvent.Completed
        assertEquals(70.5, doneJin.reading.weightKg, 0.01)
    }

    @Test
    fun `parses Mi Body Composition Scale 2 0x181B weight and impedance once and deduplicates`() {
        val driver = MiScaleDriver()
        val cfg = ScaleDriverConfig()

        // 13-byte 0x181B payload: ctrl0=0x02 (kg), ctrl1=0x22 (bit 1 impedance stabilized, bit 5 weight stabilized)
        // impedance at [9..10] = 512 Ohm (0x0200 LE -> 0x00, 0x02), weight at [11..12] = 68.40 kg -> 13680 (0x3570 LE -> 0x70, 0x35)
        val payload = byteArrayOf(
            0x02, 0x22,
            0xEA.toByte(), 0x07, 0x03, 0x08, 0x0A, 0x00, 0x00,
            0x00, 0x02,
            0x70, 0x35,
        )
        val packet = ScaleScanPacket("MIBFS", "11:22:33:44:55:66", serviceData = mapOf(svc181B to payload))
        val done = driver.onAdvertisement(packet, cfg, nowMs = 1_000L).single() as ScaleSessionEvent.Completed
        assertEquals(68.4, done.reading.weightKg, 0.01)
        assertEquals(512.0, done.reading.impedanceOhm!!, 0.01)

        // Repeated identical frame must not emit again
        assertTrue(driver.onAdvertisement(packet, cfg, nowMs = 1_500L).isEmpty())
    }

    @Test
    fun `Mi Body Composition Scale 2 defers step-off completion and times out after grace window`() {
        val driver = MiScaleDriver()
        val cfg = ScaleDriverConfig()

        // Stabilized weight 68.40 kg without impedance (ctrl1 = 0x20: weight stabilized, no impedance bit)
        val weightLockedOnly = byteArrayOf(
            0x02, 0x20,
            0xEA.toByte(), 0x07, 0x03, 0x08, 0x0A, 0x00, 0x00,
            0x00, 0x00,
            0x70, 0x35,
        )
        val removedAfterLock = byteArrayOf(
            0x02, 0xA0.toByte(),
            0xEA.toByte(), 0x07, 0x03, 0x08, 0x0A, 0x00, 0x00,
            0x00, 0x00,
            0x70, 0x35,
        )

        val waiting = driver.onAdvertisement(
            ScaleScanPacket("MIBFS", "11:22:33:44:55:66", serviceData = mapOf(svc181B to weightLockedOnly)),
            cfg,
            nowMs = 1_000L,
        ).single() as ScaleSessionEvent.MeasuringImpedance
        assertEquals(68.4, waiting.lockedWeightKg, 0.01)

        val stepOffMarker = driver.onAdvertisement(
            ScaleScanPacket("MIBFS", "11:22:33:44:55:66", serviceData = mapOf(svc181B to removedAfterLock)),
            cfg,
            nowMs = 3_000L,
        ).single() as ScaleSessionEvent.MeasuringWeight
        assertEquals(0.0, stepOffMarker.liveWeightKg, 0.01)
        assertTrue(driver.onTimeout(nowMs = 14_000L).isEmpty())
        val stepOffFallback = driver.onTimeout(nowMs = 63_500L).single() as ScaleSessionEvent.Completed
        assertEquals(68.4, stepOffFallback.reading.weightKg, 0.01)
        assertNull(stepOffFallback.reading.impedanceOhm)

        // Timeout fallback when user stays on scale but impedance never stabilizes
        driver.reset()
        driver.onAdvertisement(
            ScaleScanPacket("MIBFS", "11:22:33:44:55:66", serviceData = mapOf(svc181B to weightLockedOnly)),
            cfg,
            nowMs = 10_000L,
        )
        val timeoutDone = driver.onTimeout(nowMs = 21_000L).single() as ScaleSessionEvent.Completed
        assertEquals(68.4, timeoutDone.reading.weightKg, 0.01)
        assertNull(timeoutDone.reading.impedanceOhm)
    }

    @Test
    fun `Mi Body Composition Scale 2 reweigh after step-off completes with the new weight`() {
        val driver = MiScaleDriver()
        val cfg = ScaleDriverConfig()

        // 68.40 kg (0x3570 = 13680) clothed, 67.40 kg (0x34A8 = 13480) unclothed
        val firstLock = byteArrayOf(
            0x02, 0x20,
            0xEA.toByte(), 0x07, 0x03, 0x08, 0x0A, 0x00, 0x00,
            0x00, 0x00,
            0x70, 0x35,
        )
        val removed = byteArrayOf(
            0x02, 0xA0.toByte(),
            0xEA.toByte(), 0x07, 0x03, 0x08, 0x0A, 0x00, 0x00,
            0x00, 0x00,
            0x70, 0x35,
        )
        val secondLock = byteArrayOf(
            0x02, 0x20,
            0xEA.toByte(), 0x07, 0x03, 0x08, 0x0B, 0x00, 0x00,
            0x00, 0x00,
            0xA8.toByte(), 0x34,
        )
        val secondImpedance = byteArrayOf(
            0x02, 0x22,
            0xEA.toByte(), 0x07, 0x03, 0x08, 0x0B, 0x00, 0x00,
            0x00, 0x02,
            0xA8.toByte(), 0x34,
        )

        driver.onAdvertisement(ScaleScanPacket("MIBFS", "11:22:33:44:55:66", serviceData = mapOf(svc181B to firstLock)), cfg, 1_000L)
        driver.onAdvertisement(ScaleScanPacket("MIBFS", "11:22:33:44:55:66", serviceData = mapOf(svc181B to removed)), cfg, 3_000L)

        val waitingSecond = driver.onAdvertisement(
            ScaleScanPacket("MIBFS", "11:22:33:44:55:66", serviceData = mapOf(svc181B to secondLock)),
            cfg,
            nowMs = 25_000L,
        ).single() as ScaleSessionEvent.MeasuringImpedance
        assertEquals(67.4, waitingSecond.lockedWeightKg, 0.01)

        val done = driver.onAdvertisement(
            ScaleScanPacket("MIBFS", "11:22:33:44:55:66", serviceData = mapOf(svc181B to secondImpedance)),
            cfg,
            nowMs = 27_000L,
        ).single() as ScaleSessionEvent.Completed
        assertEquals(67.4, done.reading.weightKg, 0.01)
        assertEquals(512.0, done.reading.impedanceOhm!!, 0.01)
    }
}
