# Garmin to Health Connect Android App Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a Kotlin Android app that pulls the user's Garmin Connect Personal API data, writes compatible records to Health Connect, and lets Samsung Health read them.

**Architecture:** A single-device app keeps the Garmin key encrypted with Android Keystore, fetches data from Garmin's official Personal API, maps it to typed Health Connect records, and tracks resumable sync state locally. A Compose screen handles key entry, permissions, manual sync, daily scheduling, and status; no backend is used.

**Tech Stack:** Kotlin, Gradle Kotlin DSL, Jetpack Compose Material 3, AndroidX Health Connect, WorkManager, DataStore, OkHttp, kotlinx.serialization, JUnit, MockWebServer.

**Spec:** [docs/superpowers/specs/2026-11-17-garmin-health-connect-design.md](../specs/2026-11-17-garmin-health-connect-design.md)

## Global Constraints

- Use Garmin's official Personal API for the user's own data; do not use Garmin CN endpoints or undocumented Connect APIs.
- Data flow is one-way: Garmin Connect -> app -> Health Connect -> Samsung Health.
- Keep data and credentials on-device; do not add a server.
- Encrypt the API key with Android Keystore; never log, commit, or send credentials to analytics.
- Write only data types with semantically compatible Health Connect record types; omit unsupported Garmin-only scores.
- Update only records created by this app; never delete or modify records from other apps.
- Ask only for Health Connect write permissions needed by the supported V1 record types.
- Samsung Health must be configured by the user to read the corresponding data from Health Connect.

## Review Focus

- Missing, expired, or revoked Garmin key and 24-hour access-token renewal: show recoverable state without leaking credentials; test in Task 3.
- Garmin network errors or partial backfill: retain the last successful checkpoint and resume safely; test in Task 5.
- Unavailable Health Connect provider or denied/revoked permissions: do not write and expose a recoverable status; test in Tasks 4 and 6.
- Retries and overlapping sync windows: avoid duplicate app-owned records and never mutate foreign records; test in Tasks 4 and 5.
- Missing values, unit conversion, and local-day/time-zone boundaries: omit invalid records and preserve correct timestamps; test in Task 2.

---

### Task 1: Bootstrap the Android App

**Files:**
- Create: `settings.gradle.kts`
- Create: `build.gradle.kts`
- Create: `gradle/libs.versions.toml`
- Create: `gradle.properties`
- Create: Gradle wrapper files
- Create: `app/build.gradle.kts`
- Create: `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/java/dev/garminhealthsync/MainActivity.kt`
- Create: `app/src/main/java/dev/garminhealthsync/ui/SyncScreen.kt`
- Create: `app/src/main/java/dev/garminhealthsync/ui/theme/Theme.kt`

**Interfaces:**
- Produces: Android application namespace `dev.garminhealthsync`, app label `Garmin Health Sync`, and a single Compose screen entry point.

- [ ] **Step 1: Create the Gradle Android project**

Configure Kotlin DSL, Compose Material 3, JDK 17, `minSdk 28`, and `compileSdk`/`targetSdk` 36. Add the AndroidX Health Connect, WorkManager, DataStore, OkHttp, serialization, and test dependencies through the version catalog.

- [ ] **Step 2: Add the minimal Compose shell**

Render a compact screen with placeholder Garmin connection, Health Connect permission, sync, and last-sync states. Keep application wiring local and avoid adding a DI framework for this single-screen app.

- [ ] **Step 3: Build the debug APK**

Run: `./gradlew :app:assembleDebug`
Expected: `BUILD SUCCESSFUL` and a debug APK under `app/build/outputs/apk/debug/`.

- [ ] **Step 4: Commit the Android project bootstrap milestone**

Stage the Gradle project, Android shell, `.gitignore`, design spec, and implementation plan. Commit with message `feat(android): bootstrap Garmin Health Sync app`.

### Task 2: Define Garmin Models and Health Record Mapping

**Files:**
- Create: `app/src/main/java/dev/garminhealthsync/data/garmin/GarminModels.kt`
- Create: `app/src/main/java/dev/garminhealthsync/domain/HealthRecordPayload.kt`
- Create: `app/src/main/java/dev/garminhealthsync/domain/GarminHealthMapper.kt`
- Test: `app/src/test/java/dev/garminhealthsync/domain/GarminHealthMapperTest.kt`

**Interfaces:**
- Consumes: Garmin DTO values decoded by Task 3.
- Produces: `GarminHealthMapper.map(day: GarminDayData): List<HealthRecordPayload>` and `GarminHealthMapper.map(activity: GarminActivity): List<HealthRecordPayload>`.
- `HealthRecordPayload` represents steps, distance, calories, exercise sessions, sleep, heart rate, HRV, weight, and hydration with typed values, timestamps, and deterministic client record IDs.

- [ ] **Step 1: Write mapping tests**

Test unit conversion, correct local-day intervals, activity timestamps, stable IDs, and omission of absent, non-finite, or invalid values. Verify that every supported V1 value maps only to its matching Health Connect semantic type.

