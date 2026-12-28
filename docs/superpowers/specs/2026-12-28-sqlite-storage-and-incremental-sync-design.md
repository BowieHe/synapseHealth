# SQLite Local Storage, Backup/Restore, and Incremental Sync Design

**Date:** 2026-12-28  
**Project:** SynapseHealth (`dev.synapsehealth`)  
**Status:** Draft (Pending User Approval)

---

## 1. Intent & Why

Two real-world pain points drove this work:

1. **Data loss across code/APK updates & 30-day retention cap:**  
   Today, Bluetooth scale measurements live in a 30-day rolling JSON file (`filesDir/scale_measurements_ledger.json`) and sync watermarks/state live in scattered `SharedPreferences` files (`steps_sync`, `activity_sync`, `wellness_sync`). Whenever an update requires uninstall/reinstall (e.g., switching between local debug signing and CI/release signing, or `dev.synapsehealth.debug` vs `dev.synapsehealth`), Android wipes `/data/data/<packageName>/` and all history/state is lost. In addition, total storage for structured daily health and scale records is under ~1 MB/year, so discarding data older than 30 days is unnecessary.
2. **Misleading 30-day sync display & date-range lock-in:**  
   Although `StepsSyncCoordinator`, `ActivitySyncCoordinator`, and `WellnessSyncCoordinator` already advance `next_day` cursors internally, `StepsSyncRunner` logs the outer 30-day window (`start..end`) in `LatestSyncRecord`, making every daily sync appear to re-sync 30 days. Worse, selecting a preset ("7 / 15 / 30 天") in Settings saves a static `range_end = today` into `ActivitySyncState`, which freezes future daily scheduled syncs to that historical date instead of rolling forward to today. Daily sync timestamps also need to clearly show exact `HH:mm` along with the actual incremental range synced.

---

## 2. Goals, Non-Goals, and Anti-Goals

### Goals
- Replace scattered JSON/SharedPreferences health history and sync state with a single Android-native SQLite database (`synapse_health.db`) using `SQLiteOpenHelper` (zero new runtime dependencies).
- Retain Bluetooth scale measurements permanently (remove the 30-day auto-prune cap) with lossless fields and automatic one-time migration from legacy `scale_measurements_ledger.json`.
- Store lightweight Garmin daily summaries (steps, sleep duration + stage totals, resting HR, VO2Max, HRV, hydration, weight/body composition summary) in SQLite so >30 days of daily history is preserved locally (< 0.5 MB/year).
- Store incremental sync cursors, synced activity fingerprints, and a persistent log of sync runs (`sync_runs`) with exact `epochMillis` (`HH:mm`), trigger type (`auto` vs `manual`), **actual incremental date range fetched**, and per-metric counts.
- Fix date-range handling so normal manual & scheduled syncs always run incrementally up to `today` (30-day backfill only on first run when cursor is empty, or via an explicit one-shot backfill action in Settings that never freezes `range_end`).
- Update home & sync-detail UI to display the **actual incremental date range** and exact **`HH:mm`** sync timestamp.
- Automatically flush unsynced local scale measurements to Health Connect during `StepsSyncRunner.sync()` so weight/body composition records reach Health Connect (and Samsung Health) reliably.
- Add Settings **Export Backup / Restore Backup** (via Android SAF `CreateDocument` / `OpenDocument`) producing a portable JSON backup file in user-chosen storage (e.g., `Documents`), protecting against uninstalls, signing switches, or device migrations.

### Non-Goals
- Do **not** store high-frequency time-series samples (per-2-minute HR samples, hourly SpO2 points, FIT GPS tracks) in SQLite; those remain in Health Connect / Samsung Health to keep local storage < 1 MB/year.
- Do **not** add a new analytics/charting screen for Garmin history in this change (keep existing Home/Settings/Scale screens and 7-day scale trend intact; DB schema simply preserves the data cleanly).
- Do **not** attempt Samsung Health Data SDK direct writes (requires commercial partnership approval) or background workarounds for Samsung Health's foreground Health Connect pull.

