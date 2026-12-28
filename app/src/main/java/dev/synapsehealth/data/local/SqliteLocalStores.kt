package dev.synapsehealth.data.local

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import dev.synapsehealth.domain.ActivitySyncProgress
import dev.synapsehealth.domain.BodyMeasurement
import dev.synapsehealth.domain.StepsSyncProgress
import dev.synapsehealth.domain.WellnessSyncProgress
import dev.synapsehealth.scale.api.BiologicalSex
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class SqliteScaleMeasurementStore(
    private val db: SynapseHealthDatabase,
    private val legacyJsonFile: File? = null,
) : ScaleMeasurementStore {

    init {
        migrateLegacyJsonIfNeeded()
    }

    @Synchronized
    override fun list(): List<StoredScaleMeasurement> {
        val results = mutableListOf<StoredScaleMeasurement>()
        db.readableDatabase.rawQuery(
            "SELECT * FROM scale_measurements ORDER BY measured_at_epoch_ms DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.toStoredScaleMeasurement()?.let(results::add)
            }
        }
        return results
    }

    @Synchronized
    override fun append(entry: StoredScaleMeasurement): List<StoredScaleMeasurement> {
        db.writableDatabase.insertWithOnConflict(
            "scale_measurements",
            null,
            entry.toContentValues(),
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        return list()
    }

    @Synchronized
    override fun markSynced(measurementId: String, destinationId: String) {
        val existing = findById(db.writableDatabase, measurementId) ?: return
        val updated = existing.syncedDestinations + destinationId
        val values = ContentValues().apply {
            put("synced_destinations", updated.sorted().joinToString(","))
        }
        db.writableDatabase.update(
            "scale_measurements",
            values,
            "id = ?",
            arrayOf(measurementId),
        )
    }

    @Synchronized
    override fun delete(measurementId: String) {
        db.writableDatabase.delete("scale_measurements", "id = ?", arrayOf(measurementId))
    }

    @Synchronized
    override fun exportJson(): String = ScaleMeasurementLedger.toJsonArray(list()).toString(2)

    @Synchronized
    fun upsertMerged(entries: List<StoredScaleMeasurement>): Int {
        if (entries.isEmpty()) return 0
        val writable = db.writableDatabase
        writable.beginTransaction()
        try {
            for (incoming in entries) {
                val existing = findById(writable, incoming.measurement.id)
                val merged = SynapseBackupCodec.mergeScaleMeasurement(existing, incoming)
                writable.insertWithOnConflict(
                    "scale_measurements",
                    null,
                    merged.toContentValues(),
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
        return entries.size
    }

    private fun migrateLegacyJsonIfNeeded() {
        val file = legacyJsonFile ?: return
        val writable = db.writableDatabase
        if (readMeta(writable, META_MIGRATED_SCALE_JSON) == "1") return
        val legacyEntries = if (file.exists()) {
            ScaleMeasurementLedger(file = file, retentionDays = null).list()
        } else {
            emptyList()
        }
        writable.beginTransaction()
        try {
            if (readMeta(writable, META_MIGRATED_SCALE_JSON) != "1") {
                for (entry in legacyEntries) {
                    writable.insertWithOnConflict(
                        "scale_measurements",
                        null,
                        entry.toContentValues(),
                        SQLiteDatabase.CONFLICT_IGNORE,
                    )
                }
                writeMeta(writable, META_MIGRATED_SCALE_JSON, "1")
            }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
    }

    private fun findById(database: SQLiteDatabase, id: String): StoredScaleMeasurement? =
        database.rawQuery("SELECT * FROM scale_measurements WHERE id = ?", arrayOf(id)).use { cursor ->
            if (cursor.moveToFirst()) cursor.toStoredScaleMeasurement() else null
        }

    private fun StoredScaleMeasurement.toContentValues(): ContentValues = ContentValues().apply {
        val m = measurement
        put("id", m.id)
        put("measured_at_epoch_ms", m.measuredAt.toEpochMilli())
        put("zone_offset_seconds", m.zoneOffset.totalSeconds)
        put("driver_id", m.driverId)
        put("device_name", m.deviceName)
        put("weight_kg", m.weightKg)
        putNullableDouble("raw_impedance_ohm", m.rawImpedanceOhm)
        putNullableDouble("secondary_impedance_ohm", m.secondaryImpedanceOhm)
        putNullableInt("heart_rate_bpm", m.heartRateBpm)
        put("profile_height_cm", m.profileSnapshot.heightCm)
        put("profile_birth_year", m.profileSnapshot.birthYear)
        put("profile_sex", m.profileSnapshot.sex.name)
        put("bmi", m.bmi)
        putNullableDouble("body_fat_percent", m.bodyFatPercent)
        putNullableDouble("bmr_kcal_per_day", m.bmrKcalPerDay)
        putNullableDouble("lean_body_mass_kg", m.leanBodyMassKg)
        putNullableDouble("body_water_mass_kg", m.bodyWaterMassKg)
        putNullableDouble("bone_mass_kg", m.boneMassKg)
        putNullableDouble("visceral_fat_index", m.visceralFatIndex)
        putNullableDouble("protein_percent", m.proteinPercent)
        putNullableDouble("skeletal_muscle_percent", m.skeletalMusclePercent)
        put("synced_destinations", syncedDestinations.sorted().joinToString(","))
    }

    private fun Cursor.toStoredScaleMeasurement(): StoredScaleMeasurement? {
        val id = getString(getColumnIndexOrThrow("id"))
        val sex = runCatching { BiologicalSex.valueOf(getString(getColumnIndexOrThrow("profile_sex"))) }.getOrNull()
            ?: return null
        val syncedRaw = getString(getColumnIndexOrThrow("synced_destinations")).orEmpty()
        val synced = syncedRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return StoredScaleMeasurement(
            measurement = BodyMeasurement(
                id = id,
                measuredAt = Instant.ofEpochMilli(getLong(getColumnIndexOrThrow("measured_at_epoch_ms"))),
                zoneOffset = ZoneOffset.ofTotalSeconds(getInt(getColumnIndexOrThrow("zone_offset_seconds"))),
                driverId = getString(getColumnIndexOrThrow("driver_id")),
                deviceName = getString(getColumnIndexOrThrow("device_name")),
                weightKg = getDouble(getColumnIndexOrThrow("weight_kg")),
                rawImpedanceOhm = optionalDouble("raw_impedance_ohm"),
                secondaryImpedanceOhm = optionalDouble("secondary_impedance_ohm"),
                heartRateBpm = optionalInt("heart_rate_bpm"),
                profileSnapshot = ScaleUserProfile(
                    heightCm = getInt(getColumnIndexOrThrow("profile_height_cm")),
                    birthYear = getInt(getColumnIndexOrThrow("profile_birth_year")),
                    sex = sex,
                ),
                bmi = getDouble(getColumnIndexOrThrow("bmi")),
                bodyFatPercent = optionalDouble("body_fat_percent"),
                bmrKcalPerDay = optionalDouble("bmr_kcal_per_day"),
                leanBodyMassKg = optionalDouble("lean_body_mass_kg"),
                bodyWaterMassKg = optionalDouble("body_water_mass_kg"),
                boneMassKg = optionalDouble("bone_mass_kg"),
                visceralFatIndex = optionalDouble("visceral_fat_index"),
                proteinPercent = optionalDouble("protein_percent"),
                skeletalMusclePercent = optionalDouble("skeletal_muscle_percent"),
            ),
            syncedDestinations = synced,
        )
    }

    companion object {
        private const val META_MIGRATED_SCALE_JSON = "migrated_legacy_scale_json"
    }
}

class SqliteSyncStateStore(
    private val db: SynapseHealthDatabase,
    context: Context,
) : SyncStateStore {

    private val appContext = context.applicationContext

    init {
        migrateLegacyPrefsIfNeeded()
    }

    @Synchronized
    override fun readCursor(stream: SyncStream): SyncCursorRecord? =
        db.readableDatabase.rawQuery(
            "SELECT stream, next_day, schema_version FROM sync_cursors WHERE stream = ?",
            arrayOf(stream.name),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val nextDay = cursor.optionalString("next_day")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            SyncCursorRecord(
                stream = stream,
                nextDay = nextDay,
                schemaVersion = cursor.getInt(cursor.getColumnIndexOrThrow("schema_version")),
            )
        }

    @Synchronized
    override fun saveCursor(cursor: SyncCursorRecord) {
        val values = ContentValues().apply {
            put("stream", cursor.stream.name)
            if (cursor.nextDay == null) putNull("next_day") else put("next_day", cursor.nextDay.toString())
            put("schema_version", cursor.schemaVersion)
        }
        db.writableDatabase.insertWithOnConflict("sync_cursors", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    override fun listCursors(): List<SyncCursorRecord> {
        val results = mutableListOf<SyncCursorRecord>()
        db.readableDatabase.rawQuery("SELECT stream, next_day, schema_version FROM sync_cursors", null).use { cursor ->
            while (cursor.moveToNext()) {
                val stream = runCatching {
                    SyncStream.valueOf(cursor.getString(cursor.getColumnIndexOrThrow("stream")))
                }.getOrNull() ?: continue
                val nextDay = cursor.optionalString("next_day")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                results.add(
                    SyncCursorRecord(
                        stream = stream,
                        nextDay = nextDay,
                        schemaVersion = cursor.getInt(cursor.getColumnIndexOrThrow("schema_version")),
                    ),
                )
            }
        }
        return results
    }

    @Synchronized
    override fun reserveVersion(): Long {
        val writable = db.writableDatabase
        val current = readMeta(writable, META_HC_VERSION)?.toLongOrNull() ?: 0L
        val next = maxOf(System.currentTimeMillis(), current + 1L)
        writeMeta(writable, META_HC_VERSION, next.toString())
        return next
    }

    @Synchronized
    override fun readLastSuccess(): Long =
        readMeta(db.readableDatabase, META_LAST_SUCCESS_MS)?.toLongOrNull() ?: 0L

    @Synchronized
    override fun markSuccess(epochMs: Long) {
        writeMeta(db.writableDatabase, META_LAST_SUCCESS_MS, epochMs.toString())
    }

    @Synchronized
    override fun readSyncedFingerprints(): Map<Long, String> {
        val map = linkedMapOf<Long, String>()
        db.readableDatabase.rawQuery(
            "SELECT activity_id, fingerprint FROM synced_activity_fingerprints",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                map[cursor.getLong(0)] = cursor.getString(1)
            }
        }
        return map
    }

    @Synchronized
    override fun saveSyncedFingerprints(fingerprints: Map<Long, String>) {
        if (fingerprints.isEmpty()) return
        val writable = db.writableDatabase
        val now = System.currentTimeMillis()
        writable.beginTransaction()
        try {
            for ((activityId, fp) in fingerprints) {
                val values = ContentValues().apply {
                    put("activity_id", activityId)
                    put("fingerprint", fp)
                    put("updated_at_epoch_ms", now)
                }
                writable.insertWithOnConflict(
                    "synced_activity_fingerprints",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
    }

    @Synchronized
    override fun saveSyncRun(run: SyncRunRecord) {
        db.writableDatabase.insert("sync_runs", null, run.toContentValues())
    }

    @Synchronized
    override fun readLatestSyncRun(): SyncRunRecord? = listSyncRuns(limit = 1).firstOrNull()

    @Synchronized
    override fun listSyncRuns(limit: Int): List<SyncRunRecord> {
        val results = mutableListOf<SyncRunRecord>()
        db.readableDatabase.rawQuery(
            "SELECT * FROM sync_runs ORDER BY finished_at_epoch_ms DESC, id DESC LIMIT ?",
            arrayOf(limit.coerceAtLeast(1).toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                cursor.toSyncRunRecord()?.let(results::add)
            }
        }
        return results
    }

    @Synchronized
    override fun readBackfillDays(): Int =
        readMeta(db.readableDatabase, META_BACKFILL_DAYS)?.toIntOrNull()?.coerceIn(1, MAX_SYNC_DAYS.toInt()) ?: 7

    @Synchronized
    override fun saveBackfillDays(days: Int) {
        val clamped = days.coerceIn(1, MAX_SYNC_DAYS.toInt())
        writeMeta(db.writableDatabase, META_BACKFILL_DAYS, clamped.toString())
    }

    fun stepsProgress(): StepsSyncProgress = object : StepsSyncProgress {
        override fun readNextDay(): LocalDate? = readCursor(SyncStream.STEPS)?.nextDay
        override fun saveNextDay(day: LocalDate) {
            saveCursor(SyncCursorRecord(SyncStream.STEPS, day, STEPS_SCHEMA_VERSION))
        }

        override fun reserveVersion(): Long = this@SqliteSyncStateStore.reserveVersion()
    }

    fun activityProgress(): ActivitySyncProgress = object : ActivitySyncProgress {
        override fun readNextDay(): LocalDate? {
            val cursor = readCursor(SyncStream.ACTIVITY) ?: return null
            return if (cursor.schemaVersion < ACTIVITY_SCHEMA_VERSION) null else cursor.nextDay
        }

        override fun saveNextDay(day: LocalDate) {
            saveCursor(SyncCursorRecord(SyncStream.ACTIVITY, day, ACTIVITY_SCHEMA_VERSION))
        }

        override fun reserveVersion(): Long = this@SqliteSyncStateStore.reserveVersion()

        override fun readSyncedFingerprints(): Map<Long, String> {
            val cursor = readCursor(SyncStream.ACTIVITY)
            if (cursor != null && cursor.schemaVersion < ACTIVITY_SCHEMA_VERSION) return emptyMap()
            return this@SqliteSyncStateStore.readSyncedFingerprints()
        }

        override fun saveSyncedFingerprints(fingerprints: Map<Long, String>) {
            this@SqliteSyncStateStore.saveSyncedFingerprints(fingerprints)
        }
    }

    fun wellnessProgress(): WellnessSyncProgress = object : WellnessSyncProgress {
        override fun readNextDay(): LocalDate? {
            val cursor = readCursor(SyncStream.WELLNESS) ?: return null
            return if (cursor.schemaVersion < WELLNESS_SCHEMA_VERSION) null else cursor.nextDay
        }

        override fun saveNextDay(day: LocalDate) {
            saveCursor(SyncCursorRecord(SyncStream.WELLNESS, day, WELLNESS_SCHEMA_VERSION))
        }

        override fun reserveVersion(): Long = this@SqliteSyncStateStore.reserveVersion()
    }

    @Synchronized
    fun mergeFromBackup(
        cursors: List<SyncCursorRecord>,
        fingerprints: Map<Long, String>,
        runs: List<SyncRunRecord>,
    ): Int {
        val writable = db.writableDatabase
        var insertedRuns = 0
        writable.beginTransaction()
        try {
            for (incoming in cursors) {
                val existing = readCursor(incoming.stream)
                val merged = SynapseBackupCodec.mergeCursor(existing, incoming)
                saveCursor(merged)
            }
            if (fingerprints.isNotEmpty()) {
                val now = System.currentTimeMillis()
                for ((activityId, fp) in fingerprints) {
                    val values = ContentValues().apply {
                        put("activity_id", activityId)
                        put("fingerprint", fp)
                        put("updated_at_epoch_ms", now)
                    }
                    writable.insertWithOnConflict(
                        "synced_activity_fingerprints",
                        null,
                        values,
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
            }
            val existingKeys = hashSetOf<Pair<Long, String>>()
            writable.rawQuery("SELECT finished_at_epoch_ms, trigger_type FROM sync_runs", null).use { c ->
                while (c.moveToNext()) {
                    existingKeys.add(c.getLong(0) to c.getString(1))
                }
            }
            var latestRunMs = readMeta(writable, META_LAST_SUCCESS_MS)?.toLongOrNull() ?: 0L
            for (run in runs) {
                val key = run.finishedAtEpochMs to run.triggerType.name
                if (existingKeys.add(key)) {
                    writable.insert("sync_runs", null, run.toContentValues())
                    insertedRuns++
                }
                if (run.finishedAtEpochMs > latestRunMs) {
                    latestRunMs = run.finishedAtEpochMs
                }
            }
            if (latestRunMs > 0L) {
                writeMeta(writable, META_LAST_SUCCESS_MS, latestRunMs.toString())
            }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
        return insertedRuns
    }

    private fun migrateLegacyPrefsIfNeeded() {
        val writable = db.writableDatabase
        if (readMeta(writable, META_MIGRATED_SYNC_PREFS) == "1") return

        val stepsPrefs = appContext.getSharedPreferences("steps_sync", Context.MODE_PRIVATE)
        val activityPrefs = appContext.getSharedPreferences("activity_sync", Context.MODE_PRIVATE)
        val wellnessPrefs = appContext.getSharedPreferences("wellness_sync", Context.MODE_PRIVATE)

        writable.beginTransaction()
        try {
            if (readMeta(writable, META_MIGRATED_SYNC_PREFS) != "1") {
                stepsPrefs.getString("next_day", null)?.let { raw ->
                    runCatching { LocalDate.parse(raw) }.getOrNull()?.let { day ->
                        saveCursor(SyncCursorRecord(SyncStream.STEPS, day, STEPS_SCHEMA_VERSION))
                    }
                }
                activityPrefs.getString("next_day", null)?.let { raw ->
                    runCatching { LocalDate.parse(raw) }.getOrNull()?.let { day ->
                        val ver = activityPrefs.getInt("schema_version", 1)
                        saveCursor(SyncCursorRecord(SyncStream.ACTIVITY, day, ver))
                    }
                }
                wellnessPrefs.getString("next_day", null)?.let { raw ->
                    runCatching { LocalDate.parse(raw) }.getOrNull()?.let { day ->
                        val ver = wellnessPrefs.getInt("schema_version", 1)
                        saveCursor(SyncCursorRecord(SyncStream.WELLNESS, day, ver))
                    }
                }
                val maxVersion = maxOf(
                    stepsPrefs.getLong("version", 0L),
                    activityPrefs.getLong("version", 0L),
                    wellnessPrefs.getLong("version", 0L),
                )
                if (maxVersion > 0L) {
                    writeMeta(writable, META_HC_VERSION, maxVersion.toString())
                }
                val lastSuccess = stepsPrefs.getLong("last_success", 0L)
                if (lastSuccess > 0L) {
                    writeMeta(writable, META_LAST_SUCCESS_MS, lastSuccess.toString())
                }
                if (activityPrefs.getInt("schema_version", 1) >= ACTIVITY_SCHEMA_VERSION) {
                    val rawFingerprints = activityPrefs.getString("synced_fingerprints", null).orEmpty()
                    val now = System.currentTimeMillis()
                    rawFingerprints.lineSequence()
                        .filter { it.isNotBlank() }
                        .forEach { line ->
                            val parts = line.split('\t', limit = 2)
                            val id = parts.getOrNull(0)?.toLongOrNull()
                            val fp = parts.getOrNull(1)
                            if (id != null && fp != null) {
                                val values = ContentValues().apply {
                                    put("activity_id", id)
                                    put("fingerprint", fp)
                                    put("updated_at_epoch_ms", now)
                                }
                                writable.insertWithOnConflict(
                                    "synced_activity_fingerprints",
                                    null,
                                    values,
                                    SQLiteDatabase.CONFLICT_IGNORE,
                                )
                            }
                        }
                }
                writeMeta(writable, META_MIGRATED_SYNC_PREFS, "1")
            }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
    }

    private fun SyncRunRecord.toContentValues(): ContentValues = ContentValues().apply {
        put("finished_at_epoch_ms", finishedAtEpochMs)
        put("trigger_type", triggerType.name)
        put("actual_start_date", actualStartDate.toString())
        put("actual_end_date", actualEndDate.toString())
        put("steps_days", stepsDays)
        put("activities_fetched", activitiesFetched)
        put("activities_written", activitiesWritten)
        put("skipped_types", skippedTypes.sorted().joinToString(","))
        put("sleep_sessions", sleepSessions)
        put("heart_rate_days", heartRateDays)
        put("spo2_readings", spo2Readings)
        put("weight_entries", weightEntries)
        put("resting_hr_days", restingHrDays)
        put("vo2_max_entries", vo2MaxEntries)
        put("hrv_days", hrvDays)
        put("hydration_days", hydrationDays)
        put("scale_retried", scaleRetried)
    }

    private fun Cursor.toSyncRunRecord(): SyncRunRecord? {
        val trigger = runCatching { SyncTrigger.valueOf(getString(getColumnIndexOrThrow("trigger_type"))) }.getOrNull()
            ?: return null
        val start = runCatching { LocalDate.parse(getString(getColumnIndexOrThrow("actual_start_date"))) }.getOrNull()
            ?: return null
        val end = runCatching { LocalDate.parse(getString(getColumnIndexOrThrow("actual_end_date"))) }.getOrNull()
            ?: return null
        val skipped = getString(getColumnIndexOrThrow("skipped_types"))
            .orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        return SyncRunRecord(
            finishedAtEpochMs = getLong(getColumnIndexOrThrow("finished_at_epoch_ms")),
            triggerType = trigger,
            actualStartDate = start,
            actualEndDate = end,
            stepsDays = getInt(getColumnIndexOrThrow("steps_days")),
            activitiesFetched = getInt(getColumnIndexOrThrow("activities_fetched")),
            activitiesWritten = getInt(getColumnIndexOrThrow("activities_written")),
            skippedTypes = skipped,
            sleepSessions = getInt(getColumnIndexOrThrow("sleep_sessions")),
            heartRateDays = getInt(getColumnIndexOrThrow("heart_rate_days")),
            spo2Readings = getInt(getColumnIndexOrThrow("spo2_readings")),
            weightEntries = getInt(getColumnIndexOrThrow("weight_entries")),
            restingHrDays = getInt(getColumnIndexOrThrow("resting_hr_days")),
            vo2MaxEntries = getInt(getColumnIndexOrThrow("vo2_max_entries")),
            hrvDays = getInt(getColumnIndexOrThrow("hrv_days")),
            hydrationDays = getInt(getColumnIndexOrThrow("hydration_days")),
            scaleRetried = getInt(getColumnIndexOrThrow("scale_retried")),
        )
    }

    companion object {
        private const val META_MIGRATED_SYNC_PREFS = "migrated_legacy_sync_prefs"
        private const val META_HC_VERSION = "hc_version"
        private const val META_LAST_SUCCESS_MS = "last_success_epoch_ms"
        private const val META_BACKFILL_DAYS = "backfill_days"
        private const val STEPS_SCHEMA_VERSION = 1
        private const val ACTIVITY_SCHEMA_VERSION = 2
        private const val WELLNESS_SCHEMA_VERSION = 2
    }
}

class SqliteGarminSummaryStore(
    private val db: SynapseHealthDatabase,
) : GarminSummaryStore {

    @Synchronized
    override fun upsert(summary: GarminDailySummary) {
        val writable = db.writableDatabase
        writable.execSQL(
            """
            INSERT INTO garmin_daily_summaries (
                calendar_date, steps, sleep_start_epoch_ms, sleep_end_epoch_ms,
                sleep_deep_sec, sleep_light_sec, sleep_rem_sec, sleep_awake_sec,
                resting_hr_bpm, vo2_max, hrv_last_night_avg_ms, hydration_ml,
                weight_grams, body_fat_percent, updated_at_epoch_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(calendar_date) DO UPDATE SET
                steps = COALESCE(excluded.steps, garmin_daily_summaries.steps),
                sleep_start_epoch_ms = COALESCE(excluded.sleep_start_epoch_ms, garmin_daily_summaries.sleep_start_epoch_ms),
                sleep_end_epoch_ms = COALESCE(excluded.sleep_end_epoch_ms, garmin_daily_summaries.sleep_end_epoch_ms),
                sleep_deep_sec = COALESCE(excluded.sleep_deep_sec, garmin_daily_summaries.sleep_deep_sec),
                sleep_light_sec = COALESCE(excluded.sleep_light_sec, garmin_daily_summaries.sleep_light_sec),
                sleep_rem_sec = COALESCE(excluded.sleep_rem_sec, garmin_daily_summaries.sleep_rem_sec),
                sleep_awake_sec = COALESCE(excluded.sleep_awake_sec, garmin_daily_summaries.sleep_awake_sec),
                resting_hr_bpm = COALESCE(excluded.resting_hr_bpm, garmin_daily_summaries.resting_hr_bpm),
                vo2_max = COALESCE(excluded.vo2_max, garmin_daily_summaries.vo2_max),
                hrv_last_night_avg_ms = COALESCE(excluded.hrv_last_night_avg_ms, garmin_daily_summaries.hrv_last_night_avg_ms),
                hydration_ml = COALESCE(excluded.hydration_ml, garmin_daily_summaries.hydration_ml),
                weight_grams = COALESCE(excluded.weight_grams, garmin_daily_summaries.weight_grams),
                body_fat_percent = COALESCE(excluded.body_fat_percent, garmin_daily_summaries.body_fat_percent),
                updated_at_epoch_ms = MAX(excluded.updated_at_epoch_ms, garmin_daily_summaries.updated_at_epoch_ms)
            """.trimIndent(),
            arrayOf<Any?>(
                summary.calendarDate.toString(),
                summary.steps,
                summary.sleepStartEpochMs,
                summary.sleepEndEpochMs,
                summary.sleepDeepSec,
                summary.sleepLightSec,
                summary.sleepRemSec,
                summary.sleepAwakeSec,
                summary.restingHrBpm,
                summary.vo2Max,
                summary.hrvLastNightAvgMs,
                summary.hydrationMl,
                summary.weightGrams,
                summary.bodyFatPercent,
                summary.updatedAtEpochMs,
            ),
        )
    }

    @Synchronized
    override fun mergeFromBackup(summaries: List<GarminDailySummary>): Int {
        if (summaries.isEmpty()) return 0
        val writable = db.writableDatabase
        writable.beginTransaction()
        try {
            val sql =
                """
                INSERT INTO garmin_daily_summaries (
                    calendar_date, steps, sleep_start_epoch_ms, sleep_end_epoch_ms,
                    sleep_deep_sec, sleep_light_sec, sleep_rem_sec, sleep_awake_sec,
                    resting_hr_bpm, vo2_max, hrv_last_night_avg_ms, hydration_ml,
                    weight_grams, body_fat_percent, updated_at_epoch_ms
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(calendar_date) DO UPDATE SET
                    steps = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.steps, garmin_daily_summaries.steps) ELSE COALESCE(garmin_daily_summaries.steps, excluded.steps) END,
                    sleep_start_epoch_ms = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.sleep_start_epoch_ms, garmin_daily_summaries.sleep_start_epoch_ms) ELSE COALESCE(garmin_daily_summaries.sleep_start_epoch_ms, excluded.sleep_start_epoch_ms) END,
                    sleep_end_epoch_ms = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.sleep_end_epoch_ms, garmin_daily_summaries.sleep_end_epoch_ms) ELSE COALESCE(garmin_daily_summaries.sleep_end_epoch_ms, excluded.sleep_end_epoch_ms) END,
                    sleep_deep_sec = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.sleep_deep_sec, garmin_daily_summaries.sleep_deep_sec) ELSE COALESCE(garmin_daily_summaries.sleep_deep_sec, excluded.sleep_deep_sec) END,
                    sleep_light_sec = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.sleep_light_sec, garmin_daily_summaries.sleep_light_sec) ELSE COALESCE(garmin_daily_summaries.sleep_light_sec, excluded.sleep_light_sec) END,
                    sleep_rem_sec = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.sleep_rem_sec, garmin_daily_summaries.sleep_rem_sec) ELSE COALESCE(garmin_daily_summaries.sleep_rem_sec, excluded.sleep_rem_sec) END,
                    sleep_awake_sec = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.sleep_awake_sec, garmin_daily_summaries.sleep_awake_sec) ELSE COALESCE(garmin_daily_summaries.sleep_awake_sec, excluded.sleep_awake_sec) END,
                    resting_hr_bpm = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.resting_hr_bpm, garmin_daily_summaries.resting_hr_bpm) ELSE COALESCE(garmin_daily_summaries.resting_hr_bpm, excluded.resting_hr_bpm) END,
                    vo2_max = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.vo2_max, garmin_daily_summaries.vo2_max) ELSE COALESCE(garmin_daily_summaries.vo2_max, excluded.vo2_max) END,
                    hrv_last_night_avg_ms = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.hrv_last_night_avg_ms, garmin_daily_summaries.hrv_last_night_avg_ms) ELSE COALESCE(garmin_daily_summaries.hrv_last_night_avg_ms, excluded.hrv_last_night_avg_ms) END,
                    hydration_ml = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.hydration_ml, garmin_daily_summaries.hydration_ml) ELSE COALESCE(garmin_daily_summaries.hydration_ml, excluded.hydration_ml) END,
                    weight_grams = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.weight_grams, garmin_daily_summaries.weight_grams) ELSE COALESCE(garmin_daily_summaries.weight_grams, excluded.weight_grams) END,
                    body_fat_percent = CASE WHEN excluded.updated_at_epoch_ms >= garmin_daily_summaries.updated_at_epoch_ms THEN COALESCE(excluded.body_fat_percent, garmin_daily_summaries.body_fat_percent) ELSE COALESCE(garmin_daily_summaries.body_fat_percent, excluded.body_fat_percent) END,
                    updated_at_epoch_ms = MAX(excluded.updated_at_epoch_ms, garmin_daily_summaries.updated_at_epoch_ms)
                """.trimIndent()
            for (summary in summaries) {
                writable.execSQL(
                    sql,
                    arrayOf<Any?>(
                        summary.calendarDate.toString(),
                        summary.steps,
                        summary.sleepStartEpochMs,
                        summary.sleepEndEpochMs,
                        summary.sleepDeepSec,
                        summary.sleepLightSec,
                        summary.sleepRemSec,
                        summary.sleepAwakeSec,
                        summary.restingHrBpm,
                        summary.vo2Max,
                        summary.hrvLastNightAvgMs,
                        summary.hydrationMl,
                        summary.weightGrams,
                        summary.bodyFatPercent,
                        summary.updatedAtEpochMs,
                    ),
                )
            }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
        return summaries.size
    }

    @Synchronized
    override fun listAll(): List<GarminDailySummary> {
        val results = mutableListOf<GarminDailySummary>()
        db.readableDatabase.rawQuery(
            "SELECT * FROM garmin_daily_summaries ORDER BY calendar_date DESC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val date = runCatching {
                    LocalDate.parse(cursor.getString(cursor.getColumnIndexOrThrow("calendar_date")))
                }.getOrNull() ?: continue
                results.add(
                    GarminDailySummary(
                        calendarDate = date,
                        steps = cursor.optionalLong("steps"),
                        sleepStartEpochMs = cursor.optionalLong("sleep_start_epoch_ms"),
                        sleepEndEpochMs = cursor.optionalLong("sleep_end_epoch_ms"),
                        sleepDeepSec = cursor.optionalInt("sleep_deep_sec"),
                        sleepLightSec = cursor.optionalInt("sleep_light_sec"),
                        sleepRemSec = cursor.optionalInt("sleep_rem_sec"),
                        sleepAwakeSec = cursor.optionalInt("sleep_awake_sec"),
                        restingHrBpm = cursor.optionalLong("resting_hr_bpm"),
                        vo2Max = cursor.optionalDouble("vo2_max"),
                        hrvLastNightAvgMs = cursor.optionalDouble("hrv_last_night_avg_ms"),
                        hydrationMl = cursor.optionalDouble("hydration_ml"),
                        weightGrams = cursor.optionalDouble("weight_grams"),
                        bodyFatPercent = cursor.optionalDouble("body_fat_percent"),
                        updatedAtEpochMs = cursor.getLong(cursor.getColumnIndexOrThrow("updated_at_epoch_ms")),
                    ),
                )
            }
        }
        return results
    }
}

private fun readMeta(db: SQLiteDatabase, key: String): String? =
    db.rawQuery("SELECT value FROM app_meta WHERE key = ?", arrayOf(key)).use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }

private fun writeMeta(db: SQLiteDatabase, key: String, value: String) {
    val values = ContentValues().apply {
        put("key", key)
        put("value", value)
    }
    db.insertWithOnConflict("app_meta", null, values, SQLiteDatabase.CONFLICT_REPLACE)
}

private fun ContentValues.putNullableDouble(key: String, value: Double?) {
    if (value == null) putNull(key) else put(key, value)
}

private fun ContentValues.putNullableInt(key: String, value: Int?) {
    if (value == null) putNull(key) else put(key, value)
}

private fun Cursor.optionalString(column: String): String? {
    val idx = getColumnIndexOrThrow(column)
    return if (isNull(idx)) null else getString(idx)
}

private fun Cursor.optionalLong(column: String): Long? {
    val idx = getColumnIndexOrThrow(column)
    return if (isNull(idx)) null else getLong(idx)
}

private fun Cursor.optionalInt(column: String): Int? {
    val idx = getColumnIndexOrThrow(column)
    return if (isNull(idx)) null else getInt(idx)
}

private fun Cursor.optionalDouble(column: String): Double? {
    val idx = getColumnIndexOrThrow(column)
    return if (isNull(idx)) null else getDouble(idx)
}
