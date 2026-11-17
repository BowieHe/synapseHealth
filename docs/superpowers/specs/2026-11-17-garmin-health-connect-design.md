# Garmin to Health Connect Android App

Status: approved by the user; implementation in progress.

## Intent

Build a personal Android app for the Samsung S24 Ultra, using Kotlin, that reads the owner's Garmin Connect International data and writes compatible health records to Android Health Connect. Samsung Health can then read those records after the user enables its Health Connect integration and grants the relevant permissions.

The app is a one-way bridge: Garmin Connect -> this app -> Health Connect -> Samsung Health. Google's platform is named Health Connect; Health Sync is a separate third-party app.

## Goals

- Use Garmin's official Personal API for an individual user's own data, not Garmin CN endpoints or undocumented Connect APIs.
- Keep the app's setup and daily use simple: connect Garmin, grant Health Connect permissions, sync now, see status, and optionally enable daily background sync.
- Keep credentials and health data on the phone; do not introduce an app backend.
- Make repeated syncs idempotent and resumable.

## Non-goals

- Multi-user or commercial distribution.
- Writing data back to Garmin Connect.
- Direct Samsung Health SDK integration; Health Connect is the app's output boundary.
- Transferring Garmin-specific scores that have no compatible Health Connect record type.

## Approaches

1. **Garmin Personal API -> Health Connect (selected).** Garmin's global Personal API is intended for individuals accessing their own data. It supports pull access to activity and health data. This matches the requested Kotlin app and avoids undocumented endpoints.
2. **FIT/JSON export import.** Avoids API credentials, but requires manual export and import and is not an automatic sync.
3. **Use a third-party Health Sync app.** Could avoid custom development, but would not produce the requested Kotlin app.

## Data access and security

The user creates a Personal API Key while signed in to Garmin Connect Web, then enters it into the app. Garmin displays the key only once; it can be configured to expire after 30, 90, 180, or 365 days. The app exchanges it for an access token; tokens last 24 hours and can be re-issued from the key. The Personal API is pull-only and is for personal use.

The user has confirmed they can reach the key page and have generated/copied a key. The key must be entered locally in the app; never share it in chat or commit it to source control.

The app stores the key encrypted with Android Keystore-backed encryption. It never logs the key or token. Tokens should remain in memory where practical. The app has no server and does not transmit credentials anywhere except Garmin's official API.

## Sync behavior

- The first sync backfills the compatible history available through Garmin's Personal API in bounded date chunks and can resume after interruption.
- Later syncs refresh a short overlapping date window to catch Garmin updates, then advance the saved cursor only after successful writes.
- A manual **Sync now** action is always available. Optional daily background sync uses WorkManager and requires network access.
- Writes use stable Health Connect client record IDs derived from Garmin identifiers or deterministic record/date keys to prevent duplicates on retry.
- The app only updates records it created. It does not delete or modify records written by Garmin, Samsung Health, or other apps.
- Samsung Health visibility depends on the user's Health Connect integration and read permissions. A second app independently syncing the same Garmin data may create duplicates and should be disabled for overlapping record types.

## V1 record scope

Map Garmin records to supported Health Connect types where the API returns compatible values and timestamps: exercise sessions and associated distance/calories, daily steps, sleep, heart rate and HRV, body weight, and hydration. V1 syncs all listed compatible record types by default, requesting only the corresponding Health Connect write permissions; no per-type toggles are included.

Garmin metrics without a compatible Health Connect record, such as proprietary readiness or body-energy scores, are not transferred in V1. This keeps the data semantically correct rather than forcing unrelated values into the wrong record type.

## App shape and implementation

- Kotlin Android app with a single, compact Jetpack Compose screen.
- Screen state: Garmin connection/key status, Health Connect permission status, **Sync now**, daily sync toggle, last-sync time, and concise errors.
- Garmin Personal API client, Health Connect client, WorkManager, and DataStore for sync settings/cursors. Use Android Keystore-backed encryption for the API key.
- Ask for Health Connect permissions at runtime and handle unavailable provider, revoked permissions, expired/revoked Garmin key, network errors, and partial sync without losing progress.

## Acceptance criteria

- The project builds as an Android app and can be installed on a Samsung S24 Ultra.
- A user-created Garmin Personal API Key can obtain an access token and retrieve supported personal data.
- Granted records appear in Health Connect and are readable by Samsung Health after its integration is enabled.
- Re-running a sync does not create duplicates; interrupted backfills resume safely.
- Daily sync can run in the background, and the UI reports the last result.
- No Garmin key or access token is present in source control, logs, or analytics.

## External references

- [Garmin Connect Personal API](https://developer.garmin.com/gc-developer-program/personal/)
- [Personal API FAQ](https://developer.garmin.com/gc-developer-program/personal/personal-faq/)
- [Personal API Swagger](https://developer.garmin.com/gc-developer-program/personal/swagger-docs/)
- [Android Health Connect](https://developer.android.com/health-and-fitness/health-connect)
