# SQLite Local Storage, Backup/Restore, and Incremental Sync Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace 30-day rolling JSON and fragmented SharedPreferences sync state with an Android-native SQLite database (`synapse_health.db`) storing permanent scale history, lightweight Garmin daily summaries, sync cursors/fingerprints, and exact `HH:mm` incremental sync logs, paired with SAF JSON backup/restore and a fix for date-range lock-in.

**Architecture:** Domain coordinators and backup codecs operate against pure Kotlin interfaces (`ScaleMeasurementStore`, `SyncStateStore`, `GarminSummaryStore`) so all serialization, merge, backfill, and formatting logic runs in fast JVM unit tests without mocking internal models. Android's built-in `SQLiteOpenHelper` (`SynapseHealthDatabase`) provides the single authoritative local store with one-time transactional migration from legacy `scale_measurements_ledger.json` and `SharedPreferences`, while Settings exposes Android SAF export/restore.

**Tech Stack:** Kotlin, Android SDK `SQLiteOpenHelper` (`minSdk = 31`, `targetSdk = 36`), Jetpack Compose + Material3, WorkManager, Health Connect `1.1.0`, JUnit 4 + `org.json`. Zero new runtime dependencies.

**Spec:** `docs/superpowers/specs/2026-12-28-sqlite-storage-and-incremental-sync-design.md`

**Build & Test Command (this environment):**
`JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew testDebugUnitTest`
and for full APK verification:
`JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew assembleDebug`

## Global Constraints

- `minSdk = 31`, `targetSdk = 36`, Kotlin + Jetpack Compose, **zero new third-party runtime dependencies** (no Room, no KSP).
- Single authoritative source of truth: after one-time migration, SQLite is the sole store for scale measurements, sync cursors, activity fingerprints, sync runs, and Garmin daily summaries (no competing fallback chains).
- Never export secrets (`PersonalApiKeyStore` Garmin API Key or Xiaomi S400 Bind Key) into backup files.
- Unit tests test real logic and pure functions directly; never mock/monkeypatch internal models or internal functions.
- UI uses native Material3 components/icons; update all 4 locales (`values`, `values-zh`, `values-zh-rTW`, `values-ja`) for every added or changed string.

## Review Focus

- **Partial daily summary overwrites:** Syncing steps before sleep arrives (or weight without HR) must merge into `garmin_daily_summaries` preserving previously saved non-null fields rather than nulling them out.
- **Older backup regressing newer phone state:** Restoring an older backup onto a phone that already synced newer dates must keep the later cursor `nextDay` and union `syncedDestinations` without duplicating Health Connect writes.
- **Malformed/future-version backup file or secret leakage:** Decoding corrupted JSON or unsupported `formatVersion` must fail cleanly without partial mutation, and encoded backups must never contain API keys or S400 bind keys.
- **Backfill locking future auto-sync dates:** Triggering Settings "手动回补最近 7/15/30 天" on Day D must never freeze `end` to Day D; Day D+1 `AUTO`/`MANUAL` sync must still advance incrementally up to Day D+1, while explicit `BACKFILL` bypasses activity fingerprint dedupe.
- **Long-term retention > 30 days & migration idempotency:** Scale measurements older than 30 days (e.g., 400 days old) must be retained permanently without pruning, and once legacy migration completes, user-deleted records must not resurrect.

---

### Task 1: Storage Contracts, Permanent Scale Retention, Daily Summary Merge, and `HH:mm` Sync Run Formatting

**Files:**
- Create: `app/src/main/java/dev/synapsehealth/data/local/LocalStoreContracts.kt`
- Modify: `app/src/main/java/dev/synapsehealth/data/local/ScaleMeasurementLedger.kt:18-56`
- Modify: `app/src/main/java/dev/synapsehealth/domain/ScaleWeighInCoordinator.kt:17-20`
- Test: `app/src/test/java/dev/synapsehealth/data/local/LocalStoreContractsTest.kt`
- Test: `app/src/test/java/dev/synapsehealth/data/local/ScaleMeasurementLedgerTest.kt`

