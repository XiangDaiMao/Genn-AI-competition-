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
git clone https://github.com/XiangDaiMao/222.git
cd 222 && git lfs pull        # LFS 大文件（普通话识别模型等），必须确认已展开
```

- Android：JDK 21 + Gradle 8.14.3 + SDK 36，`gradle :app:assembleDebug :app:testDebugUnitTest`。
- iOS：Xcode 27.2 + CMake，`sh ios/scripts/verify.sh` 后用 xcodebuild 跑模拟器测试。详见 [docs/BUILD_AND_TEST.md](docs/BUILD_AND_TEST.md)。

## 自动备份

本机 launchd 任务 `com.lumalocal.autobackup` 每 5 分钟将工作区改动自动 commit 并推送到 `ios/native-port`（提交信息含 `chore(auto-backup)` 可识别）。日志：`~/.lumalocal-backup/lumalocal-backup.log`。人工提交为准，自动备份是兜底。
