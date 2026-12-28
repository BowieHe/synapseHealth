package dev.synapsehealth.data.local

import dev.synapsehealth.domain.BodyMeasurement
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.json.JSONArray
import org.json.JSONObject

data class StoredScaleMeasurement(
    val measurement: BodyMeasurement,
    val syncedDestinations: Set<String>,
)

class ScaleMeasurementLedger(
    private val file: File,
    private val retentionDays: Long? = null,
    private val clock: () -> Instant = Instant::now,
) : ScaleMeasurementStore {
    @Synchronized
    override fun list(): List<StoredScaleMeasurement> =
        readRaw().sortedByDescending { it.measurement.measuredAt }

    @Synchronized
    override fun append(entry: StoredScaleMeasurement): List<StoredScaleMeasurement> {
        val cutoff = retentionDays?.let { clock().minus(Duration.ofDays(it)) }
        val updated = (readRaw().filterNot { it.measurement.id == entry.measurement.id } + entry)
            .filter { cutoff == null || !it.measurement.measuredAt.isBefore(cutoff) }
            .sortedByDescending { it.measurement.measuredAt }
        writeAtomic(updated)
        return updated
    }

    @Synchronized
    override fun markSynced(measurementId: String, destinationId: String) {
        val updated = readRaw().map { item ->
            if (item.measurement.id == measurementId) {
                item.copy(syncedDestinations = item.syncedDestinations + destinationId)
            } else {
                item
            }
        }
        writeAtomic(updated)
    }

    @Synchronized
    override fun delete(measurementId: String) {
        val updated = readRaw().filterNot { it.measurement.id == measurementId }
        writeAtomic(updated)
    }

    @Synchronized
    override fun exportJson(): String = toJsonArray(list()).toString(2)

    private fun readRaw(): List<StoredScaleMeasurement> {
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty().trim()
        if (text.isEmpty()) return emptyList()
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val results = mutableListOf<StoredScaleMeasurement>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            fromJsonObject(obj)?.let(results::add)
        }
        return results
    }

    private fun writeAtomic(entries: List<StoredScaleMeasurement>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(toJsonArray(entries).toString(), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText(Charsets.UTF_8), Charsets.UTF_8)
            temp.delete()
        }
    }

    companion object {
        const val DEFAULT_RETENTION_DAYS = 30L
        const val FILE_NAME = "scale_measurements_ledger.json"

        internal fun toJsonArray(entries: List<StoredScaleMeasurement>): JSONArray {
            val array = JSONArray()
            for (entry in entries) {
                array.put(toJsonObject(entry))
            }
            return array
        }

        internal fun toJsonObject(entry: StoredScaleMeasurement): JSONObject {
            val m = entry.measurement
            return JSONObject().apply {
                put("id", m.id)
                put("measuredAt", m.measuredAt.toString())
                put("zoneOffsetSeconds", m.zoneOffset.totalSeconds)
                put("driverId", m.driverId)
                put("deviceName", m.deviceName)
                put("weightKg", m.weightKg)
                m.rawImpedanceOhm?.let { put("rawImpedanceOhm", it) }
                m.secondaryImpedanceOhm?.let { put("secondaryImpedanceOhm", it) }
                m.heartRateBpm?.let { put("heartRateBpm", it) }
                put(
                    "profile",
                    JSONObject().apply {
                        put("heightCm", m.profileSnapshot.heightCm)
                        put("birthYear", m.profileSnapshot.birthYear)
                        put("sex", m.profileSnapshot.sex.name)
                    },
                )
                put("bmi", m.bmi)
                m.bodyFatPercent?.let { put("bodyFatPercent", it) }
                m.bmrKcalPerDay?.let { put("bmrKcalPerDay", it) }
                m.leanBodyMassKg?.let { put("leanBodyMassKg", it) }
                m.bodyWaterMassKg?.let { put("bodyWaterMassKg", it) }
                m.boneMassKg?.let { put("boneMassKg", it) }
                m.visceralFatIndex?.let { put("visceralFatIndex", it) }
                m.proteinPercent?.let { put("proteinPercent", it) }
                m.skeletalMusclePercent?.let { put("skeletalMusclePercent", it) }
                put("syncedDestinations", JSONArray(entry.syncedDestinations.sorted()))
            }
        }

        internal fun fromJsonObject(obj: JSONObject): StoredScaleMeasurement? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val measuredAt = runCatching { Instant.parse(obj.getString("measuredAt")) }.getOrNull() ?: return null
            val zoneOffset = ZoneOffset.ofTotalSeconds(obj.optInt("zoneOffsetSeconds", 0))
            val profileObj = obj.optJSONObject("profile") ?: return null
            val sex = runCatching { BiologicalSex.valueOf(profileObj.getString("sex")) }.getOrNull() ?: return null
            val profile = ScaleUserProfile(
                heightCm = profileObj.getInt("heightCm"),
                birthYear = profileObj.getInt("birthYear"),
                sex = sex,
            )
            val synced = mutableSetOf<String>()
            obj.optJSONArray("syncedDestinations")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(synced::add)
                }
            }
            return StoredScaleMeasurement(
                measurement = BodyMeasurement(
                    id = id,
                    measuredAt = measuredAt,
                    zoneOffset = zoneOffset,
                    driverId = obj.optString("driverId"),
                    deviceName = obj.optString("deviceName"),
                    weightKg = obj.getDouble("weightKg"),
                    rawImpedanceOhm = obj.optionalDouble("rawImpedanceOhm"),
                    secondaryImpedanceOhm = obj.optionalDouble("secondaryImpedanceOhm"),
                    heartRateBpm = obj.optionalInt("heartRateBpm"),
                    profileSnapshot = profile,
                    bmi = obj.getDouble("bmi"),
                    bodyFatPercent = obj.optionalDouble("bodyFatPercent"),
                    bmrKcalPerDay = obj.optionalDouble("bmrKcalPerDay"),
                    leanBodyMassKg = obj.optionalDouble("leanBodyMassKg"),
                    bodyWaterMassKg = obj.optionalDouble("bodyWaterMassKg"),
                    boneMassKg = obj.optionalDouble("boneMassKg"),
                    visceralFatIndex = obj.optionalDouble("visceralFatIndex"),
                    proteinPercent = obj.optionalDouble("proteinPercent"),
                    skeletalMusclePercent = obj.optionalDouble("skeletalMusclePercent"),
                ),
                syncedDestinations = synced,
            )
        }

        private fun JSONObject.optionalDouble(key: String): Double? =
            if (!has(key) || isNull(key)) null else getDouble(key)

        private fun JSONObject.optionalInt(key: String): Int? =
            if (!has(key) || isNull(key)) null else getInt(key)
    }
}