**Interfaces:**
- Consumes: `StoredScaleMeasurement`, `BodyMeasurement`, `LatestSyncRecord`, `StepsSyncProgress`, `ActivitySyncProgress`, `WellnessSyncProgress`
- Produces:
  - `interface ScaleMeasurementStore { fun list(): List<StoredScaleMeasurement>; fun append(entry: StoredScaleMeasurement): List<StoredScaleMeasurement>; fun markSynced(measurementId: String, destinationId: String); fun delete(measurementId: String); fun exportJson(): String }`
  - `enum class SyncTrigger { AUTO, MANUAL, BACKFILL }`
  - `enum class SyncStream { STEPS, ACTIVITY, WELLNESS }`
  - `data class SyncCursorRecord(val stream: SyncStream, val nextDay: LocalDate?, val schemaVersion: Int)`
  - `data class SyncRunRecord(val finishedAtEpochMs: Long, val triggerType: SyncTrigger, val actualStartDate: LocalDate, val actualEndDate: LocalDate, val stepsDays: Int, val activitiesFetched: Int, val activitiesWritten: Int, val skippedTypes: Set<String>, val sleepSessions: Int, val heartRateDays: Int, val spo2Readings: Int, val weightEntries: Int, val restingHrDays: Int = 0, val vo2MaxEntries: Int = 0, val hrvDays: Int = 0, val hydrationDays: Int = 0, val scaleRetried: Int = 0)`
  - `data class GarminDailySummary(val calendarDate: LocalDate, val steps: Long? = null, val sleepStartEpochMs: Long? = null, val sleepEndEpochMs: Long? = null, val sleepDeepSec: Int? = null, val sleepLightSec: Int? = null, val sleepRemSec: Int? = null, val sleepAwakeSec: Int? = null, val restingHrBpm: Long? = null, val vo2Max: Double? = null, val hrvLastNightAvgMs: Double? = null, val hydrationMl: Double? = null, val weightGrams: Double? = null, val bodyFatPercent: Double? = null, val updatedAtEpochMs: Long = 0L)` with `fun mergeWith(update: GarminDailySummary): GarminDailySummary`
  - `interface SyncStateStore { fun readCursor(stream: SyncStream): SyncCursorRecord?; fun saveCursor(cursor: SyncCursorRecord); fun listCursors(): List<SyncCursorRecord>; fun reserveVersion(): Long; fun readLastSuccess(): Long; fun markSuccess(epochMs: Long); fun readSyncedFingerprints(): Map<Long, String>; fun saveSyncedFingerprints(fingerprints: Map<Long, String>); fun saveSyncRun(run: SyncRunRecord); fun readLatestSyncRun(): SyncRunRecord?; fun listSyncRuns(limit: Int = 500): List<SyncRunRecord>; fun readBackfillDays(): Int; fun saveBackfillDays(days: Int) }`
  - `interface GarminSummaryStore { fun upsert(summary: GarminDailySummary); fun listAll(): List<GarminDailySummary> }`
  - `object SyncRunFormatter { fun formatRangeLine(run: SyncRunRecord, zone: ZoneId, modeLabel: String): String; fun formatTimestampTitle(prefix: String, finishedAtEpochMs: Long, zone: ZoneId): String }`

- [ ] **Step 1: Write the failing tests**

Create `app/src/test/java/dev/synapsehealth/data/local/LocalStoreContractsTest.kt`:
- Test `GarminDailySummary.mergeWith` preserves previously saved `steps` and `restingHrBpm` when a later update supplies only sleep fields (`sleepStartEpochMs`, `sleepDeepSec`, etc.), and overwrites a field when the update provides a non-null value.
- Test `SyncRunFormatter.formatTimestampTitle` formats `finishedAtEpochMs` as `"最近同步 · MM-dd HH:mm"` in the provided `ZoneId`, and `formatRangeLine` outputs `"2026-12-27 至 2026-12-28 · 10:05"` with the mode label.

Add a test to `app/src/test/java/dev/synapsehealth/data/local/ScaleMeasurementLedgerTest.kt`:
- Test `ScaleMeasurementLedger(file, retentionDays = null, clock = { now })` retains a measurement 400 days old alongside a recent one without pruning.

- [ ] **Step 2: Run tests to verify failure**

Run: `JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew :app:testDebugUnitTest --tests "dev.synapsehealth.data.local.LocalStoreContractsTest" --tests "dev.synapsehealth.data.local.ScaleMeasurementLedgerTest"`
Expected: FAIL (missing `LocalStoreContracts` symbols and non-nullable `retentionDays`).

- [ ] **Step 3: Implement `LocalStoreContracts.kt` and update `ScaleMeasurementLedger.kt` + `ScaleWeighInCoordinator.kt`**

- Create `app/src/main/java/dev/synapsehealth/data/local/LocalStoreContracts.kt` with all types, interfaces, `GarminDailySummary.mergeWith`, and `SyncRunFormatter`.
- In `ScaleMeasurementLedger.kt`: implement `ScaleMeasurementStore`, change `retentionDays: Long? = null` (only filter by cutoff when `retentionDays != null`), expose `internal fun toJsonObject(entry: StoredScaleMeasurement): JSONObject` and `internal fun fromJsonObject(obj: JSONObject): StoredScaleMeasurement?` for reuse by SQLite migration and backup codec.
- In `ScaleWeighInCoordinator.kt`: change constructor parameter `private val ledger: ScaleMeasurementStore`.