### Anti-Goals
- Never drop or overwrite existing user data during first-run migration from JSON / SharedPreferences to SQLite.
- Never export sensitive secrets (`PersonalApiKeyStore` Garmin API Key or Xiaomi S400 Bind Key) into plaintext backup files.
- Never keep dual competing sources of truth after migration: once migrated, SQLite is the single authoritative store for scale measurements, sync cursors, activity fingerprints, sync runs, and Garmin daily summaries.

---

## 3. Approaches Considered

| Approach | Summary | Trade-offs | Decision |
|---|---|---|---|
| **A. Android Native `SQLiteOpenHelper` + SAF Backup/Restore** | Use built-in `android.database.sqlite.SQLiteOpenHelper` with 5 clean tables, one-time migration from legacy JSON/SharedPreferences, and SAF JSON backup export/import. | Zero new Gradle plugins or runtime dependencies; no APK size bloat; fast builds; transactional & indexed. Requires modest hand-written SQL (~200 lines). | **Selected** |
| **B. Jetpack Room + KSP + SAF Backup/Restore** | Same schema managed by Room `@Entity`/`@Dao` with KSP compiler plugin. | Compile-time SQL checks & Flow queries, but adds KSP + ~0.5–1 MB runtime deps and slower builds for a small 5-table schema. | Rejected |
| **C. Keep JSON Files + Remove 30-Day Cap + SAF Backup** | Keep `scale_measurements_ledger.json` without pruning and add another JSON file for sync logs. | Smallest diff, but whole-file rewrites are less crash-safe, slower as history grows, and awkward for structured Garmin daily summaries. | Rejected |

---

## 4. Technical Design

### 4.1 Database Schema (`synapse_health.db`, Version 1)

Single SQLite database managed by `SynapseHealthDatabase(context: Context)` (`SQLiteOpenHelper`, WAL mode enabled, foreign keys enabled):

1. **`app_meta`**
   - `key TEXT PRIMARY KEY`, `value TEXT NOT NULL`
   - Stores one-time migration flags (e.g., `migrated_legacy_scale_json = "1"`, `migrated_legacy_sync_prefs = "1"`), monotonic `hc_version` counter, and `last_success_epoch_ms`.
2. **`scale_measurements`**
   - `id TEXT PRIMARY KEY`
   - `measured_at_epoch_ms INTEGER NOT NULL` (indexed DESC)
   - `zone_offset_seconds INTEGER NOT NULL`
   - `driver_id TEXT NOT NULL`, `device_name TEXT NOT NULL`
   - `weight_kg REAL NOT NULL`
   - `raw_impedance_ohm REAL`, `secondary_impedance_ohm REAL`, `heart_rate_bpm INTEGER`
   - `profile_height_cm INTEGER NOT NULL`, `profile_birth_year INTEGER NOT NULL`, `profile_sex TEXT NOT NULL`
   - `bmi REAL NOT NULL`, `body_fat_percent REAL`, `bmr_kcal_per_day REAL`, `lean_body_mass_kg REAL`, `body_water_mass_kg REAL`, `bone_mass_kg REAL`, `visceral_fat_index REAL`, `protein_percent REAL`, `skeletal_muscle_percent REAL`
   - `synced_destinations TEXT NOT NULL` (comma-separated sorted destination IDs, e.g. `"health_connect"` or `""`)
   - **No automatic 30-day pruning.**
3. **`sync_cursors`**
   - `stream TEXT PRIMARY KEY` (`"steps"`, `"activity"`, `"wellness"`)
   - `next_day TEXT` (`YYYY-MM-DD`, nullable)
   - `schema_version INTEGER NOT NULL`
4. **`synced_activity_fingerprints`**
   - `activity_id INTEGER PRIMARY KEY`
   - `fingerprint TEXT NOT NULL`
   - `updated_at_epoch_ms INTEGER NOT NULL`
   - Replaces the 200-entry tab-delimited string in `SharedPreferences` without arbitrary truncation (a year of workouts is < 1,000 rows).
