<div align="center">

<img src="docs/logo-pulse-sync.svg" alt="SynapseHealth" width="120" height="120" />

<h1>SynapseHealth</h1>

[![Android](https://img.shields.io/badge/Android-12%2B%20(API%2031%2B)-66800B?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.1%20%2F%20Compose-24837B?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Health Connect](https://img.shields.io/badge/Health%20Connect-1.1.0-205EA6?style=flat-square&logo=google&logoColor=white)](https://developer.android.com/health-and-fitness/health-connect)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-313D07?style=flat-square)](LICENSE)

**A lightweight, serverless, local-first Android health bridge syncing Garmin Connect & modular Bluetooth body scales into Android Health Connect & Samsung Health.**

</div>

---

## 📑 Features

SynapseHealth brings personal health data from multiple sources directly into **Android Health Connect** (so **Samsung Health** and any other authorized Health Connect app can read them seamlessly). Scale readings are written **only** to Health Connect—never uploaded to Garmin—and Samsung Health syncs them from Health Connect. All keys, scale readings, and body composition metrics stay strictly on-device—zero third-party backend involved.

- **🏃 Full Garmin Connect Sync**: Pulls workouts & FIT details (`ExerciseSessionRecord`, `TotalCaloriesBurnedRecord`, `ActiveCaloriesBurnedRecord`, `DistanceRecord`, `ElevationGainedRecord`, `HeartRateRecord`, `SpeedRecord`, `PowerRecord`, `StepsCadenceRecord`, `CyclingPedalingCadenceRecord`, `ExerciseRoute`) plus sleep & naps, daily heart rate, **resting heart rate**, **HRV (RMSSD)**, **VO2 Max**, SpO2, **hydration**, body composition, and daily steps with accurate local timezone offsets.
- **⚖️ Modular BLE Body Scale Library (`:scale`)**: Self-contained Gradle module (`dev.synapsehealth.scale`) with a pluggable `ScaleDriver` / `ScaleDriverRegistry` architecture supporting both **BLE GATT** and **BLE Broadcast** scales—zero background BLE services:
  - **Alibaba Ant Afu × Welland A1** (`AFU-WL-TZ-A1`, BLE GATT `0xFFB0`, real `D6` impedance, ignores `D8` history so shared scales never disturb another phone's records)
  - **Alibaba Ant Afu × Boohee B1** (`AFU-BH-TZ-B1`, BLE GATT `0xFC50`)
  - **Xiaomi Mi Scale 1 / 2 & Body Composition Scale 2** (`MI_SCALE` / `MIBFS` / `MIBCS`, unencrypted `0x181D` / `0x181B` broadcast)
  - **Xiaomi Body Composition Scale S400** (`0x181B` AES-CCM encrypted broadcast with optional 32-hex Bind Key)
- **🗂️ 30-Day Lossless Local Scale Ledger**: Saves raw impedance (Ω), profile snapshot, full derived metrics (BMI, body fat %, BMR, lean mass, body water, bone mass, visceral fat, protein %, skeletal muscle %), and Health Connect sync status with automatic 30-day rolling pruning, one-tap retry, and SAF JSON export. Scale readings are only written to Health Connect (then readable by Samsung Health), never synced to Garmin.
- **🔋 Low-Power Scheduled Garmin Sync**: Configurable daily sync times (defaults to `10:00`), zero background resident services, low-battery safe.
- **🎨 Native Material 3 & Multi-Language**: Flexoki Green theme, iconified controls, and in-app language switching (**English**, **简体中文**, **繁體中文**, **日本語**, or Follow System).

---

## 🧩 Architecture

```text
SynapseHealth/
├── scale/   # Modular BLE scale library (:scale, dev.synapsehealth.scale)
│   ├── api/       ScaleDriver, GattScaleDriver, BroadcastScaleDriver, ScaleDriverRegistry
│   ├── bia/       BodyCompositionCalculator (pure Kotlin, JVM-tested)
│   ├── ble/       ScaleBleController (Android 12+ on-demand GATT + Broadcast)
│   └── drivers/   AfuA1Driver, AfuB1Driver, MiScaleDriver, MiScaleS400Driver
└── app/     # Android app (:app, dev.synapsehealth)
    ├── data/garmin/          Garmin Connect Personal API + FIT parser
    ├── data/healthconnect/   Full Health Connect gateways & BodyMeasurementDestination
    ├── data/local/           30-day ScaleMeasurementLedger & sync state stores
    └── ui/                   Material 3 + Flexoki Compose screens
```

Adding a new scale requires adding only a single driver file under `scale/src/main/java/dev/synapsehealth/scale/drivers/`, registering it in `ScaleDriverRegistry.defaultRegistry()`, and adding its unit tests.

---

## 🛠️ Build & Verification

Requires **JDK 21** and **Android SDK 36** (Android 12+ / `minSdk = 31`):

```bash
# Run all unit tests (:scale + :app) and build Debug APK
./gradlew :scale:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug

# Build R8-minified Release APK
./gradlew :app:assembleRelease
```

---

## 📜 License & Credits

Licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE).

- [Garmin Connect Personal API](https://developer.garmin.com/gc-developer-program/personal/)
- [Android Health Connect](https://developer.android.com/health-and-fitness/health-connect)
- [openScale](https://github.com/oliexdev/openScale) (GPL-3.0) — community scale protocol & AFU BIA formula references
- [Flexoki](https://github.com/kepano/flexoki) color palette by Steph Ango