- [ ] **Step 4: Run unit tests to verify pass**

Run: `JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew testDebugUnitTest`
Expected: PASS across all existing and new tests.

- [ ] **Step 5: Commit**

```bash
git add docs/superpowers/specs/2026-12-28-sqlite-storage-and-incremental-sync-design.md docs/superpowers/plans/2026-12-28-sqlite-storage-and-incremental-sync.md app/src/main/java/dev/synapsehealth/data/local/LocalStoreContracts.kt app/src/main/java/dev/synapsehealth/data/local/ScaleMeasurementLedger.kt app/src/main/java/dev/synapsehealth/domain/ScaleWeighInCoordinator.kt app/src/test/java/dev/synapsehealth/data/local/LocalStoreContractsTest.kt app/src/test/java/dev/synapsehealth/data/local/ScaleMeasurementLedgerTest.kt
git commit -m "feat(local): add SQLite storage contracts, daily summary merge, and permanent scale retention"
```

---

### Task 2: Portable Backup/Restore Codec (`SynapseBackupCodec`) & Merge Helpers

**Files:**
- Create: `app/src/main/java/dev/synapsehealth/data/local/SynapseBackupCodec.kt`
- Test: `app/src/test/java/dev/synapsehealth/data/local/SynapseBackupCodecTest.kt`

**Interfaces:**
- Consumes: `StoredScaleMeasurement`, `ScaleUserProfile`, `RememberedScaleDevice`, `SyncCursorRecord`, `SyncRunRecord`, `GarminDailySummary`, `ScaleMeasurementLedger.toJsonObject` / `fromJsonObject`
- Produces:
  - `data class SynapseBackupBundle(val formatVersion: Int = CURRENT_FORMAT_VERSION, val exportedAt: Instant, val scaleProfile: ScaleUserProfile?, val rememberedScale: RememberedScaleDevice?, val selectedScaleDriverId: String?, val scaleMeasurements: List<StoredScaleMeasurement>, val syncCursors: List<SyncCursorRecord>, val syncedActivityFingerprints: Map<Long, String>, val syncRuns: List<SyncRunRecord>, val garminDailySummaries: List<GarminDailySummary>)`
  - `data class BackupRestoreSummary(val scaleMeasurements: Int, val garminSummaries: Int, val syncRuns: Int, val profileRestored: Boolean)`
  - `object SynapseBackupCodec { const val CURRENT_FORMAT_VERSION = 1; fun encode(bundle: SynapseBackupBundle): String; fun decode(rawJson: String): SynapseBackupBundle; fun mergeScaleMeasurement(existing: StoredScaleMeasurement?, incoming: StoredScaleMeasurement): StoredScaleMeasurement; fun mergeCursor(existing: SyncCursorRecord?, incoming: SyncCursorRecord): SyncCursorRecord }`

- [ ] **Step 1: Write the failing tests**

Create `app/src/test/java/dev/synapsehealth/data/local/SynapseBackupCodecTest.kt`:
- Test full round-trip encode/decode of `SynapseBackupBundle` containing scale profile, remembered scale, selected driver ID, 2 scale measurements (including one 400 days old), 3 sync cursors, 2 activity fingerprints, 2 sync runs (`AUTO` and `BACKFILL`), and 2 Garmin daily summaries (one complete, one partial with nulls).
- Test encoded JSON string contains no `apiKey`, `api_key`, `bindKey`, or `s400_bind_key` keys.
- Test `decode` throws `IllegalArgumentException` on malformed JSON, empty string, or unsupported `formatVersion = 99`.
- Test `mergeScaleMeasurement` preserves existing `"health_connect"` destination when incoming backup has empty destinations, and preserves incoming `"health_connect"` when existing is null (union of `syncedDestinations`).
- Test `mergeCursor` keeps the later `nextDay` (`2026-12-29` over `2026-12-20`) regardless of argument order and preserves higher `schemaVersion`.

- [ ] **Step 2: Run test to verify failure**

Run: `JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew :app:testDebugUnitTest --tests "dev.synapsehealth.data.local.SynapseBackupCodecTest"`
Expected: FAIL (missing `SynapseBackupCodec`).

- [ ] **Step 3: Implement `SynapseBackupCodec.kt`**

Implement `SynapseBackupBundle`, `BackupRestoreSummary`, and `SynapseBackupCodec` using `org.json.JSONObject` / `JSONArray` (matching existing repo style). Validate `formatVersion in 1..CURRENT_FORMAT_VERSION` on decode; throw `IllegalArgumentException` on invalid JSON or unsupported version.

