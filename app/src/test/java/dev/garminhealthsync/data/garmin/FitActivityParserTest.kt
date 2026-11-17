package dev.garminhealthsync.data.garmin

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
                    positionLat = 476926960 // ~39.96 deg
                    positionLong = 1388101632 // ~116.35 deg
                    altitude = 52.0f
                },
            )
            encoder.write(
                RecordMesg().apply {
                    timestamp = DateTime(Date.from(t2))
                    heartRate = 156
                    positionLat = 476928000
                    positionLong = 1388102000
                    altitude = 53.0f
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
            assertEquals(2, detail.routeLocations.size)
            assertEquals(39.96, detail.routeLocations[0].latitude, 0.05)
            assertEquals(116.35, detail.routeLocations[0].longitude, 0.05)
        } finally {
            tempFile.delete()
        }
    }
}
