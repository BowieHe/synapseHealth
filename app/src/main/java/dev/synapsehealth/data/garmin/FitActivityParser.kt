package dev.synapsehealth.data.garmin

import com.garmin.fit.Decode
import com.garmin.fit.MesgBroadcaster
import com.garmin.fit.RecordMesgListener
import dev.synapsehealth.data.healthconnect.GarminActivityDetail
import dev.synapsehealth.data.healthconnect.GarminCadenceSample
import dev.synapsehealth.data.healthconnect.GarminHeartRateSample
import dev.synapsehealth.data.healthconnect.GarminLocationSample
import dev.synapsehealth.data.healthconnect.GarminPowerSample
import dev.synapsehealth.data.healthconnect.GarminSpeedSample
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

object FitActivityParser {
    private const val SEMICIRCLES_TO_DEGREES = 180.0 / 2147483648.0

    fun parse(rawBytes: ByteArray): GarminActivityDetail {
        if (rawBytes.isEmpty()) return GarminActivityDetail()
        val fitBytes = extractFitBytes(rawBytes) ?: return GarminActivityDetail()
        val heartRates = mutableListOf<GarminHeartRateSample>()
        val speeds = mutableListOf<GarminSpeedSample>()
        val powers = mutableListOf<GarminPowerSample>()
        val cadences = mutableListOf<GarminCadenceSample>()
        val locations = mutableListOf<GarminLocationSample>()
        var previousAltitude: Double? = null
        var elevationGainMeters = 0.0

        val decode = Decode()
        val broadcaster = MesgBroadcaster(decode)
        broadcaster.addListener(RecordMesgListener { mesg ->
            val time = mesg.timestamp?.date?.toInstant() ?: return@RecordMesgListener
            mesg.heartRate?.toLong()?.takeIf { it in 1L..300L }?.let { bpm ->
                heartRates.add(GarminHeartRateSample(time = time, bpm = bpm))
            }
            (mesg.enhancedSpeed ?: mesg.speed)?.toDouble()
                ?.takeIf { it.isFinite() && it in 0.0..100.0 }
                ?.let { mps ->
                    speeds.add(GarminSpeedSample(time = time, metersPerSecond = mps))
                }
            mesg.power?.toDouble()
                ?.takeIf { it.isFinite() && it in 0.0..10_000.0 }
                ?.let { watts ->
                    powers.add(GarminPowerSample(time = time, watts = watts))
                }
            mesg.cadence?.toDouble()?.let { baseCadence ->
                val fractional = mesg.fractionalCadence?.toDouble()?.takeIf { it.isFinite() && it in 0.0..1.0 } ?: 0.0
                val rpm = baseCadence + fractional
                if (rpm.isFinite() && rpm in 1.0..300.0) {
                    cadences.add(GarminCadenceSample(time = time, ratePerMinute = rpm))
                }
            }
            val altitude = (mesg.enhancedAltitude ?: mesg.altitude)?.toDouble()?.takeIf { it.isFinite() }
            if (altitude != null) {
                previousAltitude?.let { prev ->
                    val delta = altitude - prev
                    if (delta > 0.0 && delta < 500.0) elevationGainMeters += delta
                }
                previousAltitude = altitude
            }
            val lat = mesg.positionLat
            val lon = mesg.positionLong
            if (lat != null && lon != null) {
                val latDeg = lat * SEMICIRCLES_TO_DEGREES
                val lonDeg = lon * SEMICIRCLES_TO_DEGREES
                if (latDeg in -90.0..90.0 && lonDeg in -180.0..180.0) {
                    locations.add(
                        GarminLocationSample(
                            time = time,
                            latitude = latDeg,
                            longitude = lonDeg,
                            altitudeMeters = altitude,
                        ),
                    )
                }
            }
        })

        ByteArrayInputStream(fitBytes).use { input ->
            if (!decode.read(input, broadcaster, broadcaster)) {
                return GarminActivityDetail()
            }
        }
        return GarminActivityDetail(
            heartRateSamples = heartRates,
            speedSamples = speeds,
            powerSamples = powers,
            cadenceSamples = cadences,
            routeLocations = locations,
            elevationGainMeters = elevationGainMeters.takeIf { it > 0.0 },
        )
    }

    private fun extractFitBytes(rawBytes: ByteArray): ByteArray? {
        if (rawBytes.size >= 2 && rawBytes[0] == 'P'.code.toByte() && rawBytes[1] == 'K'.code.toByte()) {
            ZipInputStream(ByteArrayInputStream(rawBytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && (entry.name.endsWith(".fit", ignoreCase = true) || !entry.name.contains('.'))) {
                        return readAll(zip)
                    }
                    entry = zip.nextEntry
                }
            }
            return null
        }
        return rawBytes
    }

    private fun readAll(input: InputStream): ByteArray = input.readBytes()
}