- [ ] **Step 4: Run tests to verify pass**

Run: `JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew :app:testDebugUnitTest --tests "dev.synapsehealth.data.local.SynapseBackupCodecTest"`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/dev/synapsehealth/data/local/SynapseBackupCodec.kt app/src/test/java/dev/synapsehealth/data/local/SynapseBackupCodecTest.kt
git commit -m "feat(local): add versioned JSON backup/restore codec with merge semantics"
```

---

### Task 3: Android SQLite Database (`SynapseHealthDatabase`), One-Time Legacy Migration, Store Adapters, & Rolling Date Range Fix

**Files:**
- Create: `app/src/main/java/dev/synapsehealth/data/local/SynapseHealthDatabase.kt`
- Create: `app/src/main/java/dev/synapsehealth/data/local/SqliteLocalStores.kt`
- Create: `app/src/main/java/dev/synapsehealth/data/local/SynapseBackupManager.kt`
- Modify: `app/src/main/java/dev/synapsehealth/data/local/ActivitySyncState.kt:1-114`
- Test: `app/src/test/java/dev/synapsehealth/data/local/SyncDateRangeTest.kt`
- Test: `app/src/test/java/dev/synapsehealth/data/local/SynapseBackupManagerTest.kt`

**Interfaces:**
- Consumes: `ScaleMeasurementStore`, `SyncStateStore`, `GarminSummaryStore`, `SynapseBackupCodec`, `ScaleProfileStore`, `ScaleMeasurementLedger`
- Produces:
  - `class SynapseHealthDatabase private constructor(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION)` with `companion object { fun getInstance(context: Context): SynapseHealthDatabase }`
  - `class SqliteScaleMeasurementStore(private val db: SynapseHealthDatabase, private val legacyJsonFile: File?) : ScaleMeasurementStore` (includes `fun upsertMerged(entries: List<StoredScaleMeasurement>): Int`)
  - `class SqliteSyncStateStore(private val db: SynapseHealthDatabase, context: Context) : SyncStateStore` with `fun stepsProgress(): StepsSyncProgress`, `fun activityProgress(): ActivitySyncProgress`, `fun wellnessProgress(): WellnessSyncProgress`, `fun mergeFromBackup(cursors: List<SyncCursorRecord>, fingerprints: Map<Long, String>, runs: List<SyncRunRecord>): Int`
  - `class SqliteGarminSummaryStore(private val db: SynapseHealthDatabase) : GarminSummaryStore`
  - `class SynapseBackupManager(private val scaleStore: ScaleMeasurementStore, private val mergeScale: (List<StoredScaleMeasurement>) -> Int, private val syncStateStore: SyncStateStore, private val mergeSyncState: (List<SyncCursorRecord>, Map<Long, String>, List<SyncRunRecord>) -> Int, private val garminSummaryStore: GarminSummaryStore, private val readProfile: () -> ScaleUserProfile?, private val saveProfile: (ScaleUserProfile) -> Unit, private val readRemembered: () -> RememberedScaleDevice?, private val saveRemembered: (RememberedScaleDevice) -> Unit, private val readSelectedDriver: () -> String?, private val saveSelectedDriver: (String?) -> Unit)` with `fun exportBackupJson(now: Instant = Instant.now()): String` and `fun restoreBackupJson(rawJson: String): BackupRestoreSummary`
  - Pure date-range helpers in `ActivitySyncState.kt`:
    - `fun resolveIncrementalOuterRange(today: LocalDate): Pair<LocalDate, LocalDate>` (`today.minusDays(MAX_SYNC_DAYS) to today`)
    - `fun resolveBackfillRange(days: Int, today: LocalDate): Pair<LocalDate, LocalDate>` (clamps `days` to `1..MAX_SYNC_DAYS.toInt()`, returns `today.minusDays((clamped - 1).toLong()) to today`)

- [ ] **Step 1: Write the failing tests**

Update `app/src/test/java/dev/synapsehealth/data/local/SyncDateRangeTest.kt`:
- Test `resolveIncrementalOuterRange(LocalDate.parse("2026-12-28"))` returns `2026-11-28 to 2026-12-28`, and on the next day (`2026-12-29`) rolls automatically to `2026-11-29 to 2026-12-29`.
- Test `resolveBackfillRange(7, LocalDate.parse("2026-12-28"))` returns `2026-12-22 to 2026-12-28`, `resolveBackfillRange(30, ...)` returns `2026-11-29 to 2026-12-28`, and clamps values `< 1` or `> 30`.

Create `app/src/test/java/dev/synapsehealth/data/local/SynapseBackupManagerTest.kt`:
- Use real in-memory `ScaleMeasurementStore` / `SyncStateStore` / `GarminSummaryStore` implementations to test `SynapseBackupManager.exportBackupJson()` followed by `restoreBackupJson()` onto a target manager with newer cursors and partial summaries:
  - Verifies scale records older than 30 days are exported & restored with `syncedDestinations` merged;
  - Verifies target's newer cursor `nextDay` is NOT regressed by an older backup;
  - Verifies `GarminDailySummary` fields merge cleanly;
  - Verifies corrupted JSON fails without mutating target stores.

- [ ] **Step 2: Run tests to verify failure**

Run: `JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew :app:testDebugUnitTest --tests "dev.synapsehealth.data.local.SyncDateRangeTest" --tests "dev.synapsehealth.data.local.SynapseBackupManagerTest"`
Expected: FAIL (missing `resolveIncrementalOuterRange`, `resolveBackfillRange`, `SynapseBackupManager`).

- [ ] **Step 3: Implement `SynapseHealthDatabase.kt`, `SqliteLocalStores.kt`, `SynapseBackupManager.kt`, and update `ActivitySyncState.kt`**

- In `SynapseHealthDatabase.kt`: define schema version 1 creating all 6 tables (`app_meta`, `scale_measurements`, `sync_cursors`, `synced_activity_fingerprints`, `sync_runs`, `garmin_daily_summaries`) and indexes; enable WAL in `onConfigure`.
- In `SqliteLocalStores.kt`:
  - `SqliteScaleMeasurementStore`: transactional one-time migration from `legacyJsonFile` guarded by `app_meta` key `migrated_legacy_scale_json = "1"` (so deleted entries never resurrect); full CRUD + `upsertMerged` + `exportJson()`.
  - `SqliteSyncStateStore`: transactional one-time migration from SharedPreferences (`steps_sync`, `activity_sync`, `wellness_sync`) guarded by `app_meta` key `migrated_legacy_sync_prefs = "1"`; `reserveVersion()` monotonic counter stored in `app_meta`; `backfill_days` stored in `app_meta` (default `7`); `stepsProgress()`, `activityProgress()`, `wellnessProgress()` returning schema-version-aware `StepsSyncProgress` / `ActivitySyncProgress` / `WellnessSyncProgress` adapters (preserving `ACTIVITY_SCHEMA_VERSION = 2` and `WELLNESS_SCHEMA_VERSION = 2` so legacy v1 cursors still trigger re-fetch if needed).
  - `SqliteGarminSummaryStore`: upsert with `COALESCE(excluded.col, garmin_daily_summaries.col)` SQL statement inside `INSERT ... ON CONFLICT(calendar_date) DO UPDATE`.
- In `SynapseBackupManager.kt`: wire export & restore using `SynapseBackupCodec` + companion factory `fromContext(context: Context)` for Android callers.
- In `ActivitySyncState.kt`: add `resolveIncrementalOuterRange` and `resolveBackfillRange` while keeping `LatestSyncRecord`, `encodeLatestSyncRecord`, `decodeLatestSyncRecord`, and `MAX_SYNC_DAYS`.

- [ ] **Step 4: Run unit tests to verify pass**

Run: `JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew testDebugUnitTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/dev/synapsehealth/data/local/SynapseHealthDatabase.kt app/src/main/java/dev/synapsehealth/data/local/SqliteLocalStores.kt app/src/main/java/dev/synapsehealth/data/local/SynapseBackupManager.kt app/src/main/java/dev/synapsehealth/data/local/ActivitySyncState.kt app/src/test/java/dev/synapsehealth/data/local/SyncDateRangeTest.kt app/src/test/java/dev/synapsehealth/data/local/SynapseBackupManagerTest.kt
git commit -m "feat(local): implement Android SQLite database, legacy migration, and backup manager"
```

---

### Task 4: Incremental Coordinators (`actualStart..actualEnd`, `BACKFILL`, Daily Summary Capture) & `StepsSyncRunner` / `StepsSyncWorker` Integration

**Files:**
- Modify: `app/src/main/java/dev/synapsehealth/domain/StepsSyncCoordinator.kt:22-52`
- Modify: `app/src/main/java/dev/synapsehealth/domain/ActivitySyncCoordinator.kt:28-95`
- Modify: `app/src/main/java/dev/synapsehealth/domain/WellnessSyncCoordinator.kt:53-171`
- Modify: `app/src/main/java/dev/synapsehealth/domain/StepsSyncRunner.kt:34-152`
- Modify: `app/src/main/java/dev/synapsehealth/worker/StepsSyncWorker.kt:61-85`
- Test: `app/src/test/java/dev/synapsehealth/domain/StepsSyncCoordinatorTest.kt`
- Test: `app/src/test/java/dev/synapsehealth/domain/ActivitySyncCoordinatorTest.kt`
- Test: `app/src/test/java/dev/synapsehealth/domain/WellnessSyncCoordinatorTest.kt`

**Interfaces:**
- Consumes: `SyncTrigger`, `SyncRunRecord`, `GarminDailySummary`, `SqliteSyncStateStore`, `SqliteGarminSummaryStore`, `SqliteScaleMeasurementStore`, `resolveIncrementalOuterRange`, `resolveBackfillRange`
- Produces:
  - `StepsSyncSummary(val daysWritten: Int, val actualStart: LocalDate, val actualEnd: LocalDate)` + `StepsSyncCoordinator.sync(start, endInclusive, zone, asOf = null, ignoreCursor = false, onDailySteps: (GarminDailySteps) -> Unit = {})`
  - `ActivitySyncSummary(val fetched: Int, val written: Int, val skippedTypes: Set<String>, val actualStart: LocalDate, val actualEnd: LocalDate)` + `ActivitySyncCoordinator.sync(start, endInclusive, ignoreCursor = false, bypassFingerprints = false)`
  - `WellnessSyncSummary(..., val actualStart: LocalDate, val actualEnd: LocalDate)` + `WellnessSyncCoordinator.sync(start, endInclusive, zone, ignoreCursor = false, onDailySummary: (GarminDailySummary) -> Unit = {})`
  - `StepsSyncRunner.sync(trigger: SyncTrigger = SyncTrigger.MANUAL, backfillDays: Int? = null, onProgress: (SyncProgressUpdate) -> Unit = {}): SyncRunRecord`

- [ ] **Step 1: Write the failing coordinator tests**

- In `StepsSyncCoordinatorTest.kt`:
  - Assert `summary.actualStart` and `summary.actualEnd` reflect the actual incremental window (`2026-01-08..2026-01-10` on second run, `2026-01-01..2026-01-10` when `ignoreCursor = true`).
  - Assert `onDailySteps` receives every fetched `GarminDailySteps` item.
- In `ActivitySyncCoordinatorTest.kt`:
  - Assert `summary.actualStart` / `actualEnd` reflect the incremental window (`2026-03-09..2026-03-10` on second run).
  - Assert calling `sync(..., ignoreCursor = true, bypassFingerprints = true)` (backfill mode) re-downloads FIT details and re-writes already-fingerprinted activities, while subsequent normal `sync(...)` resumes skipping unchanged activities and advances to `Day D+1`.
- In `WellnessSyncCoordinatorTest.kt`:
  - Assert `summary.actualStart` / `actualEnd` reflect the incremental window (`2026-03-09..2026-03-10` after prior sync, `2026-03-01..2026-03-10` on `ignoreCursor = true`).
  - Assert `onDailySummary` emits `GarminDailySummary` entries containing sleep duration/stages, resting HR, VO2Max, HRV, hydration, and weight/bodyFat.

- [ ] **Step 2: Run coordinator tests to verify failure**

Run: `JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew :app:testDebugUnitTest --tests "dev.synapsehealth.domain.StepsSyncCoordinatorTest" --tests "dev.synapsehealth.domain.ActivitySyncCoordinatorTest" --tests "dev.synapsehealth.domain.WellnessSyncCoordinatorTest"`
Expected: FAIL (new parameters and summary fields not defined yet).

- [ ] **Step 3: Update the 3 coordinators, `StepsSyncRunner.kt`, and `StepsSyncWorker.kt`**

- Update `StepsSyncCoordinator`, `ActivitySyncCoordinator`, and `WellnessSyncCoordinator` with `ignoreCursor`, `bypassFingerprints` (activity), `actualStart`/`actualEnd` in summaries, and daily summary callbacks (`onDailySteps` / `onDailySummary`).
- Update `StepsSyncRunner.kt`:
  - Open `SynapseHealthDatabase.getInstance(context)` → `SqliteSyncStateStore`, `SqliteGarminSummaryStore`, `SqliteScaleMeasurementStore`.
  - Compute range: if `trigger == SyncTrigger.BACKFILL && backfillDays != null` use `resolveBackfillRange(backfillDays, today)` with `ignoreCursor = true, bypassFingerprints = true`; otherwise use `resolveIncrementalOuterRange(today)` with `ignoreCursor = false, bypassFingerprints = false`.
  - Upsert daily steps & wellness summaries into `SqliteGarminSummaryStore`.
  - Auto-retry unsynced scale measurements via `ScaleWeighInCoordinator(scaleStore, HealthConnectBodyMeasurementDestination(client)).retryUnsynced(syncStateStore.reserveVersion())` if body composition write permissions are granted (catch and leave `scaleRetried = 0` only if permission missing; never abort Garmin sync because of scale retry).
  - Save `SyncRunRecord` (recording `actualStart = minOf(activitySummary.actualStart, wellnessSummary.actualStart)`, `actualEnd = end`, `finishedAtEpochMs = System.currentTimeMillis()`, `triggerType = trigger`, `scaleRetried`) via `syncStateStore.saveSyncRun(run)` and call `syncStateStore.markSuccess(run.finishedAtEpochMs)`.
- Update `StepsSyncWorker.kt`: read `lastSuccess` from `SqliteSyncStateStore(SynapseHealthDatabase.getInstance(applicationContext), applicationContext).readLastSuccess()` and invoke `StepsSyncRunner(applicationContext).sync(trigger = SyncTrigger.AUTO)`.

- [ ] **Step 4: Run all unit tests to verify pass**

Run: `JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew testDebugUnitTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/dev/synapsehealth/domain/StepsSyncCoordinator.kt app/src/main/java/dev/synapsehealth/domain/ActivitySyncCoordinator.kt app/src/main/java/dev/synapsehealth/domain/WellnessSyncCoordinator.kt app/src/main/java/dev/synapsehealth/domain/StepsSyncRunner.kt app/src/main/java/dev/synapsehealth/worker/StepsSyncWorker.kt app/src/test/java/dev/synapsehealth/domain/StepsSyncCoordinatorTest.kt app/src/test/java/dev/synapsehealth/domain/ActivitySyncCoordinatorTest.kt app/src/test/java/dev/synapsehealth/domain/WellnessSyncCoordinatorTest.kt
git commit -m "feat(sync): track actual incremental range, support backfill bypass, cache daily summaries, and auto-retry scale records"
```

---

### Task 5: UI Wiring (SQLite Stores, Exact `HH:mm` + Actual Range Display, Settings Backup/Restore, Scale History Route, and 4-Locale Strings)

**Files:**
- Modify: `app/src/main/java/dev/synapsehealth/home/platform/HomePlatformAdapters.kt:128-180`
- Modify: `app/src/main/java/dev/synapsehealth/ui/HomeScreen.kt:124-168,683-688,821-825`
- Modify: `app/src/main/java/dev/synapsehealth/ui/ScaleWeighInScreen.kt:101-125,514-522`
- Modify: `app/src/main/java/dev/synapsehealth/ui/SettingsScreen.kt:72-167,396-416`
- Modify: `app/src/main/java/dev/synapsehealth/ui/SyncScreen.kt:121-298,638-823`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/values-zh/strings.xml`
- Modify: `app/src/main/res/values-zh-rTW/strings.xml`
- Modify: `app/src/main/res/values-ja/strings.xml`

