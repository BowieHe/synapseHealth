package dev.synapsehealth.domain

interface BodyMeasurementDestination {
    val id: String
    suspend fun write(measurements: List<BodyMeasurement>, version: Long)
}
