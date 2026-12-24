package dev.synapsehealth.data.garmin

import com.garmin.fit.DateTime
import com.garmin.fit.FileEncoder
import com.garmin.fit.Fit
import com.garmin.fit.RecordMesg
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.Instant
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class FitActivityParserTest {
    @Test
    fun `extracts heart rate and gps route from zipped fit file`() {
        val tempFile = Files.createTempFile("activity", ".fit").toFile()
        try {
            val encoder = FileEncoder(tempFile, Fit.ProtocolVersion.V2_0)
            val t1 = Instant.parse("2026-03-08T02:00:10Z")
            val t2 = Instant.parse("2026-03-08T02:00:20Z")
            encoder.write(
                RecordMesg().apply {
                    timestamp = DateTime(Date.from(t1))
                    heartRate = 148
                    enhancedSpeed = 3.2f
                    power = 240
                    positionLat = 476926960 // ~39.96 deg
                    positionLong = 1388101632 // ~116.35 deg
                    altitude = 52.0f
                    cadence = 86
                },
            )
            encoder.write(
                RecordMesg().apply {
                    timestamp = DateTime(Date.from(t2))
                    heartRate = 156
                    speed = 3.5f
                    power = 265
                    positionLat = 476928000
                    positionLong = 1388102000
                    altitude = 55.5f
                    cadence = 90
                },
            )
            encoder.close()

            val fitBytes = tempFile.readBytes()
            val zipped = ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("42_ACTIVITY.fit"))
                    zos.write(fitBytes)
                    zos.closeEntry()
                }
                baos.toByteArray()
            }

            val detail = FitActivityParser.parse(zipped)
            assertEquals(2, detail.heartRateSamples.size)
            assertEquals(148L, detail.heartRateSamples[0].bpm)
            assertEquals(156L, detail.heartRateSamples[1].bpm)
            assertEquals(2, detail.speedSamples.size)
            assertEquals(3.2, detail.speedSamples[0].metersPerSecond, 0.01)
            assertEquals(3.5, detail.speedSamples[1].metersPerSecond, 0.01)
            assertEquals(2, detail.powerSamples.size)
            assertEquals(240.0, detail.powerSamples[0].watts, 0.01)
            assertEquals(265.0, detail.powerSamples[1].watts, 0.01)
            assertEquals(2, detail.routeLocations.size)
            assertEquals(39.96, detail.routeLocations[0].latitude, 0.05)
            assertEquals(116.35, detail.routeLocations[0].longitude, 0.05)
            assertEquals(2, detail.cadenceSamples.size)
            assertEquals(86.0, detail.cadenceSamples[0].ratePerMinute, 0.01)
            assertEquals(90.0, detail.cadenceSamples[1].ratePerMinute, 0.01)
            assertEquals(3.5, detail.elevationGainMeters!!, 0.1)
        } finally {
            tempFile.delete()
        }
    }
}
