package dev.synapsehealth.scale.drivers

import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleDriverRegistry
import dev.synapsehealth.scale.api.ScaleScanPacket
import dev.synapsehealth.scale.api.ScaleSessionEvent
import dev.synapsehealth.scale.api.ScaleUserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AfuB1DriverTest {
    private val profile = ScaleUserProfile(heightCm = 170, birthYear = 1996, sex = BiologicalSex.FEMALE)

    private fun buildFrame(cmd: Int, wireType: Int, body: ByteArray): ByteArray {
        val raw = ByteArray(20)
        raw[0] = 0xAF.toByte()
        raw[1] = 0x45.toByte()
        raw[2] = cmd.toByte()
        body.copyInto(raw, 3)
        raw[18] = wireType.toByte()
        var sum = 0
        for (i in 2..18) sum += raw[i].toInt() and 0xFF
        raw[19] = (sum and 0x1F).toByte()
        return raw
    }

    private fun convertIntEndian(v: Int): Int =
        ((v and 0xFF) shl 24) or ((v and 0xFF00) shl 8) or
            ((v ushr 8) and 0xFF00) or ((v ushr 24) and 0xFF)

    private fun liveWeightFrame(weightGrams: Int, locked: Boolean): ByteArray {
        val flags = (weightGrams and 0x3FFFF) or (if (locked) Int.MIN_VALUE else 0)
        val swapped = convertIntEndian(flags)
        val raw = ByteArray(20)
        raw[0] = 0xAF.toByte()
        raw[1] = 0x45.toByte()
        raw[2] = ((swapped ushr 24) and 0xFF).toByte()
        raw[3] = ((swapped ushr 16) and 0xFF).toByte()
        raw[4] = ((swapped ushr 8) and 0xFF).toByte()
        raw[5] = (swapped and 0xFF).toByte()
        raw[6] = 0x02
        raw[18] = 0x51
        var sum = 0
        for (i in 2..18) sum += raw[i].toInt() and 0xFF
        raw[19] = (sum and 0x1F).toByte()
        return raw
    }

    private fun storedRecordFrame(epochSec: Long, weightGrams: Int, resistanceOhm: Int): ByteArray {
        val body = ByteArray(15)
        body[0] = (epochSec and 0xFF).toByte()
        body[1] = ((epochSec ushr 8) and 0xFF).toByte()
        body[2] = ((epochSec ushr 16) and 0xFF).toByte()
        body[3] = ((epochSec ushr 24) and 0xFF).toByte()
        val swapped = convertIntEndian((weightGrams and 0x3FFFF) or Int.MIN_VALUE)
        body[4] = ((swapped ushr 24) and 0xFF).toByte()
        body[5] = ((swapped ushr 16) and 0xFF).toByte()
        body[6] = ((swapped ushr 8) and 0xFF).toByte()
        body[7] = (swapped and 0xFF).toByte()
        body[10] = (resistanceOhm and 0xFF).toByte()
        body[11] = ((resistanceOhm ushr 8) and 0xFF).toByte()
        return buildFrame(cmd = 0x04, wireType = 0x54, body = body)
    }

    @Test
    fun `matches AFU-BH-TZ-B1 with FC50 service UUID and rejects A1`() {
        val driver = AfuB1Driver()
        assertTrue(
            driver.matches(
                ScaleScanPacket(
                    "AFU-BH-TZ-B1",
                    "11:22:33:44:55:66",
                    serviceUuids = setOf(ScaleDriverRegistry.uuid16(0xFC50)),
                ),
            ),
        )
        assertFalse(driver.matches(ScaleScanPacket("AFU-WL-TZ-A1", "D0:5C:00:12:15:05")))
    }

    @Test
    fun `ignores old idle history and emits fresh live weigh-in with impedance`() {
        val driver = AfuB1Driver()
        val initCmds = driver.buildInitCommands(profile, ageYears = 30, nowEpochSeconds = 1_770_000_000L, utcOffsetQuarterHours = 32)
        assertEquals(3, initCmds.size) // time-sync + 2x sync-request (no history dump to protect shared scale)

        val notifyUuid = driver.serviceUuid
        // Old stored record before live weigh started should be ignored
        val oldHistory = storedRecordFrame(epochSec = 1_760_000_000L, weightGrams = 55_000, resistanceOhm = 500)
        assertTrue(driver.onNotification(notifyUuid, oldHistory, nowMs = 1_770_000_000_000L).isEmpty())

        // Live swinging weight -> MeasuringWeight + sends INITIAL profile command
        val liveEvents = driver.onNotification(notifyUuid, liveWeightFrame(60_500, locked = false), nowMs = 1_770_000_001_000L)
        assertTrue(liveEvents.any { it is ScaleSessionEvent.MeasuringWeight && it.liveWeightKg == 60.5 })
        assertTrue(liveEvents.any { it is ScaleSessionEvent.WriteCommands })

        // Live locked weight -> MeasuringImpedance + ACK
        val lockEvents = driver.onNotification(notifyUuid, liveWeightFrame(60_500, locked = true), nowMs = 1_770_000_003_000L)
        assertTrue(lockEvents.any { it is ScaleSessionEvent.MeasuringImpedance && it.lockedWeightKg == 60.5 })

        // Fresh committed 0x54 record -> Completed with weight + resistance
        val fresh = storedRecordFrame(epochSec = 1_770_000_005L, weightGrams = 60_500, resistanceOhm = 480)
        val doneEvents = driver.onNotification(notifyUuid, fresh, nowMs = 1_770_000_006_000L)
        val completed = doneEvents.filterIsInstance<ScaleSessionEvent.Completed>().single()
        assertEquals(60.5, completed.reading.weightKg, 0.01)
        assertEquals(480.0, completed.reading.impedanceOhm!!, 0.01)
    }

    @Test
    fun `second lock after step-off replaces the earlier locked weight`() {
        val driver = AfuB1Driver()
        val notifyUuid = driver.serviceUuid
        driver.buildInitCommands(profile, ageYears = 30, nowEpochSeconds = 1_770_000_000L, utcOffsetQuarterHours = 32)

        // First clothed lock at 80.7 kg
        driver.onNotification(notifyUuid, liveWeightFrame(80_700, locked = true), nowMs = 1_770_000_001_000L)

        // Re-weigh: locks at 79.7 kg before body fat completes
        val relock = driver.onNotification(notifyUuid, liveWeightFrame(79_700, locked = true), nowMs = 1_770_000_010_000L)
        assertTrue(relock.any { it is ScaleSessionEvent.MeasuringImpedance && it.lockedWeightKg == 79.7 })

        val fresh = storedRecordFrame(epochSec = 1_770_000_012L, weightGrams = 79_700, resistanceOhm = 495)
        val done = driver.onNotification(notifyUuid, fresh, nowMs = 1_770_000_012_000L)
            .filterIsInstance<ScaleSessionEvent.Completed>()
            .single()
        assertEquals(79.7, done.reading.weightKg, 0.01)
        assertEquals(495.0, done.reading.impedanceOhm!!, 0.01)
    }
}
