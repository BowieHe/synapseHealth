package dev.synapsehealth.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class SynapseHealthDatabase private constructor(
    context: Context,
) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE app_meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE scale_measurements (
                id TEXT PRIMARY KEY,
                measured_at_epoch_ms INTEGER NOT NULL,
                zone_offset_seconds INTEGER NOT NULL,
                driver_id TEXT NOT NULL,
                device_name TEXT NOT NULL,
                weight_kg REAL NOT NULL,
                raw_impedance_ohm REAL,
                secondary_impedance_ohm REAL,
                heart_rate_bpm INTEGER,
                profile_height_cm INTEGER NOT NULL,
                profile_birth_year INTEGER NOT NULL,
                profile_sex TEXT NOT NULL,
                bmi REAL NOT NULL,
                body_fat_percent REAL,
                bmr_kcal_per_day REAL,
                lean_body_mass_kg REAL,
                body_water_mass_kg REAL,
                bone_mass_kg REAL,
                visceral_fat_index REAL,
                protein_percent REAL,
                skeletal_muscle_percent REAL,
                synced_destinations TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX idx_scale_measurements_measured_at
            ON scale_measurements (measured_at_epoch_ms DESC)
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE sync_cursors (
                stream TEXT PRIMARY KEY,
                next_day TEXT,
                schema_version INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE synced_activity_fingerprints (
                activity_id INTEGER PRIMARY KEY,
                fingerprint TEXT NOT NULL,
                updated_at_epoch_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE sync_runs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                finished_at_epoch_ms INTEGER NOT NULL,
                trigger_type TEXT NOT NULL,
                actual_start_date TEXT NOT NULL,
                actual_end_date TEXT NOT NULL,
                steps_days INTEGER NOT NULL,
                activities_fetched INTEGER NOT NULL,
                activities_written INTEGER NOT NULL,
                skipped_types TEXT NOT NULL,
                sleep_sessions INTEGER NOT NULL,
                heart_rate_days INTEGER NOT NULL,
                spo2_readings INTEGER NOT NULL,
                weight_entries INTEGER NOT NULL,
                resting_hr_days INTEGER NOT NULL,
                vo2_max_entries INTEGER NOT NULL,
                hrv_days INTEGER NOT NULL,
                hydration_days INTEGER NOT NULL,
                scale_retried INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX idx_sync_runs_finished_at
            ON sync_runs (finished_at_epoch_ms DESC)
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE garmin_daily_summaries (
                calendar_date TEXT PRIMARY KEY,
                steps INTEGER,
                sleep_start_epoch_ms INTEGER,
                sleep_end_epoch_ms INTEGER,
                sleep_deep_sec INTEGER,
                sleep_light_sec INTEGER,
                sleep_rem_sec INTEGER,
                sleep_awake_sec INTEGER,
                resting_hr_bpm INTEGER,
                vo2_max REAL,
                hrv_last_night_avg_ms REAL,
                hydration_ml REAL,
                weight_grams REAL,
                body_fat_percent REAL,
                updated_at_epoch_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    companion object {
        const val DB_NAME = "synapse_health.db"
        const val DB_VERSION = 1

        @Volatile
        private var instance: SynapseHealthDatabase? = null

        fun getInstance(context: Context): SynapseHealthDatabase =
            instance ?: synchronized(this) {
                instance ?: SynapseHealthDatabase(context.applicationContext).also { instance = it }
            }
    }
}
