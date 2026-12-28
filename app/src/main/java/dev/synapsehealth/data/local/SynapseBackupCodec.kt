package dev.synapsehealth.data.local

import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class SynapseBackupBundle(
    val formatVersion: Int = SynapseBackupCodec.CURRENT_FORMAT_VERSION,
    val exportedAt: Instant,
    val scaleProfile: ScaleUserProfile?,
    val rememberedScale: RememberedScaleDevice?,
    val selectedScaleDriverId: String?,
    val scaleMeasurements: List<StoredScaleMeasurement>,
    val syncCursors: List<SyncCursorRecord>,
    val syncedActivityFingerprints: Map<Long, String>,
    val syncRuns: List<SyncRunRecord>,
    val garminDailySummaries: List<GarminDailySummary>,
)

data class BackupRestoreSummary(
    val scaleMeasurements: Int,
    val garminSummaries: Int,
    val syncRuns: Int,
    val profileRestored: Boolean,
)

object SynapseBackupCodec {
    const val CURRENT_FORMAT_VERSION = 1

    fun encode(bundle: SynapseBackupBundle): String {
        val root = JSONObject().apply {
            put("formatVersion", bundle.formatVersion)
            put("exportedAt", bundle.exportedAt.toString())
            bundle.scaleProfile?.let { profile ->
                put(
                    "scaleProfile",
                    JSONObject().apply {
                        put("heightCm", profile.heightCm)
                        put("birthYear", profile.birthYear)
                        put("sex", profile.sex.name)
                    },
                )
            }
            bundle.rememberedScale?.let { scale ->
                put(
                    "rememberedScale",
                    JSONObject().apply {
                        put("macAddress", scale.macAddress)
                        put("name", scale.name)
                        put("driverId", scale.driverId)
                    },
                )
            }
            bundle.selectedScaleDriverId?.takeIf { it.isNotBlank() }?.let {
                put("selectedScaleDriverId", it)
            }
            put("scaleMeasurements", ScaleMeasurementLedger.toJsonArray(bundle.scaleMeasurements))
            put(
                "syncCursors",
                JSONArray().apply {
                    bundle.syncCursors.forEach { cursor ->
                        put(
                            JSONObject().apply {
                                put("stream", cursor.stream.name)
                                cursor.nextDay?.let { put("nextDay", it.toString()) }
                                put("schemaVersion", cursor.schemaVersion)
                            },
                        )
                    }
                },
            )
            put(
                "syncedActivityFingerprints",
                JSONArray().apply {
                    bundle.syncedActivityFingerprints.entries.sortedBy { it.key }.forEach { (id, fp) ->
                        put(
                            JSONObject().apply {
                                put("activityId", id)
                                put("fingerprint", fp)
                            },
                        )
                    }
                },
            )
            put(
                "syncRuns",
                JSONArray().apply {
                    bundle.syncRuns.forEach { run -> put(encodeSyncRun(run)) }
                },
            )
            put(
                "garminDailySummaries",
                JSONArray().apply {
                    bundle.garminDailySummaries.forEach { summary -> put(encodeDailySummary(summary)) }
                },
            )
        }
        return root.toString(2)
    }

    fun decode(rawJson: String): SynapseBackupBundle {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("Backup file is empty")
        return try {
            decodeObject(JSONObject(trimmed))
        } catch (error: JSONException) {
            throw IllegalArgumentException("Backup file contains malformed JSON or invalid field types", error)
        } catch (error: DateTimeException) {
            throw IllegalArgumentException("Backup file contains an invalid date or timestamp", error)
        }
    }