5. **`sync_runs`**
   - `id INTEGER PRIMARY KEY AUTOINCREMENT`
   - `finished_at_epoch_ms INTEGER NOT NULL` (indexed DESC)
   - `trigger_type TEXT NOT NULL` (`"manual"` | `"auto"` | `"backfill"`)
   - `actual_start_date TEXT NOT NULL`, `actual_end_date TEXT NOT NULL` (`YYYY-MM-DD`)
   - `steps_days INTEGER NOT NULL`
   - `activities_fetched INTEGER NOT NULL`, `activities_written INTEGER NOT NULL`, `skipped_types TEXT NOT NULL`
   - `sleep_sessions INTEGER NOT NULL`, `heart_rate_days INTEGER NOT NULL`, `spo2_readings INTEGER NOT NULL`, `weight_entries INTEGER NOT NULL`
   - `resting_hr_days INTEGER NOT NULL`, `vo2_max_entries INTEGER NOT NULL`, `hrv_days INTEGER NOT NULL`, `hydration_days INTEGER NOT NULL`
   - `scale_retried INTEGER NOT NULL DEFAULT 0`
6. **`garmin_daily_summaries`**
   - `calendar_date TEXT PRIMARY KEY` (`YYYY-MM-DD`)
   - `steps INTEGER`
   - `sleep_start_epoch_ms INTEGER`, `sleep_end_epoch_ms INTEGER`
   - `sleep_deep_sec INTEGER`, `sleep_light_sec INTEGER`, `sleep_rem_sec INTEGER`, `sleep_awake_sec INTEGER`
   - `resting_hr_bpm INTEGER`
   - `vo2_max REAL`
   - `hrv_last_night_avg_ms REAL`
   - `hydration_ml REAL`
   - `weight_grams REAL`, `body_fat_percent REAL`
   - `updated_at_epoch_ms INTEGER NOT NULL`
   - Upserted per `calendar_date` using `COALESCE(excluded.col, garmin_daily_summaries.col)` so partial updates (e.g., steps synced before sleep arrives) never wipe previously captured metrics for that date.

### 4.2 Authoritative Storage & One-Time Migration
- Define clean interfaces in `dev.synapsehealth.data.local` (`ScaleMeasurementStore`, `SyncStateStore`, `GarminSummaryStore`) so domain coordinators (`ScaleWeighInCoordinator`, `StepsSyncCoordinator`, `ActivitySyncCoordinator`, `WellnessSyncCoordinator`, `StepsSyncRunner`) depend on interfaces rather than Android `SQLiteDatabase` directly.
- On first database access (inside a single SQLite transaction guarded by `app_meta` flags):
  - Import any records from legacy `filesDir/scale_measurements_ledger.json` into `scale_measurements` (`INSERT OR IGNORE`), then set `migrated_legacy_scale_json = "1"`. (Leave the legacy file untouched as a passive safety fallback until user uninstalls; never re-import once flag is set so user deletions stick.)
  - Import existing `next_day`, `schema_version`, `version`, `last_success`, and `synced_fingerprints` from `SharedPreferences` (`steps_sync`, `activity_sync`, `wellness_sync`) into `sync_cursors`, `app_meta`, and `synced_activity_fingerprints`, then set `migrated_legacy_sync_prefs = "1"`.
- `PersonalApiKeyStore` (AndroidKeyStore-encrypted API key), `AppLanguageStore`, `ScaleProfileStore` (user height/birthYear/sex, remembered device, S400 bind key), and `StepsSyncScheduler` prefs remain lightweight config stores (no migration risk; scale profile & remembered device are included in backup export/import).

