# LumaLocal / Genn AI 零成本交接卡（NEXT-AGENT-HANDOFF）

> **给下一个接手模型的首屏指令：请直接读取本文件与 `ios/LIVE-ACTIVITY-HANDOFF.md`、`ios/DESIGN-GUIDELINES.md`，无需重新排查目录分叉、Xcode 环境或模拟器配置，直接进入开发模式。**

---

## 1. 唯一权威工作区与 Git 状态（严禁走错目录）

- **唯一权威仓库路径**：`/Users/geekaca-rental/Documents/Codex/2026-11-15/jian-c/work/LumaLocal`
- **当前工作分支**：`ios/native-port`
- **禁区警告**：
  1. **严禁**使用 `/Users/geekaca-rental/WorkBuddy/2026-11-15-14-26-40/LumaLocal`（该目录是早期其它 Agent 误切目录产生的废弃副本，其有效改动早已合并回当前权威仓库）。
  2. **严禁**在命令行访问 `~/Desktop` 或 `~/Downloads`（会触发 macOS TCC 权限弹窗导致命令永久挂起）；临时文件一律放 `/tmp` 或仓库内 `build/`。
  3. **严禁**在 `ios/` 下无过滤直接 `grep -R`（会扫进 `ios/Frameworks/*.xcframework` 二进制大文件导致卡死，必须加 `--exclude-dir=Frameworks`）。
  4. **严禁**把未跟踪的 `app/` 或 `ios/AppTests/Fixtures/*.wav|*.zip` 提交进 Git。

---

## 2. 已完成的开发基线（100% 绿灯）

截至 2026-11-16，Android 端全部业务模块及 iOS 原生增强（Genn AI 视觉升级、灵动岛 Live Activity、后台生成续航、官方模型思考开关）均已 100% 落地：

| 模块 | 关键文件 | 状态 |
| --- | --- | --- |
| 任务 1：iPhone 系统电话风格全屏语音通话 + 键盘文字回退 | `ios/LumaLocal/Voice/VoiceCallScreen.swift`, `VoiceCallState.swift`, `VoiceAVFCatchException.m` | ✅ 已完成 |
| 任务 2：深度思考与官方供应商思考摘要（DeepSeek `reasoning_content` / Claude 自适应思考摘要 + 设置页开关） | `ios/LumaLocal/ChatModels.swift`, `CloudChat.swift`, `ChatStore.swift`, `UI/Chat/MessageBubble.swift` | ✅ 已完成 |
| 任务 3：原生信息风格聊天界面 + 聊天壁纸选择 + 照片堆叠相册 + 消息表情回应 | `ios/LumaLocal/UI/Chat/ChatScreen.swift`, `ChatWallpaperViews.swift`, `PhotoStackView.swift`, `Theme/ChatAppearance.swift` | ✅ 已完成 |
| 任务 4：朋友圈角色自动点赞（`roleLikes`）与评论联动 | `ios/LumaLocal/Moments/Moment.swift`, `MomentsStore.swift`, `UI/Moments/MomentsScreen.swift` | ✅ 已完成 |
| 任务 5：灵动岛与锁屏 Live Activity + 后台任务续航（`beginBackgroundTask`） | `ios/LumaLocal/LiveActivity/ChatGenerationActivity.swift`, `ChatGenerationAttributes.swift`, `ios/GennLiveActivity/GennLiveActivity.swift` | ✅ 已完成 |
| 任务 6：AI 主动来电 / 固定时间与云端 AI 来电规划 / 全屏来电预览与接听 | `ios/LumaLocal/Incoming/IncomingCallModels.swift`, `UI/Incoming/IncomingCallScreens.swift`, `ChatStore.swift` | ✅ 已完成 |
| 生态扩展：Siri / App Intents + Apple Watch 配套端 + 世界观记忆迁移 | `ios/LumaLocal/Siri/RoleMessagingIntents.swift`, `Watch/`, `Memory/MemoryModels.swift` | ✅ 已完成 |
| 批次 A：本地模型 Token 用量统计（IOS-QA-11）+ 全量 ZIP 备份恢复 + 世界观角色关系图谱与群组（IOS-QA-09/10） | `LocalTokenUsage.swift`, `StoryWorldRelations.swift`, `Moments/FullBackup.swift`, `UI/Moments/StoryWorldViews.swift`, `UI/Models/LocalModelsScreen.swift`, `UI/Moments/MomentBackupScreen.swift` | ✅ 已完成 |
| 批次 B：上下文「帮助我回复」（IOS-QA-24）+ 自定义地点卡片（IOS-QA-25）+ 续火花与脑控（IOS-QA-26）+ 思维连接（IOS-QA-27） | `ChatInteractiveFeatures.swift`, `ChatModels.swift`, `ChatStore.swift`, `UI/Chat/ChatComposer.swift`, `UI/Chat/ChatScreen.swift`, `UI/Chat/MessageBubble.swift`, `LumaLocalApp.swift` | ✅ 已完成（代码+逻辑单测+Release IPA；待模拟器 XCTest 回跑） |
| 批次 C1：多角色 AI 群聊（IOS-QA-28） | `GroupChatModels.swift`, `UI/Chat/GroupChatScreen.swift`, `UI/Chat/ConversationListScreen.swift`, `ChatStore.swift`, `ChatModels.swift` | ✅ 已完成（代码+逻辑单测+Release IPA；待模拟器 XCTest 回跑） |
| 批次 C2：角色详情「TA 的手机」虚拟手机系统（IOS-QA-29～31：短信/二手/备忘录） | `VirtualPhoneModels.swift`, `UI/Personas/VirtualPhoneScreens.swift`, `UI/Chat/ChatScreen.swift`, `UI/Personas/PersonaEditor.swift`, `ChatStore.swift`, `ChatModels.swift` | ✅ 已完成（代码+逻辑单测+Release IPA；待模拟器 XCTest 回跑） |
| 批次 D：模型断网容错重试（IOS-QA-02）、英语语音镜像源（IOS-QA-03）、统一选模菜单（IOS-QA-19）、占卜设置入口（IOS-QA-23）与全量备份补全 | `ModelDownload.swift`, `VoiceModelStore.swift`, `UI/Models/LocalModelsScreen.swift`, `UI/Chat/ChatScreen.swift`, `Moments/FullBackup.swift`, `LumaLocalApp.swift` | ✅ 已完成（代码+逻辑单测+Release IPA） |
| 批次 E（1150）：朋友圈角色自动点赞策略（IOS-QA-22 §5）、设置页统一身份与外观切换（IOS-QA-14/21）、聊天顶部深度思考状态条与首页列表底边距修复（K15） | `Moments/Moment.swift`, `Moments/MomentsStore.swift`, `UI/Moments/MomentComposer.swift`, `UI/Chat/ChatScreen.swift`, `UI/Chat/ConversationListScreen.swift`, `LumaLocalApp.swift` | ✅ 已完成（代码+逻辑单测+Release IPA `1150.ipa`） |