    private fun decodeObject(root: JSONObject): SynapseBackupBundle {
        val formatVersion = root.optInt("formatVersion", -1)
        if (formatVersion !in 1..CURRENT_FORMAT_VERSION) {
            throw IllegalArgumentException("Unsupported backup formatVersion: $formatVersion")
        }
        val exportedAtText = root.optString("exportedAt").trim()
        val exportedAt = runCatching { Instant.parse(exportedAtText) }.getOrNull()
            ?: throw IllegalArgumentException("Backup file is missing a valid exportedAt timestamp")

        val scaleProfile = root.optJSONObject("scaleProfile")?.let { obj ->
            val height = obj.optInt("heightCm", 0)
            val birthYear = obj.optInt("birthYear", 0)
            val sex = runCatching { BiologicalSex.valueOf(obj.optString("sex")) }.getOrNull()
            if (height in 90..240 && birthYear in 1900..2025 && sex != null) {
                ScaleUserProfile(heightCm = height, birthYear = birthYear, sex = sex)
            } else {
                null
            }
        }

        val rememberedScale = root.optJSONObject("rememberedScale")?.let { obj ->
            val mac = obj.optString("macAddress").trim()
            val driverId = obj.optString("driverId").trim()
            if (mac.isNotEmpty() && driverId.isNotEmpty()) {
                RememberedScaleDevice(
                    macAddress = mac,
                    name = obj.optString("name"),
                    driverId = driverId,
                )
            } else {
                null
            }
        }

        val selectedScaleDriverId = root.optString("selectedScaleDriverId").trim().takeIf { it.isNotEmpty() }

        val scaleMeasurements = buildList {
            root.optJSONArray("scaleMeasurements")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val parsed = ScaleMeasurementLedger.fromJsonObject(item)
                        ?: throw IllegalArgumentException("Invalid scale measurement entry at index $i")
                    add(parsed)
                }
            }
        }

        val syncCursors = buildList {
            root.optJSONArray("syncCursors")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val stream = runCatching { SyncStream.valueOf(item.optString("stream")) }.getOrNull() ?: continue
                    val nextDay = item.optString("nextDay").trim()
                        .takeIf { it.isNotEmpty() }
                        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    val schemaVersion = item.optInt("schemaVersion", 1)
                    add(SyncCursorRecord(stream = stream, nextDay = nextDay, schemaVersion = schemaVersion))
                }
            }
        }

        val fingerprints = linkedMapOf<Long, String>()
        root.optJSONArray("syncedActivityFingerprints")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (!item.has("activityId") || item.isNull("activityId")) continue
                val id = item.optLong("activityId", Long.MIN_VALUE)
                val fp = item.optString("fingerprint")
                if (id != Long.MIN_VALUE && fp.isNotEmpty()) {
                    fingerprints[id] = fp
                }
            }
        }

        val syncRuns = buildList {
            root.optJSONArray("syncRuns")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    decodeSyncRun(item)?.let(::add)
                }
            }
        }

        val garminDailySummaries = buildList {
            root.optJSONArray("garminDailySummaries")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    decodeDailySummary(item)?.let(::add)
                }
            }
        }

        return SynapseBackupBundle(
            formatVersion = formatVersion,
            exportedAt = exportedAt,
            scaleProfile = scaleProfile,
            rememberedScale = rememberedScale,
            selectedScaleDriverId = selectedScaleDriverId,
            scaleMeasurements = scaleMeasurements,
            syncCursors = syncCursors,
            syncedActivityFingerprints = fingerprints,
            syncRuns = syncRuns,
            garminDailySummaries = garminDailySummaries,
        )
    }

    fun mergeScaleMeasurement(
        existing: StoredScaleMeasurement?,
        incoming: StoredScaleMeasurement,
    ): StoredScaleMeasurement {
        if (existing == null) return incoming
        return existing.copy(
            syncedDestinations = existing.syncedDestinations + incoming.syncedDestinations,
        )
    }

    fun mergeCursor(
        existing: SyncCursorRecord?,
        incoming: SyncCursorRecord,
    ): SyncCursorRecord {
        if (existing == null) return incoming
        val latestNextDay = when {
            existing.nextDay == null -> incoming.nextDay
            incoming.nextDay == null -> existing.nextDay
            existing.nextDay.isAfter(incoming.nextDay) -> existing.nextDay
            else -> incoming.nextDay
        }
        return SyncCursorRecord(
            stream = incoming.stream,
            nextDay = latestNextDay,
            schemaVersion = maxOf(existing.schemaVersion, incoming.schemaVersion),
        )
    }

    private fun encodeSyncRun(run: SyncRunRecord): JSONObject = JSONObject().apply {
        put("finishedAtEpochMs", run.finishedAtEpochMs)
        put("triggerType", run.triggerType.name)
        put("actualStartDate", run.actualStartDate.toString())
        put("actualEndDate", run.actualEndDate.toString())
        put("stepsDays", run.stepsDays)
        put("activitiesFetched", run.activitiesFetched)
        put("activitiesWritten", run.activitiesWritten)
        put("skippedTypes", JSONArray(run.skippedTypes.sorted()))
        put("sleepSessions", run.sleepSessions)
        put("heartRateDays", run.heartRateDays)
        put("spo2Readings", run.spo2Readings)
        put("weightEntries", run.weightEntries)
        put("restingHrDays", run.restingHrDays)
        put("vo2MaxEntries", run.vo2MaxEntries)
        put("hrvDays", run.hrvDays)
        put("hydrationDays", run.hydrationDays)
        put("scaleRetried", run.scaleRetried)
    }

    private fun decodeSyncRun(obj: JSONObject): SyncRunRecord? {
        if (!obj.has("finishedAtEpochMs") || obj.isNull("finishedAtEpochMs")) return null
        val trigger = runCatching { SyncTrigger.valueOf(obj.optString("triggerType")) }.getOrNull() ?: return null
        val start = runCatching { LocalDate.parse(obj.optString("actualStartDate")) }.getOrNull() ?: return null
        val end = runCatching { LocalDate.parse(obj.optString("actualEndDate")) }.getOrNull() ?: return null
        val skipped = linkedSetOf<String>()
        obj.optJSONArray("skippedTypes")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).takeIf { it.isNotBlank() }?.let(skipped::add)
            }
        }
        return SyncRunRecord(
            finishedAtEpochMs = obj.getLong("finishedAtEpochMs"),
            triggerType = trigger,
            actualStartDate = start,
            actualEndDate = end,
            stepsDays = obj.optInt("stepsDays", 0),
            activitiesFetched = obj.optInt("activitiesFetched", 0),
            activitiesWritten = obj.optInt("activitiesWritten", 0),
            skippedTypes = skipped,
            sleepSessions = obj.optInt("sleepSessions", 0),
            heartRateDays = obj.optInt("heartRateDays", 0),
            spo2Readings = obj.optInt("spo2Readings", 0),
            weightEntries = obj.optInt("weightEntries", 0),
            restingHrDays = obj.optInt("restingHrDays", 0),
            vo2MaxEntries = obj.optInt("vo2MaxEntries", 0),
            hrvDays = obj.optInt("hrvDays", 0),
            hydrationDays = obj.optInt("hydrationDays", 0),
            scaleRetried = obj.optInt("scaleRetried", 0),
        )
    }

    private fun encodeDailySummary(summary: GarminDailySummary): JSONObject = JSONObject().apply {
        put("calendarDate", summary.calendarDate.toString())
        summary.steps?.let { put("steps", it) }
        summary.sleepStartEpochMs?.let { put("sleepStartEpochMs", it) }
        summary.sleepEndEpochMs?.let { put("sleepEndEpochMs", it) }
        summary.sleepDeepSec?.let { put("sleepDeepSec", it) }
        summary.sleepLightSec?.let { put("sleepLightSec", it) }
        summary.sleepRemSec?.let { put("sleepRemSec", it) }
        summary.sleepAwakeSec?.let { put("sleepAwakeSec", it) }
        summary.restingHrBpm?.let { put("restingHrBpm", it) }
        summary.vo2Max?.let { put("vo2Max", it) }
        summary.hrvLastNightAvgMs?.let { put("hrvLastNightAvgMs", it) }
        summary.hydrationMl?.let { put("hydrationMl", it) }
        summary.weightGrams?.let { put("weightGrams", it) }
        summary.bodyFatPercent?.let { put("bodyFatPercent", it) }
        put("updatedAtEpochMs", summary.updatedAtEpochMs)
    }

    private fun decodeDailySummary(obj: JSONObject): GarminDailySummary? {
        val date = runCatching { LocalDate.parse(obj.optString("calendarDate")) }.getOrNull() ?: return null
        return GarminDailySummary(
            calendarDate = date,
            steps = obj.optionalLong("steps"),
            sleepStartEpochMs = obj.optionalLong("sleepStartEpochMs"),
            sleepEndEpochMs = obj.optionalLong("sleepEndEpochMs"),
            sleepDeepSec = obj.optionalInt("sleepDeepSec"),
            sleepLightSec = obj.optionalInt("sleepLightSec"),
            sleepRemSec = obj.optionalInt("sleepRemSec"),
            sleepAwakeSec = obj.optionalInt("sleepAwakeSec"),
            restingHrBpm = obj.optionalLong("restingHrBpm"),
            vo2Max = obj.optionalDouble("vo2Max"),
            hrvLastNightAvgMs = obj.optionalDouble("hrvLastNightAvgMs"),
            hydrationMl = obj.optionalDouble("hydrationMl"),
            weightGrams = obj.optionalDouble("weightGrams"),
            bodyFatPercent = obj.optionalDouble("bodyFatPercent"),
            updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
        )
    }

    private fun JSONObject.optionalLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else getLong(key)

    private fun JSONObject.optionalInt(key: String): Int? =
        if (!has(key) || isNull(key)) null else getInt(key)

    private fun JSONObject.optionalDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else getDouble(key)
}