### 4.3 Incremental Sync & Date Range Semantics (Bug Fix)
- **Daily Auto Sync (`StepsSyncWorker`) & Normal Manual Sync (Home pull / watch click):**
  - Always set `end = LocalDate.now(zone)` and `outerStart = end.minusDays(MAX_SYNC_DAYS)` (`30` days).
  - Never read a frozen `savedEnd` from SharedPreferences.
  - Each coordinator calculates its **actual incremental range**:
    - `StepsSyncCoordinator`: `actualStart = (cursor ?: outerStart).coerceAtLeast(outerStart).coerceAtMost(end.minusDays(2).coerceAtLeast(outerStart))` → returns `actualStart..end` in `StepsSyncSummary`.
    - `ActivitySyncCoordinator`: `actualStart = (cursor ?: outerStart).coerceAtLeast(outerStart).coerceAtMost(end.minusDays(1).coerceAtLeast(outerStart))` → returns `actualStart..end` in `ActivitySyncSummary`.
    - `WellnessSyncCoordinator`: `actualStart = (cursor ?: outerStart).coerceAtLeast(outerStart).coerceAtMost(end.minusDays(1).coerceAtLeast(outerStart))` → returns `actualStart..end` in `WellnessSyncSummary`.
  - Overall `actualStart` recorded in `sync_runs` is `min(activityActualStart, wellnessActualStart)` (or `stepsActualStart` if narrower/broader — specifically report the wellness/activity incremental range, e.g., `2026-12-27 至 2026-12-28` on normal daily runs, and `2026-11-28 至 2026-12-28` on first initialization).