- **当前验证基线**：
  - `python3 ios/scripts/add_sources.py --check`：`OK: 65 sources registered, 0 missing`
  - `sh ios/scripts/verify.sh`：**126 / 126 项离线逻辑测试全部通过**
  - `LumaLocalTests`（模拟器 XCTest 全量回归）：**91 项（85 passed, 6 skipped, 0 failed）全部通过**（含批次 A/B/C 全部新增集成测试）
  - Release arm64 设备包（`generic/platform=iOS`, `CODE_SIGNING_ALLOWED=NO`）：编译通过并打包 `.ipa`（桌面已输出最新 [1150.ipa](file:///Users/geekaca-rental/Desktop/1150.ipa)）
- **详细规范文档**：
  - Live Activity 与思考开关交接文档：`ios/LIVE-ACTIVITY-HANDOFF.md`
  - iOS 界面设计指南：`ios/DESIGN-GUIDELINES.md`
  - 架构与任务验收手册：`ios/ANDROID-PARITY-HANDOFF.md`
  - 双端功能对齐矩阵：`docs/ANDROID-IOS-FEATURE-DIFF.md`

---

## 3. 工程铁律（修改代码必看）

1. **新增/删除 Swift 源文件**：
   - 主 Target 源文件在 `ios/scripts/add_sources.py` 的 `PLANNED_SOURCES` 列表中添加相对路径，然后执行 `python3 ios/scripts/add_sources.py`。
   - 若新增的是纯 Foundation 模型/逻辑文件，同步加入 `ios/scripts/verify.sh` 的 `swiftc` 编译列表中。
2. **Git Commit 签名规范**：
   - 每次 `git commit` 的提交信息**最后一行必须独立一行**写明真实模型名与北京时间：
     `<真实模型名> 于 YYYY 年 M 月 D 日 北京时间 上午/下午 H 时 mm 分`

---

## 4. 常用一键命令速查（直接复制执行）

- **秒级跑纯逻辑测试（最快，耗时约 5 秒）**：
  ```bash
  sh ios/scripts/verify.sh
  ```
- **检查 Xcode 工程源文件注册完整性**：
  ```bash
  python3 ios/scripts/add_sources.py --check
  ```
- **跑全量单元测试（`LumaLocalTests`）**：
  ```bash
  DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer xcodebuild \
    -project ios/LumaLocal.xcodeproj \
    -scheme LumaLocal \
    -configuration Debug \
    -destination 'platform=iOS Simulator,id=0CF1FE8B-EBF0-4330-A578-67900FF33706' \
    -derivedDataPath ../DerivedData \
    -parallel-testing-enabled NO \
    CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- OTHER_SWIFT_FLAGS=-disable-sandbox \
    -only-testing:LumaLocalTests test
  ```
- **已就绪的模拟器设备 ID**：
  - `LumaLocal Siri QA`（主测试机，含预置模型与数据）：`0CF1FE8B-EBF0-4330-A578-67900FF33706`
  - `iPhone 18 Pro Max`：`48A38D54-1010-4308-A600-D77FC3886F4B`
  - `Apple Watch Series 12 (46mm)`：`144EFCFF-28E8-4BA9-BD68-192FCA3FA1FF`
  - Apple 模拟器前台窗口程序：`/Applications/Xcode.app/Contents/Applications/DeviceHub.app`
  - Android 模拟器：`emulator-5554`（AVD `pixel6_api34`，`adb` 路径：`/Users/geekaca-rental/Library/Android/sdk/platform-tools/adb`）
- **离线交付物路径**：
  - 全历史 Git 归档包：`build/LumaLocal-ios-native-port-20261116.bundle`
  - 未签名 Release IPA：`build/LumaLocal-unsigned.ipa`
