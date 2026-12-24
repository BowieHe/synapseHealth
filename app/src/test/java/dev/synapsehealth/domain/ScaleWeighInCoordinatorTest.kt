package dev.synapsehealth.domain

import dev.synapsehealth.data.local.ScaleMeasurementLedger
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleReading
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleWeighInCoordinatorTest {
    private val profile = ScaleUserProfile(heightCm = 168, birthYear = 1997, sex = BiologicalSex.MALE)
    private val zone = ZoneId.of("Asia/Shanghai")

    private class FakeDestination(var shouldFail: Boolean = false) : BodyMeasurementDestination {
        override val id: String = "health_connect"
        val written = mutableListOf<BodyMeasurement>()
        override suspend fun write(measurements: List<BodyMeasurement>, version: Long) {
            if (shouldFail) error("HC unavailable")
            written.addAll(measurements)
        }
    }

    @Test
    fun `persists lossless measurement to 30-day ledger and marks destination synced on success`() = runBlocking {
        val dir = Files.createTempDirectory("weigh-in-test").toFile()
        try {
            val now = Instant.parse("2026-03-09T01:00:00Z")
            val ledger = ScaleMeasurementLedger(dir.resolve("ledger.json"), clock = { now })
            val dest = FakeDestination()
            val coordinator = ScaleWeighInCoordinator(ledger = ledger, destination = dest)

            val result = coordinator.recordAndSync(
                reading = ScaleReading(weightKg = 71.3, impedanceOhm = 444.0),
                profile = profile,
                driverId = "afu.wl-tz-a1",
                deviceName = "AFU-WL-TZ-A1",
                version = 1L,
                now = now,
                zone = zone,
            )

            assertTrue(result.synced)
            assertEquals(1, dest.written.size)
            assertEquals(444.0, dest.written[0].rawImpedanceOhm!!, 0.01)
            assertTrue(dest.written[0].bodyFatPercent!! in 20.0..24.0)
            assertEquals(setOf("health_connect"), ledger.list().single().syncedDestinations)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `retains unsynced measurement when destination fails and retries idempotently later`() = runBlocking {
        val dir = Files.createTempDirectory("weigh-in-retry").toFile()
        try {
            val now = Instant.parse("2026-03-09T01:00:00Z")
            val ledger = ScaleMeasurementLedger(dir.resolve("ledger.json"), clock = { now })
            val dest = FakeDestination(shouldFail = true)
            val coordinator = ScaleWeighInCoordinator(ledger = ledger, destination = dest)

            val first = coordinator.recordAndSync(
                reading = ScaleReading(weightKg = 70.0, impedanceOhm = null),
                profile = profile,
                driverId = "xiaomi.mi-scale",
                deviceName = "MI_SCALE",
                version = 1L,
                now = now,
                zone = zone,
            )

            assertTrue(!first.synced)
            assertNull(first.stored.measurement.bodyFatPercent)
            assertEquals(emptySet<String>(), ledger.list().single().syncedDestinations)

            dest.shouldFail = false
            val retriedCount = coordinator.retryUnsynced(version = 2L)
            assertEquals(1, retriedCount)
            assertEquals(1, dest.written.size)
            assertEquals(setOf("health_connect"), ledger.list().single().syncedDestinations)

            // Calling retry again does nothing once synced
            assertEquals(0, coordinator.retryUnsynced(version = 3L))
        } finally {
            dir.deleteRecursively()
        }
    }
}
