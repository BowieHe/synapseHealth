<div align="center">

<img src="docs/logo-pulse-sync.svg" alt="Garmin Health Sync" width="120" height="120" />

<h1>Garmin Health Sync</h1>

[![Android](https://img.shields.io/badge/Android-9.0%2B%20(API%2028%2B)-66800B?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9%20%2F%20Compose-24837B?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Health Connect](https://img.shields.io/badge/Health%20Connect-1.1.0-205EA6?style=flat-square&logo=google&logoColor=white)](https://developer.android.com/health-and-fitness/health-connect)
[![Release](https://img.shields.io/github/v/release/BowieHe/garmin-health-sync?style=flat-square&color=768D21)](https://github.com/BowieHe/garmin-health-sync/releases/latest)
[![APK](https://img.shields.io/badge/Release%20APK-~2.6%20MB-313D07?style=flat-square)](https://github.com/BowieHe/garmin-health-sync/releases/latest)

**A lightweight, serverless, low-power Android bridge from Garmin Connect to Health Connect & Samsung Health.**

</div>

---

## 📑 Features

Pulls personal workouts and daily health metrics from the official **Garmin Connect Personal API** and writes compatible records directly into **Android Health Connect**, so **Samsung Health** and other authorized health apps can read them seamlessly. All keys and health data stay strictly on-device—no third-party backend involved.

- **🏃 Full Workout & FIT Sync**: Syncs exercise sessions, total calories burned (`TotalCaloriesBurnedRecord`), distance, heart rate curves, speed/pace curves, power curves, and outdoor GPS routes with accurate local timezone offsets.
- **🌙 Sleep & Daily Wellness**: Syncs overnight sleep & naps, continuous daily/overnight heart rate (automatically skipping off-wrist gaps), SpO2, weight & body fat (grams → kilograms), and daily steps.
- **🔋 Low-Power Scheduled Sync**: Configurable single or multiple daily sync times (defaults to `10:00`, ideal for syncing last night's sleep after waking up). **Zero background resident services** outside sync windows, low-battery safe, 30-minute dedup guard, and fingerprint-based FIT skip for unchanged workouts.
- **🔒 On-Device Privacy**: Garmin Personal API Key is encrypted via Android Keystore + AES-256-GCM with cloud backups disabled; talks only to Garmin's official API.
- **🎨 Native Material 3 & Multi-Language**: Flexoki Green adaptive & monochrome launcher icon, edge-to-edge light status bar, iconified Settings page, and in-app language switching (**English**, **简体中文**, **日本語**, or Follow System).

<details>
<summary>📋 Supported Health Data & Exercise Type Mappings (Click to expand)</summary>

### Health Data Mapping

| Metric | Health Connect Record | Samsung Health Read | Notes |
| --- | --- | :---: | --- |
| Workout Session | `ExerciseSessionRecord` | ✅ | Accurate local timezone offset & stable idempotent ID |
| Workout Calories | `TotalCaloriesBurnedRecord` | ✅ | Matches Samsung Health's exercise calorie type |
| Workout Distance | `DistanceRecord` | ✅ | From Garmin activity summary |
| Heart Rate (Workout & Daily) | `HeartRateRecord` | ✅ | Per-second FIT curve for workouts; `dailyHeartRate` for all-day/overnight |
| Speed / Pace | `SpeedRecord` | ✅ | From FIT `enhancedSpeed` / `speed` |
| Power | `PowerRecord` | ✅ | From FIT `power` |
| GPS Route | `ExerciseRoute` | — | Extracted automatically from FIT coordinates for outdoor workouts |
| Sleep & Naps | `SleepSessionRecord` | ✅ | Main night sleep + naps + stage duration summary note |
| Blood Oxygen (SpO2) | `OxygenSaturationRecord` | ✅ | Hourly averages with fallback to single readings |
| Weight & Body Fat | `WeightRecord` / `BodyFatRecord` | ✅ | Automatically converts Garmin grams → kilograms |
| Daily Steps | `StepsRecord` | ❌ (Samsung Health omits `READ_STEPS`) | Available in Health Connect for other apps |

### Mapped Exercise Types

- **Running**: Outdoor run, trail run, track run → `RUNNING`; treadmill / indoor run → `RUNNING_TREADMILL`
- **Gym & Indoor**: Elliptical → `ELLIPTICAL`; strength training → `WEIGHTLIFTING` (maps to Samsung Health "Weight machines"); indoor rowing → `ROWING_MACHINE`; stair climbing → `STAIR_CLIMBING_MACHINE`
- **Cycling & Swimming**: Outdoor cycling (road, MTB, gravel, etc.) → `BIKING`; indoor cycling → `BIKING_STATIONARY`; pool swimming → `SWIMMING_POOL`; open-water swimming → `SWIMMING_OPEN_WATER`
- **Racquet, Team & Outdoor**: Badminton, tennis, table tennis, squash, basketball, soccer, volleyball, golf, walking, hiking, rowing, paddling, yoga, pilates, HIIT/cardio, boxing, rock climbing, skiing, snowboarding, skating

</details>

---

## 🥣 Quick Start

### 1. Install

Download the latest APK from [Releases](https://github.com/BowieHe/garmin-health-sync/releases/latest) and install it on your Android device (Android 9.0+ with Health Connect; built-in on Android 14+).

### 2. Create a Garmin Personal API Key

1. Sign in to [Garmin Connect Personal API Token](https://connect.garmin.com/app/settings/personalApiToken) (International).
2. Generate a Personal API Key (shown only once—store it safely and never commit it to Git).
3. Open **Garmin Health Sync**, tap **⚙️ Settings → Garmin Connect** (or tap the sync icon on the home screen), and save your key.

### 3. Grant Health Connect & Samsung Health Permissions

1. In **Settings → Health Connect**, tap the **🔒 permission icon** to grant all write permissions (turns into a cyan checkmark once granted).
2. Open **Samsung Health → Settings → Health Connect → App permissions → Samsung Health** and enable **Allowed to read** for:
   - **Exercise, Total calories burned, Distance, Heart rate, Speed, Power**
   - **Sleep, Blood oxygen, Weight, Body fat**
3. **Samsung Health Checklist** (if records appear in Health Connect but not in Samsung Health):
   - Turn on **Samsung Health → Settings → Sync with Samsung Cloud**;
   - Turn on **Samsung Health → Settings → Consent to the processing of health and wellness data**;
   - Open Samsung Health and pull down to refresh (Samsung Health only reads Health Connect in the foreground and within the platform's **30-day** history window, so this app syncs up to the last 30 days).

### 4. Manual & Scheduled Sync

- **Manual Sync**: Tap the **↻ icon** on the Home card. Tap **Latest Sync** below it to expand or collapse the full per-category breakdown.
- **Daily Auto Sync**: Open **⚙️ Settings**, enable **Daily Auto Sync**, and customize **Daily Sync Times** (defaults to `10:00` for overnight sleep). Tap any time chip to edit it in place, or tap **`+`** to add up to 4 daily times.
- **Language**: Switch between **Follow system**, **English**, **简体中文**, and **日本語** anytime under **⚙️ Settings → Language**.

---

## 🛠️ Build & GitHub Release

Requires **JDK 21** and **Android SDK 36** (Java 17 bytecode target):

```bash
# Run unit tests + build Debug APK
./gradlew :app:testDebugUnitTest :app:assembleDebug

# Build R8-minified Release APK (~2.6 MB)
./gradlew :app:assembleRelease
```

Pushing a `v*` tag triggers `.github/workflows/release.yml`, which runs all unit tests, builds the APK, generates `SHA256SUMS.txt` and release notes automatically, and publishes the GitHub Release.

<details>
<summary>🔑 Configuring Release Signing Secrets (Recommended for seamless upgrades)</summary>

1. Generate a free self-signed keystore locally (keep the file and password private; never commit `.jks` files to Git):

```bash
keytool -genkeypair -v \
  -keystore ~/garmin-health-sync-release.jks \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -alias garmin-sync \
  -dname "CN=Garmin Health Sync, O=Personal, C=US" \
  -storepass 'YOUR_STRONG_PASSWORD' \
  -keypass 'YOUR_STRONG_PASSWORD'

base64 -w 0 ~/garmin-health-sync-release.jks
```

2. Add these 4 repository secrets under **Settings → Secrets and variables → Actions**:
   - `ANDROID_KEYSTORE_BASE64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`

When signing secrets are not set, the workflow automatically falls back to building an installable Debug APK.

</details>

---

## 💡 Credits

- [Garmin Connect Personal API](https://developer.garmin.com/gc-developer-program/personal/)
- [Android Health Connect](https://developer.android.com/health-and-fitness/health-connect)
- [Flexoki](https://github.com/kepano/flexoki) color palette by Steph Ango