- [ ] **Step 2: Run the focused tests and verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.domain.GarminHealthMapperTest'`
Expected: FAIL because the mapper and payload types are not implemented.

- [ ] **Step 3: Implement typed payloads and pure mapping**

Keep Garmin response parsing out of the mapper. Use explicit units in property names or value types; preserve API timestamps and use the user's local date only for daily records.

- [ ] **Step 4: Re-run the focused tests**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.domain.GarminHealthMapperTest'`
Expected: PASS, including boundary and missing-value cases.

- [ ] **Step 5: Commit the data-mapping milestone**

Stage only mapper source and tests. Commit with message `feat(sync): map Garmin data to health records`.

### Task 3: Add Garmin Personal API and Secure Key Storage

**Files:**
- Create: `app/src/main/java/dev/garminhealthsync/security/PersonalApiKeyStore.kt`
- Create: `app/src/main/java/dev/garminhealthsync/data/garmin/PersonalApiService.kt`
- Create: `app/src/main/java/dev/garminhealthsync/data/garmin/GarminRepository.kt`
- Create: `app/src/test/java/dev/garminhealthsync/data/garmin/PersonalApiServiceTest.kt`
- Create: `app/src/androidTest/java/dev/garminhealthsync/security/PersonalApiKeyStoreTest.kt`

**Interfaces:**
- Produces: `PersonalApiKeyStore.save(key: String)`, `read(): String?`, and `clear()`.
- Produces: `GarminRepository.fetchWindow(start: LocalDate, endInclusive: LocalDate): GarminWindowData` and `obtainAccessToken(apiKey: String): AccessToken`.
- Use Garmin's official token endpoint and the Personal API Swagger routes for activity and health data.

- [ ] **Step 1: Write API client tests using MockWebServer**

Verify the Personal API key is sent only in the token request's `Authorization: ApiKey ...` header, protected requests use a bearer token, token errors are surfaced without including secrets, and representative activity/health JSON decodes into Garmin models.

- [ ] **Step 2: Run the focused tests and verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.data.garmin.PersonalApiServiceTest'`
Expected: FAIL because the API service and repository are not implemented.

- [ ] **Step 3: Implement the official API client**

Use the global Garmin Personal API host and endpoints documented in the spec. Obtain a fresh 24-hour access token from the stored key for a sync run; do not persist the token. Use bounded date queries and map documented response DTOs only.

- [ ] **Step 4: Implement Android Keystore-backed key encryption**

Store authenticated ciphertext locally using AES/GCM with an Android Keystore key. Never store the plaintext key in DataStore, logs, source control, or test fixtures beyond clearly fake values.

- [ ] **Step 5: Verify the API and key-store tests**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.data.garmin.PersonalApiServiceTest'`
Run on an Android device/emulator when available: `./gradlew :app:connectedDebugAndroidTest --tests 'dev.garminhealthsync.security.PersonalApiKeyStoreTest'`
Expected: API tests PASS; key-store test confirms encrypted round-trip and that stored bytes do not contain the plaintext key.

- [ ] **Step 6: Commit the Garmin API and credential milestone**

Stage Garmin client, secure key-store implementation, and their tests. Commit with message `feat(garmin): add personal API client and secure key storage`.

### Task 4: Write Records to Health Connect

**Files:**
- Modify: `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/java/dev/garminhealthsync/data/healthconnect/HealthConnectGateway.kt`
- Create: `app/src/main/java/dev/garminhealthsync/data/healthconnect/HealthConnectRepository.kt`
- Create: `app/src/test/java/dev/garminhealthsync/data/healthconnect/HealthConnectRepositoryTest.kt`

**Interfaces:**
- Consumes: `List<HealthRecordPayload>` from Task 2.
- Produces: `HealthConnectRepository.availability(): HealthConnectAvailability`, `grantedWritePermissions(): Set<String>`, and `write(records: List<HealthRecordPayload>): WriteResult`.
- `HealthConnectGateway` isolates SDK calls so repository behavior can be tested without a live provider.

- [ ] **Step 1: Write Health Connect repository tests**

Verify unavailable provider and denied permissions prevent writes; verify records receive deterministic `clientRecordId` values and only the app's records are upserted.

- [ ] **Step 2: Run the focused tests and verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.data.healthconnect.HealthConnectRepositoryTest'`
Expected: FAIL because the repository is not implemented.

- [ ] **Step 3: Declare V1 Health Connect write permissions**

Add only the manifest permissions for supported record types and the Health Connect package visibility/provider configuration required by Android.

- [ ] **Step 4: Implement record conversion and writes**

Convert each typed payload to its corresponding Health Connect record, use stable client record IDs for retries, and return a recoverable result when provider availability or permissions change.

- [ ] **Step 5: Re-run the focused tests**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.data.healthconnect.HealthConnectRepositoryTest'`
Expected: PASS; denied permissions and unavailable provider do not call the writer.

- [ ] **Step 6: Commit the Health Connect writer milestone**

Stage Health Connect permissions, gateway, repository, and tests. Commit with message `feat(health-connect): write Garmin health records`.

### Task 5: Implement Resumable Sync and Daily Work

