# Garmin Health Sync

一个个人使用的 Kotlin Android 应用：从 Garmin Connect Personal API 读取最近 30 天内的运动与日常健康数据，写入 Android Health Connect，供三星健康等已授权应用读取。

## 已支持同步的数据

- **运动记录（含 FIT 详情）**：会话、总消耗卡路里（`TotalCaloriesBurnedRecord`）、距离、心率曲线、速度/配速、功率与 GPS 轨迹。支持跑步/越野跑、跑步机、椭圆机、力量训练（映射为举重器械）、羽毛球、游泳、骑行、步行、徒步、划船、瑜伽等常见类型。
- **日常健康**：睡眠（主睡眠与小睡）、日常/夜间心率、血氧（SpO2）、体重与体脂率、每日步数。
- **同步范围与节电策略**：受 Health Connect / 三星健康读取边界限制，默认且最多同步最近 30 天；增量同步自动跳过指纹未变化的已同步运动，并支持每日 09:00 左右自动同步（低电量不运行、6 小时内已手动同步则跳过）。

## 本地构建与测试

需要 JDK 21（Gradle 运行时）和 Android SDK 36，字节码目标为 Java 17：

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

正式压缩包（R8 压缩后约 2.6 MB）：

```sh
./gradlew :app:assembleRelease
```

## GitHub Release 自动打包与签名

发布 GitHub Release 时，`.github/workflows/release.yml` 会自动执行单元测试、构建 APK 并附加到 Release 页面。

在仓库 **Settings → Secrets and variables → Actions** 配置以下 4 个 Secret 后即可自动产出正式签名包（未配置时自动回退为可直接安装的 debug 包）：

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

## 设备使用步骤

1. 在 [Garmin Connect](https://connect.garmin.com/app/settings/personalApiToken) 创建 Personal API Key（本地通过 Android Keystore + AES-GCM 加密保存，不上传任何第三方服务器）。
2. 打开 App 授予 Health Connect 全部写入权限，输入 Key 并点击「立即同步」。
3. 在 **三星健康 → 设置 → Health Connect → 应用权限 → 三星健康** 中开启对应类型的**允许读取**权限，并确保三星健康设置中的「与三星云同步」和「同意处理健康和健身数据」已开启。

## 在线接口测试（可选）

真实 Garmin 接口测试默认跳过，仅在手动提供环境变量时运行：

```sh
GARMIN_LIVE_TEST=1 GARMIN_API_KEY=<your-key> ./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.data.garmin.PersonalApiLiveTest' --rerun-tasks
```
