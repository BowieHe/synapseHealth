package dev.synapsehealth.scale.drivers

import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleDriverRegistry
import dev.synapsehealth.scale.api.ScaleScanPacket
import dev.synapsehealth.scale.api.ScaleSessionEvent
import dev.synapsehealth.scale.api.ScaleUserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfuA1DriverTest {
    private val profile = ScaleUserProfile(heightCm = 175, birthYear = 1995, sex = BiologicalSex.MALE)

    private fun hex(s: String): ByteArray =
        s.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `matches AFU-WL-TZ-A1 by name prefix and shorter AFU-WL with FFB0 service`() {
        val driver = AfuA1Driver()
        assertTrue(driver.matches(ScaleScanPacket("AFU-WL-TZ-A1", "D0:5C:00:12:15:05")))
        assertTrue(
            driver.matches(
                ScaleScanPacket(
                    "AFU-WL",
                    "D0:5C:00:12:15:05",
                    serviceUuids = setOf(ScaleDriverRegistry.uuid16(0xFFB0)),
                ),
            ),
        )
        assertFalse(driver.matches(ScaleScanPacket("AFU-BH-TZ-B1", "AA:BB:CC:DD:EE:FF")))
        assertFalse(driver.matches(ScaleScanPacket("MIBFS", "AA:BB:CC:DD:EE:FF")))
    }

    @Test
    fun `builds 20-byte AC 27 init command with valid checksum and AFU sex code`() {
        val driver = AfuA1Driver()
        val maleCmd = driver.buildInitCommands(profile, ageYears = 31, nowEpochSeconds = 1_700_000_000L, utcOffsetQuarterHours = 32).single()
        val frame = maleCmd.payload

        assertEquals(20, frame.size)
        assertEquals(0xAC, frame[0].toInt() and 0xFF)
        assertEquals(0x27, frame[1].toInt() and 0xFF)
        assertEquals(175, frame[9].toInt() and 0xFF)
        assertEquals(31, frame[12].toInt() and 0xFF)
        assertEquals(1, frame[13].toInt() and 0xFF)
        assertEquals(0xD0, frame[18].toInt() and 0xFF)
        val expectedChecksum = (2..18).sumOf { frame[it].toInt() and 0xFF } and 0xFF
        assertEquals(expectedChecksum, frame[19].toInt() and 0xFF)

        val femaleCmd = driver.buildInitCommands(
            profile.copy(sex = BiologicalSex.FEMALE),
            ageYears = 28,
            nowEpochSeconds = 1_700_000_000L,
            utcOffsetQuarterHours = 32,
        ).single()
        assertEquals(2, femaleCmd.payload[13].toInt() and 0xFF)
    }

    @Test
    fun `swinging D5 with byte6=0x02 does not lock and ignores placeholder 1344 ohm until real D6 arrives`() {
        val driver = AfuA1Driver()
        val notifyUuid = driver.notifyCharacteristicUuids.single()

        // Real capture: swinging weight 72.35 kg (byte[2] == 0x00, byte[6] == 0x02, bytes[8..9] == 05 40 = 1344)
        val swinging = hex("AC 29 00 69 1A 9E 02 00 05 40 00 64 00 00 00 00 00 29 D5 0A")
        val swingEvents = driver.onNotification(notifyUuid, swinging, nowMs = 1_000L)
        assertEquals(1, swingEvents.size)
        val measuring = swingEvents.single() as ScaleSessionEvent.MeasuringWeight
        assertEquals(72.35, measuring.liveWeightKg, 0.01)

        // Real capture: locked weight 72.35 kg (byte[2] == 0x80)
        val locked = hex("AC 29 80 69 1A 9E 02 00 05 40 00 64 00 00 00 00 00 29 D5 0A")
        val lockEvents = driver.onNotification(notifyUuid, locked, nowMs = 2_000L)
        val waitingImp = lockEvents.single() as ScaleSessionEvent.MeasuringImpedance
        assertEquals(72.35, waitingImp.lockedWeightKg, 0.01)

        // D8 history frame must be completely ignored (preserves partner's offline records)
        val history = hex("AC 29 00 69 1A 9E 02 00 00 00 00 00 00 00 00 00 00 29 D8 00")
        assertTrue(driver.onNotification(notifyUuid, history, nowMs = 3_000L).isEmpty())

        // Real capture: D6 impedance frame with ADCs [552, 490] and 72.35 kg
        val d6 = hex("AC 29 02 00 02 28 01 EA 01 80 69 1A 9E 00 00 00 00 29 D6 18")
        val doneEvents = driver.onNotification(notifyUuid, d6, nowMs = 8_000L)
        val completed = doneEvents.single() as ScaleSessionEvent.Completed
        assertEquals(72.35, completed.reading.weightKg, 0.01)
        assertEquals(552.0, completed.reading.impedanceOhm!!, 0.01)
        assertEquals(490.0, completed.reading.secondaryImpedanceOhm!!, 0.01)

        // Repeated D6 after publish must be deduplicated
        assertTrue(driver.onNotification(notifyUuid, d6, nowMs = 9_500L).isEmpty())
    }

    @Test
    fun `step-off waits for reweigh grace window and standing timeout still emits after 12s`() {
        val driver = AfuA1Driver()
        val notifyUuid = driver.notifyCharacteristicUuids.single()
        val locked = hex("AC 29 80 69 1A 9E 02 00 05 40 00 64 00 00 00 00 00 29 D5 0A")
        val stepOff = hex("AC 29 00 68 00 00 02 00 05 40 00 64 00 00 00 00 00 29 D5 00")

        driver.onNotification(notifyUuid, locked, nowMs = 1_000L)
        // Step-off no longer completes immediately; it emits a step-off live marker and keeps session open.
        val stepOffEvent = driver.onNotification(notifyUuid, stepOff, nowMs = 3_000L).single() as ScaleSessionEvent.MeasuringWeight
        assertEquals(0.0, stepOffEvent.liveWeightKg, 0.01)
        assertTrue(driver.onTimeout(nowMs = 20_000L).isEmpty())
        // Still no weight-only completion 12s after lock while stepped off.
        assertTrue(driver.onTimeout(nowMs = 15_000L).isEmpty())
        // Fallback weight-only completes once the 60s step-off grace window elapses.
        val fallback = driver.onTimeout(nowMs = 63_500L).single() as ScaleSessionEvent.Completed
        assertEquals(72.35, fallback.reading.weightKg, 0.01)
        assertNull(fallback.reading.impedanceOhm)

        // Standing on scale without stepping off: timeout after 12s without D6
        driver.reset()
        driver.onNotification(notifyUuid, locked, nowMs = 10_000L)
        assertTrue(driver.onTimeout(nowMs = 20_000L).isEmpty())
        val timeoutEvent = driver.onTimeout(nowMs = 22_500L).single() as ScaleSessionEvent.Completed
        assertEquals(72.35, timeoutEvent.reading.weightKg, 0.01)
        assertNull(timeoutEvent.reading.impedanceOhm)
    }

    @Test
    fun `reweigh after step-off uses the new body-fat round weight and impedance`() {
        val driver = AfuA1Driver()
        val notifyUuid = driver.notifyCharacteristicUuids.single()
        val lockedClothed = hex("AC 29 80 69 3B 3C 02 00 05 40 00 64 00 00 00 00 00 29 D5 0A") // 80.70 kg = 80700g (0x13B3C)
        val stepOff = hex("AC 29 00 68 00 00 02 00 05 40 00 64 00 00 00 00 00 29 D5 00")
        val lockedUnclothed = hex("AC 29 80 69 37 54 02 00 05 40 00 64 00 00 00 00 00 29 D5 0A") // 79.70 kg = 79700g (0x13754)
        val d6 = hex("AC 29 02 00 02 28 01 EA 01 80 69 1A 9E 00 00 00 00 29 D6 18")

        driver.onNotification(notifyUuid, lockedClothed, nowMs = 1_000L)
        driver.onNotification(notifyUuid, stepOff, nowMs = 3_000L)

        // Late D6 from the aborted first round while still off the scale is ignored.
        assertTrue(driver.onNotification(notifyUuid, d6, nowMs = 4_000L).isEmpty())

        val reweighLock = driver.onNotification(notifyUuid, lockedUnclothed, nowMs = 20_000L)
            .single() as ScaleSessionEvent.MeasuringImpedance
        assertEquals(79.7, reweighLock.lockedWeightKg, 0.01)

        val done = driver.onNotification(notifyUuid, d6, nowMs = 25_000L).single() as ScaleSessionEvent.Completed
        assertEquals(79.7, done.reading.weightKg, 0.01)
        assertEquals(552.0, done.reading.impedanceOhm!!, 0.01)
    }
}