- **Explicit Backfill in Settings ("手动回补最近 7 / 15 / 30 天"):**
  - Settings dropdown selects the one-shot backfill span (`7`, `15`, or `30` days, default `7` or user's last choice as an integer `backfill_days`, **not** static start/end dates).
  - Tapping the sync icon in Settings triggers `StepsSyncRunner.sync(trigger = SyncTrigger.BACKFILL, backfillDays = selectedDays)`: temporarily ignores cursors **and** `synced_activity_fingerprints` *(builder call: keeps normal daily sync fast via fingerprint dedupe while guaranteeing an explicit user-triggered backfill genuinely re-writes workouts into Health Connect via idempotent `clientRecordId` upserts)* for `[today - (days - 1) .. today]`, and updates cursors to `today + 1` on completion.
  - Subsequent daily scheduled syncs automatically resume normal incremental syncing ending on whatever `today` is.
- **Scale Unsynced Retry During Main Sync:**
  - At the end of `StepsSyncRunner.sync()`, if Health Connect body composition write permissions are granted, automatically invoke `ScaleWeighInCoordinator(ledger = scaleStore, destination = HealthConnectBodyMeasurementDestination(client)).retryUnsynced(version)` and record `scaleRetried` in `sync_runs`.

### 4.4 UI Updates (Timestamp `HH:mm` + Actual Range + Backup Controls)
- **Home Screen (`HomeScreen.kt` / `SyncScreen.kt`)**:
  - Top headline already shows `今日已同步 · HH:mm` (or `上次同步 MM-dd HH:mm · 建议手动同步`).
  - Bottom "最近同步" bar title includes date + exact hour and minute: e.g. `最近同步 · 12-28 10:00` (today or past date, always showing `HH:mm`).
  - Expanded detail first line shows **actual incremental range + sync time**, e.g.:  
    `同步区间：2026-12-27 至 2026-12-28 · 10:00（增量）` or `2026-11-28 至 2026-12-28 · 10:00（回补）`
  - Show scale retried count if `scaleRetried > 0`.
- **Scale History Screen (`ScaleWeighInScreen.kt` / `SyncScreen.kt`)**:
  - *(Builder call)* Wire Home's `"体脂秤历史 / 手动补录"` button (`HomeScreen.kt:822`) to `ScreenRoute.Scale` (`ScaleWeighInContent`) so permanent SQLite scale history is actually reachable and viewable, while keeping missing-profile tap (`HomeScreen.kt:684`) routed to `ScreenRoute.ScaleDevice` (`ScaleDeviceSettingsContent`).
  - Update title strings from "最近 30 天称重" to "历史称重记录" (reflecting permanent SQLite storage) across all 4 locales (`values`, `values-zh`, `values-zh-rTW`, `values-ja`), and update its standalone JSON share filename from `synapsehealth-scale-30d.json` to `synapsehealth-scale-history.json` (exporting the full SQLite scale list).
- **Settings Screen (`SettingsScreen.kt`)**:
  - Add a **「本地数据备份」** section with two rows using native Material3 `ListItem` + icons:
    1. **导出备份** → launches `ActivityResultContracts.CreateDocument("application/json")` with default filename `synapsehealth-backup-YYYYMMDD.json`.
    2. **恢复备份** → launches `ActivityResultContracts.OpenDocument()` (`arrayOf("application/json", "*/*")`), parses and merges records into SQLite + restores scale profile/device config (never touching Garmin API key), then refreshes UI state and shows a concise summary (e.g., restored N scale records, M daily summaries).

### 4.5 Backup JSON Format (`SynapseBackupCodec`)
Pure Kotlin codec (fully unit-tested on JVM with `org.json`) using versioned schema:
```json
{
  "formatVersion": 1,
  "exportedAt": "2026-12-28T02:00:00Z",
  "scaleProfile": { "heightCm": 175, "birthYear": 1995, "sex": "MALE" },
  "rememberedScale": { "macAddress": "...", "name": "...", "driverId": "..." },
  "selectedScaleDriverId": "...",
  "scaleMeasurements": [ ... ],
  "syncCursors": [ ... ],
  "syncedActivityFingerprints": [ ... ],
  "syncRuns": [ ... ],
  "garminDailySummaries": [ ... ]
}
```
- **Conflict resolution on restore:** Merge/upsert by primary key (`scale_measurements.id`, `garmin_daily_summaries.calendar_date`, `synced_activity_fingerprints.activity_id`); *(builder call)* preserve `scale_measurements.synced_destinations` as recorded in the backup (merging union of destination IDs when a row already exists) so restoring on the same phone after a package/signing switch does not duplicate weight entries already present in Health Connect; for `sync_cursors`, keep the **later** `next_day` so restoring an older backup does not accidentally regress an already-synced phone; for `sync_runs`, deduplicate by `(finished_at_epoch_ms, trigger_type)`.
- **Security:** `PersonalApiKeyStore` (Garmin API Key) and `s400_bind_key` are explicitly excluded from the backup file.

### 4.6 Builder Discretion (Left to Implementation Plan)
- Exact SQLite helper class decomposition (e.g., single `SynapseHealthDatabase` + thin store adapters vs DAO files).
- Whether to include `testImplementation("org.xerial:sqlite-jdbc:...")` or test pure Kotlin codecs/coordinators/in-memory stores directly (whichever runs cleanly in `./gradlew testDebugUnitTest` without mocking internal models).
- Exact copy refinement across the 4 localization files (`en`, `zh`, `zh-rTW`, `ja`), following existing tone.

---

## 5. Verification Plan

- Unit tests (`./gradlew testDebugUnitTest`) covering:
  - `SynapseBackupCodec`: lossless round-trip of all tables + profile, rejection of malformed JSON, exclusion of secrets, merge/conflict rules.
  - Incremental range & backfill semantics: normal sync always rolls `end` to `today`, first sync pulls 30 days, subsequent sync pulls `yesterday..today`, explicit backfill does not freeze future `end` dates.
  - `GarminDailySummary` upsert merge semantics (partial daily updates preserve previously stored fields).
  - `ScaleWeighInCoordinator` permanent retention (entries > 30 days are kept) and auto-retry during `StepsSyncRunner`.
  - Formatting of `sync_runs` title/details with exact `HH:mm` and actual date range.
- Full Android APK compilation (`./gradlew assembleDebug`) to verify all SQLite Android APIs, Compose UI, and resources build cleanly.