**Interfaces:**
- Consumes: `SynapseHealthDatabase`, `SqliteScaleMeasurementStore`, `SqliteSyncStateStore`, `SqliteGarminSummaryStore`, `SynapseBackupManager`, `SyncRunFormatter`, `SyncTrigger`, `StepsSyncRunner.sync(trigger, backfillDays, onProgress)`
- Produces: Complete end-to-end UI wired to SQLite, SAF backup export/restore, exact `HH:mm` + incremental date range display, Settings one-shot backfill, and working navigation to `ScreenRoute.Scale`.

- [ ] **Step 1: Update `HomePlatformAdapters.kt`, `HomeScreen.kt`, and `ScaleWeighInScreen.kt` to use `ScaleMeasurementStore` and fix scale history navigation**

- `HomePlatformAdapters.kt`: change `AndroidHealthDataWriter`'s `ledger` parameter from `ScaleMeasurementLedger` to `ScaleMeasurementStore`.
- `HomeScreen.kt`:
  - Change `scaleLedger: ScaleMeasurementLedger` to `scaleLedger: ScaleMeasurementStore`.
  - Replace single `onOpenScalePage` callback with `onOpenScaleHistory: () -> Unit` (used by `"体脂秤历史 / 手动补录"` at line 822) and `onOpenScaleDeviceSettings: () -> Unit` (used when `activeProfile == null` on weight click at line 684).
