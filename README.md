# LumaLocal

双平台 AI 陪伴应用：多角色聊天、身份系统、朋友圈社交、本地 AI 推理（llama.cpp / GGUF / LiteRT-LM）与云端 API 双通道、离线语音通话。

- **Android**（`app/`，Kotlin + Jetpack Compose）：v0.11.3 已验收基线，功能完整。
- **iOS**（`ios/`，Swift/SwiftUI 原生移植）：持续开发中，功能完成度见 [docs/FEATURE_MATRIX.md](docs/FEATURE_MATRIX.md)。目标是对齐 Android 的实际行为（文案、提示词、下载、会员规则逐项对齐），不是跨端共享代码。

## 新开发者 / 新 AI 从这里开始

1. **[docs/HANDOFF.md](docs/HANDOFF.md)** — AI 接力文档：当前目标、正在改什么、下一步三个任务、如何继续工作。**先读这个。**
2. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — 双端架构、数据存储、推理与云端调用路径。
3. [docs/BUILD_AND_TEST.md](docs/BUILD_AND_TEST.md) — 构建、测试、从全新 Mac 恢复环境。
4. [docs/KNOWN_ISSUES.md](docs/KNOWN_ISSUES.md) — 已知问题与已试无效的方案（避免重复踩坑）。

补充背景文档：

| 文档 | 内容 |
| --- | --- |
| [HANDOFF.md](HANDOFF.md)（根目录） | Android v0.11.3 交接基线 + Android 在线下载页改版需求 |
| [ios/ANDROID-PARITY-HANDOFF.md](ios/ANDROID-PARITY-HANDOFF.md) | iOS 移植全量进度与验收证据索引 |
| [ios/README.md](ios/README.md) | iOS 工程说明与历史验收记录 |
| 《下一步开发提示词.md》（根目录） | 第一/二批次任务书 |

## 快速拉取与构建

```sh
git lfs install
git clone https://github.com/XiangDaiMao/Genn-AI-competition-.git
cd Genn-AI-competition- && git lfs pull        # LFS 大文件（普通话识别模型等），必须确认已展开
```

- Android：JDK 21 + Gradle 8.14.3 + SDK 36，`gradle :app:assembleDebug :app:testDebugUnitTest`。
- iOS：Xcode 27.2 + CMake，`sh ios/scripts/verify.sh` 后用 xcodebuild 跑模拟器测试。详见 [docs/BUILD_AND_TEST.md](docs/BUILD_AND_TEST.md)。

## 竞赛版（挑战杯 2027）

同一仓库上的竞赛版，定位「面向移动终端的隐私保护型端云协同多模型智能体平台」：在保留完整工程的前提下隐藏恋爱陪伴类入口，新增国产模型适配、端云协同路由与出云脱敏、云端工具调用智能体、本地推理加载保护与实验采集。设计与边界见 [docs/competition/README.md](docs/competition/README.md)。

| 端 | 产物 | 构建命令 |
| --- | --- | --- |
| Android | `app-competition-debug.apk`，包名 `com.luma.local.competition` | `gradle :app:assembleCompetitionDebug` |
| iOS | target / scheme `LumaLocalCompetition`，应用名「Genn AI 竞赛版」 | 见下方命令 |

```sh
# iOS 竞赛版：与标准版 LumaLocal 共用全部源码，靠 COMPETITION_EDITION 编译条件切换版本行为
xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocalCompetition \
  -destination 'generic/platform=iOS Simulator' ARCHS=arm64 CODE_SIGNING_ALLOWED=NO build

# 装到模拟器运行（先 xcrun simctl list devices available 取目标 UDID）
APP="$(xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocalCompetition \
  -destination 'generic/platform=iOS Simulator' ARCHS=arm64 CODE_SIGNING_ALLOWED=NO -showBuildSettings \
  | awk '/ BUILT_PRODUCTS_DIR/{print $3}')/LumaLocalCompetition.app"
xcrun simctl install <UDID> "$APP"
xcrun simctl launch <UDID> "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleIdentifier' "$APP/Info.plist")"
```

- 预编译的 `ios/Frameworks/*.xcframework` 只含 arm64，构建时必须加 `ARCHS=arm64`，否则 x86_64 模拟器会在链接阶段失败。
- 标准版仍用 scheme `LumaLocal`（`COMPETITION_EDITION` 未定义，行为与原版一致）。

## 自动备份

本机 launchd 任务 `com.lumalocal.autobackup` 每 5 分钟将工作区改动自动 commit 并推送到 `ios/native-port`（提交信息含 `chore(auto-backup)` 可识别）。日志：`~/.lumalocal-backup/lumalocal-backup.log`。人工提交为准，自动备份是兜底。
