# 臻 AI Android 安装说明（2026-11-24）

## 1. 产物

| 项 | 值 |
| --- | --- |
| 分支 | `feat/android-virtual-phone-parity-20261123` |
| 代码提交 | P0 `6ce1068`、`4faf933`；P1 `1ba807c`；UI `9397059`、`6ebf616`、`70062b3`、`1c54655`、`78efec4` |
| APK | `app/build/outputs/apk/debug/app-debug.apk` |
| 大小 | 约 328 MB |
| SHA-256 | `f65c74f620cf51758662b7d3499f0ec694fb0c8542399442067ac04083d8b769` |
| applicationId | `com.luma.local` |
| versionName | `0.11.3` |
| minSdk / targetSdk | 26 / 36 |
| 签名 | debug 签名，**仅用于验收，不是商店发布包** |

> 该 APK 含本地模型相关资源，体积较大；未构建 release（仓库未提供 release 签名配置），因此本轮不声称具备商店发布条件。

## 2. 环境准备

- macOS / Linux，安装 Android Platform Tools（`adb` 可用）。
- 测试机开启开发者选项与 USB 调试；首次连接执行 `adb devices` 并确认授权。
- 可用空间 ≥ 1 GB（APK 328 MB + 模型/朋友圈图片）。
- 建议准备一台 API 26 与一台 API 33+ 真机。

## 3. 安装 / 覆盖升级

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.luma.local/.MainActivity
```

覆盖安装（`-r`）用于验证旧数据/旧明文 Key 升级；**不要先卸载**，否则 DataStore 与 Keystore 数据会被清除，无法验证迁移。若签名冲突，先备份数据再卸载，并记录为环境问题。

## 4. 重新构建

依赖：JDK 21、Android SDK（`ANDROID_HOME` 指向本机 SDK）、Gradle 8.13（仓库无 wrapper）。

```bash
export JAVA_HOME="$HOME/.dsh/toolchain/jdk-21.0.13.1+2/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"

~/.dsh/toolchain/gradle-8.13/bin/gradle :app:testDebugUnitTest --console=plain
~/.dsh/toolchain/gradle-8.13/bin/gradle :app:lintDebug --console=plain
~/.dsh/toolchain/gradle-8.13/bin/gradle :app:assembleDebug --console=plain
```

APK 路径固定为 `app/build/outputs/apk/debug/app-debug.apk`。构建后重新计算 SHA-256：

```bash
shasum -a 256 app/build/outputs/apk/debug/app-debug.apk
```

## 5. 验收数据准备

- 朋友圈测试 ZIP：见 `docs/android-device-acceptance-matrix-20261124.md` §5；测试包只放在测试机，不导入真实数据。
- 凭据升级：先安装含明文 Key 的旧构建，配置 2 个 profile + 1 个连接，再覆盖安装本轮 APK。
- 局域网 HTTP：准备 `http://192.168.x.x:8080/v1`；不要用公网 HTTP 做"应该被拒绝"之外的测试。

## 6. 日志与数据取证（debug 包）

```bash
adb logcat -d > logcat.txt
adb shell run-as com.luma.local ls -l files/datastore files/moments
adb shell run-as com.luma.local cat files/datastore/*.preferences_pb > prefs.bin
```

`prefs.bin` 为二进制，可用字符串检索确认不含 `sk-` 明文；**不要把含密钥的原始文件上传到公开 Issue**。

## 7. 卸载与回滚

```bash
adb uninstall com.luma.local
```

回滚到旧版需卸载后安装旧 APK；这会清空应用数据。验收前请先在应用内导出需要保留的数据。

## 8. 已知限制

- 无 release 签名与混淆配置，debug APK 不可直接上架。
- 当前本机无真机 / `adb` 设备，安装与硬件侧项目未实测；UI 视觉已由用户在 Pixel 9 Pro API 36 模拟器验收。
- Lint 0 errors，但仍有 92 warnings / 15 hints（均非阻断）。