- `ScaleWeighInScreen.kt`:
  - Change `ledger: ScaleMeasurementLedger` to `ledger: ScaleMeasurementStore`.
  - Update share filename to `"synapsehealth-scale-history.json"`.

- [ ] **Step 2: Update `SettingsScreen.kt` with one-shot backfill and Local Backup Export/Restore controls**

- Replace `dateStart`/`dateEnd`/`onEditRange`/`onSelectRangeDays`/`onSync` in `SettingsContent` with `backfillDays: Int`, `onSelectBackfillDays: (Int) -> Unit`, `onBackfillSync: () -> Unit` (displays `"手动回补最近 [7/15/30] 天"` + native refresh icon button).
- Add a `SettingsGroup(title = stringResource(R.string.settings_section_backup))` with two native Material3 `ListItem` rows:
  - **导出本地备份** (`onExportBackup`) — subtitle explaining it saves scale history, Garmin daily summaries, and sync history to a JSON file (excluding keys).
  - **从备份恢复** (`onRestoreBackup`) — subtitle explaining it merges records back into the local SQLite database.
  - Optional concise status line (`backupStatusMessage`) shown below when an export/restore finishes or fails.

- [ ] **Step 3: Wire `SyncScreen.kt` to SQLite stores, `SynapseBackupManager`, SAF launchers, and `SyncRunFormatter`**

