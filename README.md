# SimTile

ColorOS 16 / Android 8.0+ 控制中心双 SIM 卡开关磁贴。通过 Shizuku 免 Root 调用系统 `ISub` 服务，实现 SIM 1 / SIM 2 一键启用或禁用。

- 包名：`com.ziang.simtile`
- 当前版本：v1.0（versionCode 1）
- [下载 APK](https://github.com/ziangxo/SimTile/releases/latest)

## 功能

- 两个 Quick Settings Tile：SIM 1（卡槽 0）、SIM 2（卡槽 1）。
- 状态读取用公开 API：`TelephonyManager.getSimState()` + `SubscriptionManager`，不依赖隐藏接口。
- 切换通过 Shizuku 提权后的 `ISub.setUiccApplicationsEnabled`（事务码 46）执行。
- 禁用后的 subId 用 SharedPreferences 持久化缓存，避免重启后找不到订阅。
- Shizuku 授权状态同步有延迟，App 和磁贴服务都用轮询兜底，授权生效后自动刷新。
- 设置页集中引导电话权限、修改系统设置、后台弹出界面、Shizuku 授权。
- 亮/暗两态共用同一个图标资源，规避 ColorOS SystemUI 的图标位图缓存。

## 安装

1. 从 [Releases](https://github.com/ziangxo/SimTile/releases) 下载 `SimTile-v1.0.apk`。
2. 安装到手机。包名是 `com.ziang.simtile`，与旧占位包名 `com.example.simtile` 不同，属于全新安装。
3. 打开 App，授予电话权限并授权 Shizuku。
4. ColorOS 建议同时开启「修改系统设置」和「后台弹出界面」权限。
5. 下拉状态栏进入控制中心 → 编辑/铅笔 → 更多磁贴 → 添加「SIM 1」「SIM 2」。

APK 使用 Android 默认 debug 密钥签名；后续升级请保持同一签名，否则 Android 会拒绝覆盖安装。

## 构建

仓库未包含 Gradle Wrapper，请使用本机 Gradle 8.7。

```powershell
# 配置 local.properties：sdk.dir=<你的 Android SDK 路径>
# JDK 17+ 均可，本机用 JDK 21 验证通过
gradle assembleRelease --no-daemon
```

产物：`app/build/outputs/apk/release/app-release.apk`

`settings.gradle.kts` 中阿里云镜像排在 `google()` / `mavenCentral()` 前面，方便国内网络构建。

## 技术说明

### 为什么必须走 Shizuku

普通 App 直接对 `isub` binder 调用 `transact()` 会抛 `SecurityException: does not have READ_PRIVILEGED_PHONE_STATE`。必须把原始 binder 包成 `ShizukuBinderWrapper`，由 Shizuku 的 root 进程代为执行。

```kotlin
val raw = SystemServiceHelper.getSystemService("isub")
val binder = ShizukuBinderWrapper(raw)
```

### 事务码

`SimController` 使用 AOSP `ISub.aidl` 的方法顺序：

| 事务码 | 方法 |
| --- | --- |
| 1 | `getAllSubInfoList(String, String)` |
| 41 | `isSubscriptionEnabled(int)` |
| 42 | `getEnabledSubscriptionId(int)` |
| 45 | `canDisablePhysicalSubscription()` |
| 46 | `setUiccApplicationsEnabled(boolean, int)` |

曾尝试通过反射读取 `TRANSACTION_xxx` 常量来自动适配 ColorOS 定制接口，但 Android 16 hiddenapi 会拦截该反射，因此改用 AOSP 固定值。厂商若改动 `ISub` 方法顺序，需要重新核对事务码。

### subId 缓存

禁用 SIM 后 `activeSubscriptionInfoList` 不再包含该卡，普通 App 又拿不到 `READ_PRIVILEGED_PHONE_STATE`，无法直接读取全部订阅。因此首次启用时把 `subid_0` / `subid_1` 写入 `SharedPreferences`，禁用后从缓存恢复。

### 图标缓存坑

ColorOS SystemUI 会缓存磁贴图标位图。只改 `ic_sim_off.xml` 的 pathData 但资源 ID 不变时，熄灭态仍显示旧图标。最终让亮/暗两态共用 `R.drawable.ic_sim_on`，状态区分交给系统按 `STATE_ACTIVE` / `STATE_INACTIVE` 着色。

## 已知限制

- 需要 Shizuku 服务常驻并已授权；反复 `force-stop` 本 App 可能导致 Shizuku 授权丢失，需要重新点「授权 Shizuku」。
- 撤销 Shizuku 授权后重新授权的实时刷新，建议自行复测一遍。
- 仅在 ColorOS 16 / Android 16（PKR110）真机验证过一次完整切换链路；其他厂商 ROM 的 `ISub` 接口可能不同。
- 启用/禁用 SIM 会影响蜂窝网络，请确保了解后果后再使用。

## 源码结构

```text
app/src/main/java/com/ziang/simtile/
├── MainActivity.kt          主页：状态、授权、入口
├── SettingsActivity.kt      权限引导页
├── SimController.kt         状态读取、subId 缓存、ISub 切换
├── BaseSimTileService.kt    磁贴公共逻辑
├── Sim1TileService.kt       SIM 1 磁贴
├── Sim2TileService.kt       SIM 2 磁贴
├── SimTileApp.kt            Shizuku 授权监听与磁贴刷新
└── Ui.kt                    纯代码绘制的卡片/徽章/按钮
```
