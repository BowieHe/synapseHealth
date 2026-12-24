<div align="center">

<img src="docs/logo-pulse-sync.svg" alt="Garmin Health Sync" width="120" height="120" />

<h1>Garmin Health Sync</h1>

简体中文 | [English](README_EN.md)

[![Android](https://img.shields.io/badge/Android-9.0%2B%20(API%2028%2B)-66800B?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9%20%2F%20Compose-24837B?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Health Connect](https://img.shields.io/badge/Health%20Connect-1.1.0-205EA6?style=flat-square&logo=google&logoColor=white)](https://developer.android.com/health-and-fitness/health-connect)
[![Release](https://img.shields.io/github/v/release/BowieHe/garmin-health-sync?style=flat-square&color=768D21)](https://github.com/BowieHe/garmin-health-sync/releases/latest)
[![APK](https://img.shields.io/badge/Release%20APK-~2.6%20MB-313D07?style=flat-square)](https://github.com/BowieHe/garmin-health-sync/releases/latest)

**轻量、无服务端、低耗电的 Garmin Connect → Android Health Connect / 三星健康单向同步工具**

</div>

---

## 📑 项目功能

将 **Garmin Connect 官方 Personal API** 的个人运动与日常健康数据直接同步至本机 **Android Health Connect**，让 **三星健康（Samsung Health）** 等健康应用无缝读取展示。全部数据与密钥仅保存在本机，不经过任何第三方服务器。

- **🏃 运动记录与 FIT 完整详情**：同步运动会话、总消耗卡路里（`TotalCaloriesBurnedRecord`）、距离、心率曲线、速度/配速曲线、功率曲线及户外 GPS 轨迹，自动匹配本地时区偏移。
- **🌙 睡眠与日常健康**：同步夜间睡眠与日间小睡、日常/夜间连续心率（自动跳过脱腕空值）、血氧（SpO2）、体重与体脂率（克→千克精确换算）、每日步数。
- **🔋 极致省电的后台定时同步**：支持自定义每日单次或多次定时同步（默认 `10:00`，适合睡醒后自动同步昨晚睡眠），**非同步时段零后台常驻进程**；内置低电量不运行、30 分钟防重跳过、已同步运动指纹去重（未变化运动直接跳过 FIT 下载与解码）。
- **🔒 隐私与安全**：Garmin Personal API Key 使用 Android Keystore + AES-256-GCM 加密存储，禁止云备份；仅直连 Garmin 官方域名。
- **🎨 原生体验与多语言**：Flexoki 浅苔绿自适应桌面图标（含 One UI 单色主题层与透明底纯白状态栏图标）、纯原生 Material 3 界面，自动适配简体中文、繁体中文与 English。

<details>
<summary>📋 查看支持的数据类型与运动类型映射清单（点击展开）</summary>

### 健康数据映射

| 数据项 | Health Connect 类型 | 三星健康读取支持 | 说明 |
| --- | --- | :---: | --- |
| 运动会话 | `ExerciseSessionRecord` | ✅ | 含准确本地时区偏移与稳定去重 ID |
| 运动卡路里 | `TotalCaloriesBurnedRecord` | ✅ | 与三星健康运动卡路里规范一致 |
| 运动距离 | `DistanceRecord` | ✅ | 来自 Garmin 活动摘要 |
| 心率曲线（运动 & 日常） | `HeartRateRecord` | ✅ | 运动来自 FIT 逐秒采样，日常来自 `dailyHeartRate` |
| 速度 / 配速 | `SpeedRecord` | ✅ | 来自 FIT `enhancedSpeed` / `speed` |
| 运动功率 | `PowerRecord` | ✅ | 来自 FIT `power` |
| GPS 轨迹 | `ExerciseRoute` | — | 户外运动自动提取 FIT GPS 坐标 |
| 睡眠与小睡 | `SleepSessionRecord` | ✅ | 含主睡眠、日间小睡与分期汇总备注 |
| 血氧（SpO2） | `OxygenSaturationRecord` | ✅ | 优先按小时均值，回退单次读数 |
| 体重与体脂 | `WeightRecord` / `BodyFatRecord` | ✅ | 自动按克 → 千克换算 |
| 每日步数 | `StepsRecord` | ❌（三星不读） | 写入 Health Connect 供其他支持读取步数的 App 使用 |

### 已匹配的运动类型

- **跑步**：户外跑步、越野跑、田径跑 → `RUNNING`；跑步机、室内跑 → `RUNNING_TREADMILL`
- **室内器械**：椭圆机 → `ELLIPTICAL`；力量训练 → `WEIGHTLIFTING`（对应三星健康「举重器械 / 负重训练」）；划船机 → `ROWING_MACHINE`；爬楼机 → `STAIR_CLIMBING_MACHINE`
- **骑行与游泳**：户外骑行（公路/山地/砾石等）→ `BIKING`；室内单车 → `BIKING_STATIONARY`；泳池游泳 → `SWIMMING_POOL`；公开水域游泳 → `SWIMMING_OPEN_WATER`
- **球类与其他**：羽毛球、网球、乒乓球、壁球、篮球、足球、排球、高尔夫、步行、徒步、划船、桨板/皮划艇、瑜伽、普拉提、HIIT/室内有氧、拳击、攀岩、滑雪、单板滑雪、滑冰/轮滑

</details>

---

## 🥣 使用指南

### 1. 下载安装

前往 [Releases](https://github.com/BowieHe/garmin-health-sync/releases/latest) 下载最新 APK 安装到手机（要求 Android 9.0+ 且设备支持 Health Connect；Android 14+ 系统已内置 Health Connect）。

### 2. 获取 Garmin Personal API Key

1. 登录国际版 [Garmin Connect Personal API Token 页面](https://connect.garmin.com/app/settings/personalApiToken)。
2. 生成个人 API Key（仅展示一次，请妥善保存，切勿泄露或提交到代码仓库）。
3. 打开 **Garmin Health Sync**，点击右上角 **⚙️ 设置 → Garmin Connect**（或直接点击首页同步图标）填入并加密保存 Key。

### 3. 配置 Health Connect 与三星健康权限

1. 在本 App **设置 → Health Connect** 中点击 **🔒 授权图标**，允许全部健康数据写入权限（已全部授权后会变为青色勾选图标）。
2. 打开 **三星健康 → 设置 → Health Connect → 应用权限 → 三星健康**，在 **「允许读取」** 中开启需要导入的数据：
   - **锻炼、消耗的总卡路里、距离、心率、速度、功率**
   - **睡眠、血氧、体重、体脂**
3. **三星健康必查项**（如发现写入成功但三星健康未读取，请核对以下 3 项）：
   - 开启 **三星健康 → 设置 → 与三星云同步**（港版/海外版机型在国内网络下可能需要代理才能正常连接三星云）；
   - 开启 **三星健康 → 设置 → 同意处理健康和健身数据**；
   - 三星健康只在**前台打开并下拉刷新**时拉取 Health Connect 数据，且受 Android Health Connect 平台规则限制仅读取**最近 30 天**内的数据（因此本 App 默认且最多同步最近 30 天）。

### 4. 手动同步与每日定时同步

- **手动同步**：点击首页卡片右侧的 **↻ 图标** 即可立刻同步；下方「最近同步」卡片点击可展开查看本次步数、运动与日常健康写入明细。
- **每日定时同步**：进入 **⚙️ 设置**：
  - 打开 **每日自动同步** 开关；
  - 在 **每日同步时间** 中默认已配置 **`10:00`**（适合睡醒后自动同步昨晚睡眠），**点击时间标签可直接修改**，点击右侧 **`+`** 可添加多个时段（最多 4 个，例如再加一个晚上运动后的 `21:00`）。

---

## 🛠️ 本地构建与 GitHub Release 自动打包

### 本地构建

需要 **JDK 21**（Gradle 运行时）与 **Android SDK 36**（字节码目标 Java 17）：

```bash
# 运行单元测试 + 构建 Debug 包
./gradlew :app:testDebugUnitTest :app:assembleDebug

# 构建 R8 压缩 Release 包（约 2.6 MB）
./gradlew :app:assembleRelease
```

### GitHub Actions 自动 Release 与签名

推送 `v*` 标签（如 `git tag -a v1.0.0 -m "Release v1.0.0" && git push origin v1.0.0`）或手动发布 Release 时，`.github/workflows/release.yml` 会自动执行单元测试、构建 APK、生成 `SHA256SUMS.txt` 与 Release Notes 并附挂至 Release。

<details>
<summary>🔑 配置正式签名密钥（推荐：保证后续版本可直接覆盖安装，点击展开）</summary>

1. 在本地免费生成自签名密钥库（无需真实个人信息，请妥善保管密码且切勿提交至 Git）：

```bash
keytool -genkeypair -v \
  -keystore ~/garmin-health-sync-release.jks \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -alias garmin-sync \
  -dname "CN=Garmin Health Sync, O=Personal, C=CN" \
  -storepass '你的强密码' \
  -keypass '你的强密码'

base64 -w 0 ~/garmin-health-sync-release.jks
```

2. 在仓库 **Settings → Secrets and variables → Actions** 中添加以下 4 个 Secret：
   - `ANDROID_KEYSTORE_BASE64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`

未配置上述 Secret 时，Workflow 会自动回退为构建可直接安装的 Debug APK。

</details>

---

## ⚠️ 说明与致谢

- 本项目面向个人自用，基于 [Garmin Connect Personal API](https://developer.garmin.com/gc-developer-program/personal/)（国际站，仅只读拉取）与 [Android Health Connect](https://developer.android.com/health-and-fitness/health-connect)。
- 界面配色采用 Steph Ango 的 [Flexoki](https://github.com/kepano/flexoki) 色板。