- Instantiate `db = SynapseHealthDatabase.getInstance(context)`, `scaleStore = SqliteScaleMeasurementStore(db, defaultScaleLedgerFile(context))`, `syncStateStore = SqliteSyncStateStore(db, context)`, `garminSummaryStore = SqliteGarminSummaryStore(db)`, `backupManager = SynapseBackupManager.fromContext(context)`.
- Register `backupExportLauncher` (`ActivityResultContracts.CreateDocument("application/json")`, launched with `"synapsehealth-backup-${LocalDate.now(zone)}.json"`) and `backupRestoreLauncher` (`ActivityResultContracts.OpenDocument()`, launched with `arrayOf("application/json", "*/*")`). On restore success, refresh `latestScaleRecord`, `scaleProfile`, `rememberedScale`, `selectedScaleModel`, `lastSuccess`, and `latestRun`.
- Render `latestRecord` from `latestRun: SyncRunRecord?` via `SyncRunFormatter` so:
  - Home bottom card title shows `最近同步 · MM-dd HH:mm` (always including exact hour & minute).
  - Expanded details first line shows `同步区间：YYYY-MM-DD 至 YYYY-MM-DD · HH:mm（增量 / 回补）`.
  - If `scaleRetried > 0`, include a detail line showing how many scale weigh-ins were flushed to Health Connect.
