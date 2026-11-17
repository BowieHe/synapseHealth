# Garmin Health Sync

一个个人使用的 Kotlin Android 应用：从 Garmin Connect Personal API 读取数据，并写入 Android Health Connect，供获得用户授权的应用读取。

**当前状态：开发中。** 目前只实现步数；睡眠、心率、HRV、体重、饮水和运动等类型尚未实现。尚未在 Samsung S24 Ultra 上验证完整链路，不能保证 Samsung Health 会显示所有写入的记录。

## 构建

需要 JDK 21（Gradle 运行时）和 Android SDK 36。Java/Kotlin 字节码目标为 17。设置 `JAVA_HOME` 和 `ANDROID_HOME` 后执行：

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Debug APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。发行版使用代码和资源压缩，但默认没有配置发布签名：

```sh
./gradlew :app:assembleRelease
```

## 设备设置

1. 在 [Garmin Connect](https://connect.garmin.com/app/settings/personalApiToken) 创建 Personal API Key。不要将 key 提交到 Git、放入构建配置或通过聊天发送。
2. 在 App 中授权 Health Connect 的步数写入权限。需要 Android 支持 Health Connect；旧版 Android 可能需要安装 Health Connect。
3. 点击“立即同步”；首次使用时在弹窗中输入并保存 key。可选择开启每日后台同步，后台执行时间由 Android 决定，不保证每天固定时刻运行。
4. 在 Samsung Health 的 Health Connect 设置中授权读取相应数据。是否显示取决于 Samsung Health 的支持、设置和权限。

当前首次同步默认从手机本地日期的一年前开始，以最多 28 天为一段回填至当天；失败后会从已成功写入的位置继续。旧版断点早于一年前时，从新起点开始，但不会删除以前已写入的记录。完成后刷新最近三天，包含当天截至同步时刻的步数。历史数据按同步时手机的时区解释；跨时区历史可能不准确。

## 密钥与测试

Android 端通过 Android Keystore 和 AES-GCM 加密保存 key，禁用应用备份。仓库忽略 `.env` 和 `.evn` 文件；这些文件仍是本机明文，应限制读取权限。

真实 Garmin 接口测试默认跳过。将 `GARMIN_API_KEY` 放入测试进程的环境变量，并设置 `GARMIN_LIVE_TEST=1` 后运行：

```sh
./gradlew :app:testDebugUnitTest --tests 'dev.garminhealthsync.data.garmin.PersonalApiLiveTest' --rerun-tasks
```

测试只读取 Garmin 数据，不写入 Health Connect；不要将真实 key 放到命令行参数中。设备测试和其他待审查问题见 [审查事项](docs/review-notes.md)。