**Files:**
- Create: `app/src/main/java/dev/garminhealthsync/data/local/SyncStateStore.kt`
- Create: `app/src/main/java/dev/garminhealthsync/domain/SyncCoordinator.kt`
- Create: `app/src/main/java/dev/garminhealthsync/worker/GarminSyncWorker.kt`
- Create: `app/src/main/java/dev/garminhealthsync/worker/SyncScheduler.kt`
- Test: `app/src/test/java/dev/garminhealthsync/domain/SyncCoordinatorTest.kt`

**Interfaces:**
- Consumes: `GarminRepository` from Task 3, `HealthRecordPayload` from Task 2, and `HealthConnectRepository` from Task 4.
- Produces: `SyncCoordinator.sync(request: SyncRequest): SyncResult`, persisted last-success time and backfill cursor, and unique daily WorkManager scheduling.

- [ ] **Step 1: Write coordinator tests**

Test initial historical backfill in bounded chunks, a short overlapping window on later syncs, cursor advancement only after a successful write, resume after a failed chunk, and repeated sync without duplicate IDs. Use fakes; never use the user's real key or Garmin account in tests.

- [ ] **Step 2: Run the focused tests and verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.domain.SyncCoordinatorTest'`
Expected: FAIL because the coordinator is not implemented.

- [ ] **Step 3: Implement local sync state and coordinator**

Persist only sync settings and progress in DataStore. Process API-supported history in bounded date windows, advance the cursor after successful Health Connect writes, and retry with deterministic record IDs.

- [ ] **Step 4: Add unique daily WorkManager scheduling**

Schedule best-effort daily work with a network constraint; cancel it when the user turns daily sync off. Keep manual sync available independently.

- [ ] **Step 5: Re-run coordinator tests**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.domain.SyncCoordinatorTest'`
Expected: PASS for retry, overlap, and checkpoint behavior.

- [ ] **Step 6: Commit the resumable sync milestone**

Stage sync state, coordinator, worker, scheduler, and tests. Commit with message `feat(sync): add resumable background synchronization`.

### Task 6: Connect the Compose UI and Document Setup

**Files:**
- Create: `app/src/main/java/dev/garminhealthsync/ui/SyncViewModel.kt`
- Modify: `app/src/main/java/dev/garminhealthsync/ui/SyncScreen.kt`
- Modify: `app/src/main/java/dev/garminhealthsync/MainActivity.kt`
- Create: `app/src/test/java/dev/garminhealthsync/ui/SyncViewModelTest.kt`
- Create: `README.md`

**Interfaces:**
- Consumes: key store, Health Connect permissions/repository, sync coordinator, and scheduler.
- Produces: screen state for Garmin key status, Health Connect readiness, sync progress/result, daily-sync toggle, last-sync time, and recoverable errors.

- [ ] **Step 1: Write ViewModel tests**

Test initial disconnected state, save-key flow without echoing the key, permission-required state, manual sync success/failure, daily-work toggle, and recoverable expired/revoked-key errors.

- [ ] **Step 2: Run the focused tests and verify failure**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.ui.SyncViewModelTest'`
Expected: FAIL because the ViewModel is not implemented.

- [ ] **Step 3: Implement ViewModel and the single-screen workflow**

Use Compose Material 3 controls for key entry, permission request, **Sync now**, and the daily-sync toggle. Show last-sync status and concise errors. Request Health Connect permissions at runtime and handle provider unavailable or revoked permissions without crashing.

- [ ] **Step 4: Add concise setup documentation**

Document how to create a Garmin Personal API key, enter it only in the installed app, enable Samsung Health's Health Connect integration, and run a manual sync. Do not include real credentials or claim proprietary metrics are transferred.

- [ ] **Step 5: Run ViewModel tests and assemble**

Run: `./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.ui.SyncViewModelTest' :app:assembleDebug`
Expected: `BUILD SUCCESSFUL` and all focused tests PASS.

- [ ] **Step 6: Commit the app workflow milestone**

Stage UI, app wiring, setup documentation, and tests. Commit with message `feat(ui): add Garmin sync controls and setup guide`.

### Task 7: Final Device-Oriented Verification

**Files:**
- Modify only files exposed by failed verification; keep changes within the tasks above.

- [ ] **Step 1: Run all JVM unit tests and build**

Run: `./gradlew :app:testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL` with all tests passing.

- [ ] **Step 2: Run Android instrumentation tests when a device/emulator is available**

Run: `./gradlew :app:connectedDebugAndroidTest`
Expected: key-store encryption tests pass and the app launches without crashing. Do not use the user's production key in automated tests.

- [ ] **Step 3: Verify Health Connect and Samsung Health on the S24 Ultra**

Install the debug APK, enter the key locally, grant the requested Health Connect permissions, sync a small recent window, and verify one mapped record type in Health Connect and Samsung Health. Confirm a second sync creates no duplicate app-owned records.

- [ ] **Step 4: Commit final verification fixes, if any**

Commit only changes made to address failed final verification. Use a message that names the verified fix; do not create an empty commit when no fixes are needed.