- Remove obsolete custom `showRangeDialog` state that previously froze `range_end`.
- Wire `HomeScreen`'s `onOpenScaleHistory = { route = ScreenRoute.Scale }` and `onOpenScaleDeviceSettings = { ...; route = ScreenRoute.ScaleDevice }`.
- Wire `beginSync(trigger = SyncTrigger.MANUAL, backfillDays = null)` for Home sync and `beginSync(trigger = SyncTrigger.BACKFILL, backfillDays = backfillDays)` for Settings backfill.

- [ ] **Step 4: Update all 4 locale `strings.xml` files**

Update `values/strings.xml`, `values-zh/strings.xml`, `values-zh-rTW/strings.xml`, and `values-ja/strings.xml` with:
- Sync mode labels (`sync_mode_incremental`, `sync_mode_backfill`) and updated range/title/scale-retried format strings (`record_title`, `record_detail_range`, `record_detail_scale_retried`).
- Permanent scale history labels (`scale_history_title`, `scale_history_empty`, `scale_saved_and_synced`, `scale_saved_local_only`, `cd_export_scale_json`).
- Settings backfill & backup strings (`setting_backfill_prefix`, `setting_backfill_suffix`, `settings_section_backup`, `setting_backup_export_title`, `setting_backup_export_subtitle`, `setting_backup_restore_title`, `setting_backup_restore_subtitle`, `msg_backup_exported`, `msg_backup_restored`, `msg_backup_export_failed`, `msg_backup_restore_failed`).

- [ ] **Step 5: Run full unit test suite and build debug APK**

Run:
```bash
JAVA_HOME=/home/hebowei/.sdkman/candidates/java/21.0.13.0+10-amzn ANDROID_HOME=/home/hebowei/Android/Sdk ./gradlew testDebugUnitTest assembleDebug
```
Expected: `BUILD SUCCESSFUL` with all unit tests green and `app/build/outputs/apk/debug/app-debug.apk` built cleanly.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/dev/synapsehealth/home/platform/HomePlatformAdapters.kt app/src/main/java/dev/synapsehealth/ui/HomeScreen.kt app/src/main/java/dev/synapsehealth/ui/ScaleWeighInScreen.kt app/src/main/java/dev/synapsehealth/ui/SettingsScreen.kt app/src/main/java/dev/synapsehealth/ui/SyncScreen.kt app/src/main/res/values/strings.xml app/src/main/res/values-zh/strings.xml app/src/main/res/values-zh-rTW/strings.xml app/src/main/res/values-ja/strings.xml
git commit -m "feat(ui): wire SQLite storage, backup export/restore, exact HH:mm incremental range, and scale history route"
```
