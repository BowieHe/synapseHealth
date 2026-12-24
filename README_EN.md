<div align="center">

<img src="docs/logo-pulse-sync.svg" alt="Garmin Health Sync" width="120" height="120" />

<h1>Garmin Health Sync</h1>

[简体中文](README.md) | English

[![Android](https://img.shields.io/badge/Android-9.0%2B%20(API%2028%2B)-66800B?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9%20%2F%20Compose-24837B?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Health Connect](https://img.shields.io/badge/Health%20Connect-1.1.0-205EA6?style=flat-square&logo=google&logoColor=white)](https://developer.android.com/health-and-fitness/health-connect)
[![Release](https://img.shields.io/github/v/release/BowieHe/garmin-health-sync?style=flat-square&color=768D21)](https://github.com/BowieHe/garmin-health-sync/releases/latest)
[![APK](https://img.shields.io/badge/Release%20APK-~2.6%20MB-313D07?style=flat-square)](https://github.com/BowieHe/garmin-health-sync/releases/latest)

**A lightweight, serverless, low-power Android bridge from Garmin Connect to Health Connect & Samsung Health.**

</div>

---

## 📑 Features

Reads your personal workouts and daily health data from the official **Garmin Connect Personal API** and writes compatible records to **Android Health Connect** so **Samsung Health** and other authorized apps can read them. All credentials and data stay strictly on your device.

- **🏃 Full Workout & FIT Sync**: Syncs exercise sessions, total calories burned (`TotalCaloriesBurnedRecord`), distance, heart rate curves, speed/pace curves, power curves, and outdoor GPS routes with accurate local timezone offsets.
- **🌙 Sleep & Daily Wellness**: Syncs overnight sleep & naps, continuous daily/overnight heart rate (skipping off-wrist gaps), SpO2, weight & body fat (grams → kilograms), and daily steps within a 30-day window.
- **🔋 Low-Power Scheduled Sync**: Configurable single or multiple daily sync times (default `10:00` for syncing last night's sleep), zero background services outside sync windows, low-battery safe, 30-minute dedup guard, and fingerprint-based FIT skip for unchanged workouts.
- **🔒 On-Device Privacy**: Your Garmin Personal API Key is encrypted via Android Keystore + AES-256-GCM with backups disabled; communicates only with Garmin's official API.
- **🎨 Native Material 3 & i18n**: Flexoki Green adaptive & monochrome launcher icon, edge-to-edge light status bar, iconified Settings screen, and English / Simplified Chinese / Traditional Chinese localization.

---

## 🥣 Quick Start

1. Download and install the latest APK from [Releases](https://github.com/BowieHe/garmin-health-sync/releases/latest).
2. Create a Personal API Key in [Garmin Connect](https://connect.garmin.com/app/settings/personalApiToken) and save it in **Settings → Garmin Connect**.
3. Tap the permission icon under **Settings → Health Connect** to grant write access.
4. In **Samsung Health → Settings → Health Connect → App permissions → Samsung Health**, enable **Allowed to read** for Exercise, Total calories burned, Distance, Heart rate, Speed, Power, Sleep, Blood oxygen, Weight, and Body fat.
5. Make sure **Sync with Samsung Cloud** and **Consent to the processing of health and wellness data** are enabled in Samsung Health, then pull down on the Samsung Health home screen to refresh.

---

## 🛠️ Build & Release

Requires **JDK 21** and **Android SDK 36**:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
./gradlew :app:assembleRelease
```

Pushing a `v*` tag triggers `.github/workflows/release.yml`, which runs all unit tests, builds the APK (~2.6 MB when release signing secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` are configured; otherwise builds an installable debug APK), and automatically publishes the GitHub Release with generated release notes and `SHA256SUMS.txt`.

---

## 💡 Credits

- [Garmin Connect Personal API](https://developer.garmin.com/gc-developer-program/personal/)
- [Android Health Connect](https://developer.android.com/health-and-fitness/health-connect)
- [Flexoki](https://github.com/kepano/flexoki) color palette by Steph Ango
