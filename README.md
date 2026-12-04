# 喵驻 (MeowDaemon)

面向 Android 调试机的轻量级常驻守护工具，基于 **Root + LSPosed** 实现系统级无感 Hook，无需 App 常驻后台即可维持设备在线、保护电池寿命并快速管理无线调试。

---

## 核心功能

### 1. 防休眠锁屏与「伪息屏」
- **禁止自动休眠与锁屏**：在 `system_server` 内拦截超时熄屏（`PowerManagerService.goToSleepInternal`）与锁屏触发（`KeyguardServiceDelegate`），保持调试机长亮不锁屏。
- **物理面板伪息屏**：接管电源键短按或通过快捷磁贴/应用内按钮切换伪息屏，调用底层 `SurfaceControl` / `DisplayControl` 关闭物理屏幕供电，同时保持系统交互态与后台服务正常运行。

### 2. 无感电量区间保护
- **滞回区间控电**：支持自定义电量上下限（默认 **60% - 80%**，下限范围 `10% - 95%`，上限不低于下限 `+5%`），达到上限自动停充、低于下限恢复充电，避免长期插电导致电池鼓包或频繁启停。
- **无后台 Hook 模式**：在 `BatteryService` 中直接监听电量变化并读写硬件控电节点，无需前台服务或常驻通知栏。
- **常见控电节点自动探测**：
  - `/sys/class/power_supply/battery/input_suspend`
  - `/sys/class/power_supply/battery/battery_charging_enabled`
  - `/sys/class/power_supply/battery/charging_enabled`
- **SELinux 自动放行与持久化**：兼容 `Magisk (magiskpolicy)`、`KernelSU (ksud)` 与 `APatch (apd)`，一键为 `system_server` 授予控电节点读写权限，并将策略持久化至 `/data/adb/service.d/meow_daemon_sepolicy.sh`，控电配置保存于 `/data/system/meow_daemon/charge.conf`。

### 3. 一键远程 ADB 调试
- 通过 Root 权限快速开关网络 ADB（设置 `service.adb.tcp.port`，默认端口 `5555` 并重启 `adbd`）。
- 自动识别设备当前局域网 IPv4 地址（优先 `wlan` / `eth` 接口），方便直接执行 `adb connect <IP>:5555`。

### 4. 快捷设置磁贴
- **伪息屏**（`FakeScreenTileService`）：下拉状态栏一键进入或退出伪息屏。
- **远程 ADB**（`RemoteAdbTileService`）：下拉状态栏一键启停远程 ADB 调试。

---

## 环境要求

- **系统版本**：Android 8.0（API 26）及以上（适配至 Android 15+）
- **Root 权限**：Magisk / KernelSU / APatch
- **Xposed 框架**：LSPosed（`xposedminversion >= 93`）

---

## 使用指南

1. 安装 **喵驻 (MeowDaemon)** APK。
2. 打开 **LSPosed** 管理器，启用「喵驻」模块，作用域勾选 **系统框架 (`android`)**（默认已通过 `xposedscope` 声明）。
3. 重启设备使模块在 `system_server` 中生效。
4. 打开喵驻 App 并授予 **Root 权限**：
   - 在顶部环境状态卡片中确认模块激活状态与控电节点探测结果，点击刷新放行图标以应用 SELinux 策略并写入开机脚本；
   - 按需开启 **防休眠锁屏**、**电源键伪息屏**、**电量区间保护** 与 **远程 ADB**；
   - 可在系统快捷设置面板中添加 **伪息屏** 和 **远程 ADB** 磁贴以便日常快速操作。

---

## 本地构建

### 环境依赖
- JDK 17
- Android SDK（`compileSdk = 35`）

### 构建命令

```bash
# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK（未配置正式签名时可回退至调试签名）
./gradlew assembleRelease -PfallbackDebugSigning=true
```

如需使用正式密钥签名 Release 包，可配置以下环境变量：
- `RELEASE_STORE_FILE`：密钥库文件路径
- `RELEASE_STORE_PASSWORD`：密钥库密码
- `RELEASE_KEY_ALIAS`：密钥别名
- `RELEASE_KEY_PASSWORD`：密钥密码

---

## 自动发布 (CI)

仓库已配置 GitHub Actions 工作流（`.github/workflows/release.yml`）：
- 当 `main` 分支中 `app/build.gradle.kts` 的 `versionName` 发生更新，或推送 `v*` 标签（以及手动触发 `workflow_dispatch`）时，将自动执行 Release 构建（已开启 R8 代码与资源压缩）并发布 GitHub Release。
- 若仓库 Secrets 中配置了 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`，将自动使用正式密钥签名；否则回退为调试签名打包。

---

## 目录结构

```text
app/src/main/java/com/xg/meowdaemon/
├── MainActivity.kt                  # Material 3 主界面与配置交互
├── MeowApp.kt                       # Application 入口
├── common/
│   ├── DaemonContract.kt            # 广播 Action、偏好键与默认参数常量
│   └── DaemonPrefs.kt               # 配置持久化与 system_server 广播同步
├── root/
│   ├── ChargeController.kt          # sysfs 控电节点探测与滞回控制
│   ├── RemoteAdbController.kt       # 远程 ADB 开关与局域网 IP 获取
│   ├── RootShell.kt                 # Root Shell 命令执行封装
│   └── SeLinuxPolicyHelper.kt       # SELinux 动态放行与开机脚本生成
├── tile/
│   ├── FakeScreenTileService.kt     # 伪息屏快捷设置磁贴
│   └── RemoteAdbTileService.kt      # 远程 ADB 快捷设置磁贴
├── ui/theme/
│   └── Theme.kt                     # Material 3 主题与色彩配置
└── xposed/
    ├── BatteryHook.kt               # system_server 电量监听与无感控电
    ├── DisplayPowerHelper.kt        # 物理屏幕电源模式控制
    └── MeowXposedEntry.kt           # LSPosed 模块入口（防休眠/锁屏/伪息屏）
```
