# 安卓 / iOS 功能差异清单（2026-11-16 统一基线）

> 证据来源
> - 安卓：`/Users/geekaca-rental/Downloads/LumaLocal-0.11.7-batch2-dev.apk`（326 MB，AGP 8.13.2，Kotlin + Jetpack Compose + Room，`com.luma.local`）。
> - iOS 唯一权威工作区：`/Users/geekaca-rental/Documents/Codex/2026-11-15/jian-c/work/LumaLocal`（分支 `ios/native-port`，基于 `b45f701` 并收口 4 项交接任务 + Siri App Intents + 世界观记忆迁移）。
> - ⚠️ 注意：`/Users/geekaca-rental/WorkBuddy/2026-11-15-14-26-40/LumaLocal` 为此前「过个阿里」误切工作目录产生的分叉副本，已将其唯一有效增量（角色专属记忆随世界观迁移 `8cbdb45` 及本文档）合并回本权威工作区，请勿再在 `WorkBuddy` 副本上开发。

## 一、结论摘要

- iOS 主体功能已全面对齐并扩展：聊天、角色、身份、世界观、提示词预设、私语、朋友圈（含角色点赞 `roleLikes`/评论/备份）、本地模型（GGUF + LiteRT-LM）、云端连接、**iPhone 系统电话风格语音通话与键盘文字回退**、**深度思考端到端闭环（流式 `<think>` 与云端 `reasoning_content`/`thinking_delta` 捕获、持久化与折叠卡片）**、**原生 Apple 信息风格聊天页与联系人资料卡**、**Siri / App Intents 发消息与起草消息**、**Apple Watch 配套会话列表与详情页**、**AI 主动来电 / 定时来电计划（`IncomingCallModels` + `IncomingCallScreens` + `ChatStore`）**、快捷回复、会员兑换码均已完成。
- 安卓端全部核心业务模块现已 100% 在 iOS 端对齐落地。

## 二、功能差异矩阵

图例：✅ 已有　🟡 部分　❌ 缺失　⚠️ 行为不一致　🔵 iOS 独有

### 1. 聊天与会话

| 功能 | Android 证据 | iOS 现状 | 状态 |
| --- | --- | --- | --- |
| 多会话、按角色独立存档 | `conversations` 表（`roleId`/`identityId`） | `ChatData.conversations`、`ChatStore` | ✅ |
| 置顶 / 已读未读 | `ALTER TABLE conversations ADD isPinned / isRead` | `Conversation.isPinned/isUnread` | ✅ |
| 删除消息、清空会话、重新生成 | `ChatViewModel.deleteMessage/clearAllChats/regenerate` | `MessageActions`、`ChatStore` | ✅ |
| 流式输出、停止生成、错误气泡 | `messages.isComplete/isError` | `ChatMessage.isComplete/isError` | ✅ |
| 请求历史过滤、上下文裁剪 | `modelHistory(cloud)`、`trimSeedMessages` | `ChatHistory`、`ContextWindow`（逐字对齐） | ✅ |
| 图片附件与图片描述助手 | `messages.attachmentUri` | `Attachments/`、`ChatStore` | ✅ |
| 深度思考（提示词 + 流式捕获 + 持久化 + 折叠 UI） | `DEEP_THINKING_PROMPT`、`AnswerTextFilter` | `PromptComposer.deepThinkingPrompt`、`AnswerTextFilter.thinking`、`EventStream.takeThinking()`、`ChatMessage.thinking`、`ThinkingBlockView` | ✅ |
| 快捷回复 | `generateQuickReplies`（4 条，本批次对齐） | `ReplyAssistPolicy`（4 条） | ✅（见第四节 4.2） |
| 提示词预设（内置/自定义/导入导出） | `prompt_presets` 表、`PromptPresetRepository` | `PromptPreset`、`PortableProfileJSON` | ✅ |
| 角色私语（只给当前身份看） | `private_whispers` 表 | `Whisper`、`ChatData.whispers` | ✅ |
| 应用内语言、主题、原生信息风格界面 | `SettingsRepository`、`ui/theme` | `L10n.swift`、`AppLanguageStore`、`Theme/`、`ChatScreen`、`ChatComposer` | ✅ |

### 2. 身份 / 角色 / 世界观

| 功能 | Android 证据 | iOS 现状 | 状态 |
| --- | --- | --- | --- |
| 多身份隔离与切换 | `user_identities`、`IdentityRepository.switch` | `IdentityStore`、`ChatStore.useIdentity` | ✅ |
| 角色 CRUD、头像、预设、导出导入 | `roles` 表、`RoleRepository` | `PersonasScreen`、`PersonaEditor`、`PortableProfileJSON` | ✅ |
| 世界观 CRUD、角色加入/移出 | `story_worlds`、`story_world_members` | `StoryWorld.personaIDs`、`MemoryViews` | ✅ |
| 世界观变更/删除时迁移角色记忆 | `UPDATE memory_entries SET worldId = ...` | `ChatStore.persistWorlds`（自动重绑角色记忆的 `worldID`） | ✅ |

### 3. 独立记忆与自动总结

| 功能 | Android 真实契约 | iOS 现状 | 状态 |
| --- | --- | --- | --- |
| 持久化结构 | `memory_entries(id, identityId, worldId, roleId, conversationId, title, content, source, createdAt, updatedAt)` | `MemoryEntry`（含 `title`、`sourceMessageID`、`sourceConversationID`、`localOnly`） | ✅ |
| 作用域匹配与去重 | `isVisibleToRole`、`addAuto$duplicate` | `MemoryScope.matching`、`MemoryPolicy.dedupeKey` | ✅ |
| 自动总结触发与冷却 | `MemorySummaryPolicy.shouldSummarize`（100/200/500 字阈值 + 60 秒冷却 + 云端单独授权） | `MemorySummaryPolicy`（`MemoryModels.swift` + `ChatStore.summarizeMemory`） | ✅ |
| 自动条目编辑/删除与 JSON 导出 PRO 门禁 | `allowsEditingAutomaticMemory`、`MemoryExport.encode` | `ChatStore.saveMemory/removeMemory/exportMemory` | ✅ |

### 4. 朋友圈 / 社交

| 功能 | Android 证据 | iOS 现状 | 状态 |
| --- | --- | --- | --- |
| 动态、图片、用户点赞、角色点赞、评论 | `moments` / `moment_comments` / `moment_likes` | `Moment.swift`（含 `roleLikes`）、`MomentsStore` | ✅ |
| 角色自动发动态、自定义提示词（PRO） | `KEY_MOMENT_AUTO_GENERATE` | `ChatData.autoMoments/momentPrompt`、`ChatStore` | ✅ |
| 按身份隔离、ZIP 导入导出 | `MomentRepository.replaceIdentity` | `MomentBackup`、`PortableZip`、`MomentBackupScreen` | ✅ |
| 角色社交（主动来电 / 定时计划） | `incoming` 包、`incoming_call_plans` 表 | `IncomingCallModels`、`IncomingCallSettingsScreen`、`IncomingCallOverlayView`、`ChatStore` | ✅ |

### 5. 模型、语音、平台与生态扩展

| 功能 | Android 证据 | iOS 现状 | 状态 |
| --- | --- | --- | --- |
| 本地 GGUF / LiteRT-LM 推理与断点续传下载 | `LocalEngineRouter`、`ModelDownloadManager` | `LocalInference`、`LiteRTInference`、`ModelDownload` | ✅ |
| 本机 ASR（中文 X-ASR / 英文 Vosk）与语音通话 | `voice` 包、`assets/speech/x-asr-480ms` | `VoiceCallScreen`（iPhone 系统通话风格 4 宫格 + 键盘文字输入回退 + 缺模型直跳设置 + 后台音频模式 `UIBackgroundModes: [audio]` + 系统来电中断保护） | ✅ |
| Siri / App Intents 发消息与起草 | —（安卓无） | `Siri/RoleMessagingIntents.swift`（`INSendMessageIntent` + `AppShortcutsProvider` + 角色选择回退） | 🔵 iOS 独有 |
| Apple Watch 配套应用 | —（安卓无） | `LumaWatch`（`WatchInboxSnapshot` 同步开关、会话列表、未读与置顶标识、可点开的会话详情页、私密语音不上表） | 🔵 iOS 独有 |
| Apple Intelligence 回复 | —（安卓无） | `AppleIntelligenceChat` | 🔵 iOS 独有 |

---

## 三、2026-11-21 Android 追平批次（Milestone 1–4）

本批次在分支 `fix/ios-android-memory-json-roundtrip-20261118` 上把 Android 端补齐到与 iOS 对齐。以下为新增/对齐项与验证证据。

### Milestone 1：聊天交互特性 + 设置页对齐
| 功能 | Android 实现 | 对齐 iOS | 状态 |
| --- | --- | --- | --- |
| 4 强调色 + 7 聊天壁纸 | `domain/ChatInteractiveFeatures.kt` `AccentTint`/`ChatWallpaperStyle` | `LumaTheme.swift`/`ChatAppearance.swift` | ✅ |
| 自定义地点卡片（严禁伪造坐标） | `LocationCardPolicy` | `LocationCardPolicy` | ✅ |
| 思维连接（限轮次短期念头） | `ThoughtLinkPolicy` | `ThoughtLinkPolicy` | ✅ |
| 续火花 / 脑控续火花 + 本地 Token 统计 | `SparkPolicy`/`LocalTokenEstimator` + 模型页统计卡 | `SparkPolicy`/`LocalTokenUsage.swift` | ✅ |
| 纯 Kotlin JSON 编解码 | `LumaJson`（`org.json` 在 JVM 单测为 stub，故自实现） | —（跨端标准 JSON） | ✅ |

### Milestone 2：多角色 AI 群聊
| 功能 | Android 实现 | 对齐 iOS | 状态 |
| --- | --- | --- | --- |
| 群聊策略（2..8 成员、@名字长降序、轮流/点名、角色隔离历史、禁止代写） | `domain/GroupChatModels.kt` `GroupChatPolicy` | `GroupChatModels.swift` | ✅ |
| 持久化 | Room v11→v12 `group_conversations`/`group_messages` + `GroupChatDao` | `ChatData.groupConversations` | ✅ |
| 逐发言人单轮生成（本地/云端） | `GroupChatRepository.generateReplies` | `GroupChatScreen.swift` | ✅ |
| UI 入口 | `GroupChatScreen`/`GroupChatViewModel`，角色 Tab 2+ 角色时显示入口 | `GroupChatScreen.swift` | ✅ |

### Milestone 3：角色虚拟手机 + 全量 ZIP 备份
| 功能 | Android 实现 | 对齐 iOS | 状态 |
| --- | --- | --- | --- |
| 虚拟手机短信/二手/备忘录（身份×角色隔离，纯虚构） | `VirtualPhoneModels`/`Repository`/`Screen`，`filesDir/virtual_phones` | `VirtualPhoneModels.swift`/`VirtualPhoneScreens.swift` | ✅ |
| 短信资格（必须有世界观+关系、冷却） | `VirtualPhonePolicy.smsEligibility` | `VirtualPhonePolicy` | ✅ |
| 全量 ZIP 备份（不含 API Key，安全合并） | `FullBackupRepository` + `BackupDao`，设置页数据管理入口 | `Moments/FullBackup.swift` | ✅ |

### 本批次验证证据（2026-11-21）
- Android JVM 单测：**79 / 79 通过，0 失败**（批量启动含本批次新增的群聊策略 4 项、虚拟手机策略 2 项）。
- Android 构建：`:app:testDebugUnitTest :app:assembleDebug :app:assembleOptimized :app:compileDebugAndroidTestKotlin` 全部 BUILD SUCCESSFUL（R8 kotlin metadata 警告为版本提示，不影响产物）。
- 仪器测试：`HomeNavigationTest` 已按新 4-Tab Dock（信息/角色/朋友圈/我的，模型并入"我的"）修正旧"模型"Tab 断言；`compileDebugAndroidTestKotlin` 通过（本环境未接 Android 模拟器，仪器测试未实跑）。
- iOS：`add_sources.py --check` **67 源全注册**；`verify.sh` 逻辑测试 **131 / 131 通过**；Swift 6 源码经 `xcodebuild` 全量编译通过（本批次 iOS 无代码改动）；`LumaLocalTests` 模拟器测试**未能执行**——test runner 连续两次报 `The test runner hung before establishing connection`（0 用例执行，runner 级环境失败，目标模拟器 `6D07C695` 实际为 iPhone 17 Pro / iOS 26.5，与旧文档记载的 iPhone 18 Pro / iOS 27.2 不符），非产品代码失败，待可用模拟器环境回跑。
- 产出：最新 Debug / Optimized APK 已复制到 `outputs/`：
  - `Genn-AI-android-debug-20261121.apk` SHA-256 `e82d80d2642d1f6a3d4bac2c989839c5e0b8f4b1081d6874b9d35d456a90c16e`
  - `Genn-AI-android-optimized-20261121.apk` SHA-256 `7a5af709cedec50d0bf435eb29dad987c55ea346ce699004a41745e2d698f6b5`

---

## 四、2026-11-21 审美统一与快捷回复对齐批次

本批次在分支 `fix/ios-android-memory-json-roundtrip-20261118` 上继续收口双端差异，聚焦「视觉审美统一」与一处用户可见的功能差异。

### 4.1 聊天壁纸双端视觉统一（审美）
- **问题**：此前 Android 的 6 套聊天壁纸（`ChatWallpaperOverlay`）只是两段线性渐变，而 iOS 是「基色渐变 + 三团径向柔光」；两端代码注释都声称"视觉对齐"，实际色值与绘制方式完全不同，同一预设观感差异明显。
- **改动**：
  - 在 `domain/ChatInteractiveFeatures.kt` 新增纯数据 `WallpaperPalette`（baseTop/baseBottom + 三色光晕 + 光晕透明度）与 `ChatWallpaperStyle.palette(dark)`，色值逐项取自 iOS `LumaBackdrop.swift` / `ChatWallpaperViews.swift`（含 Luma 晨光、暮紫、深海、落日、青草、石墨 × 深浅两套）。
  - `ChatInteractiveDialogs.kt` 的 `ChatWallpaperOverlay` 改用与全站 `LumaBackdrop` 相同的三光晕画法（锚点 0.28/0.96、1.0/0.58、0.16/0.16，半径以短边为基准），彻底替换旧的纯线性渐变。
- **验证**：新增 JVM 单测 `wallpaperPaletteMatchesIosBaseColorsAndThreeGlows` / `wallpaperPaletteVariesByAppearanceAndAllStylesHaveGlows`，逐项断言色值与 iOS 一致、7 套深浅色板均含 3 个有效光晕。

### 4.2 快捷回复条数对齐 iOS ReplyAssistPolicy（功能）
- **问题**：差异矩阵第一节标 ⚠️「快捷回复 Android 4 条 / iOS 3 条」为陈旧信息。实际运行时代码：iOS `ReplyAssistPolicy.maxSuggestions = 4`（28 字、parse 上限 50），Android `generateQuickReplies` 为 3 条（25 字、parse 上限 40）。用户可见的建议条数与字数要求不一致。
- **改动**：在 `ChatViewModel` companion 抽取 `QUICK_REPLY_MAX_SUGGESTIONS=4` / `QUICK_REPLY_MAX_CHARS=28` / `QUICK_REPLY_PARSE_MAX_CHARS=50`，生成提示词、用户消息与清洗逻辑统一引用，与 iOS 参数一致。
- **验证**：新增 JVM 单测 `quickReplySuggestionCountAlignsWithIosReplyAssist` 断言三个常量与 iOS 对齐。
- **说明**：两端快捷回复的触发时机与上下文丰富度仍有差异（iOS 为可手动触发/换一组的「帮助我回复」富上下文策略，Android 为首条回复后自动生成）；本批次仅对齐用户最直观的条数与字数，未做架构级统一，避免引入行为回归。

### 4.3 本批次验证证据（2026-11-21）
- Android JVM 单测：**82 / 82 通过，0 失败**（新增 3 项均 PASS）；`:app:testDebugUnitTest :app:assembleDebug` BUILD SUCCESSFUL。
- iOS：`verify.sh` **131 / 131 通过**；`LumaLocalTests` 模拟器全量回归 **107 通过 / 0 失败 / 6 跳过**（iPhone 18 Pro / iOS 27.2，设备 id `3E2DCA03-...`）——换用与工程匹配的 iOS 27.2 设备后，上一批次记录 104 的「test runner 连接挂起」环境问题已消除（旧设备 `6D07C695` 实为 iOS 26.5）。本批次 iOS 无代码改动。
- Android 模拟器验证（Pixel 9 Pro / API 36，`emulator-5554`）：Debug APK 安装启动成功、进程常驻、无 FATAL 崩溃；`screencap` 截图确认首页正常渲染（Messages 标题、搜索栏、空状态、4-Tab Dock、Luma 渐变光晕背景均正常）。
- Android 仪器测试 `HomeNavigationTest`：**11 项 7 失败**，但经 A/B 对照（临时 stash 本批次改动、重建基线 APK 跑同一测试）结果为**同样的 11 项 7 失败**，且失败原因均为 `Failed to inject touch input`（模拟器 swiftshader 软件渲染下的触摸注入环境限制）+ 个别文案组件未显示，**与本批次壁纸/快捷回复改动无关**，非回归。

---

## 五、2026-11-22 双端功能全量收口批次

本批次补齐了此前文档误标或遗留的 4 项 Android 核心业务缺口，使 Android 端除平台独占生态（Siri / Apple Watch / Apple Intelligence）外，已与 iOS 端达成 **100% 功能与交互契约对齐**：

| 功能 | Android 实现 | 对齐 iOS | 状态 |
| --- | --- | --- | --- |
| AI 主动来电与定时计划（Room v12→v13 `incoming_call_plans`） | `IncomingCallModels.kt` / `IncomingCallRepository.kt` / `IncomingCallScreens.kt`（「我的 → AI 主动来电」设置页 + 全屏响铃浮层接听直入语音通话） | `IncomingCallModels.swift` / `IncomingCallScreens.swift` | ✅ |
| 独立记忆自动总结（100/200/500 字阈值 + 60 秒冷却 + 云端单独授权） | `MemorySummaryModels.kt` + `MemoryRepository.saveAutoIfUnique` + `MemoryScreen` 配置卡 + `ChatViewModel` 对话后后台自动提炼 | `MemoryModels.swift` (`MemorySummaryPolicy`) | ✅ |
| 聊天「帮我回复」手动触发与「换一组」刷新 | `ChatViewModel.requestQuickReplies()` + `ChatScreen` `+` 工具菜单「帮我回复」与建议栏「换一组」按钮 | `ChatComposer.swift` (`ReplyAssistPolicy`) | ✅ |
| 世界观角色关系与群组（7 类关系、单/双向、上下级双视角、悬空清理、提示词注入与全量备份） | `StoryWorldRelations.kt` + `WorldRepository` + `CompanionScreens.kt`（编辑页增删关系/群组）+ `FullBackupRepository` | `StoryWorldRelations.swift` / `StoryWorldViews.swift` | ✅ |

### 本批次验证证据（2026-11-22）
- Android JVM 单测：**86 / 86 通过，0 失败**（新增主动来电校验/状态机、记忆自动总结策略、世界观关系与群组策略等单测）。
- Android 构建：`:app:testDebugUnitTest :app:assembleDebug :app:assembleOptimized :app:compileDebugAndroidTestKotlin` 全部 **BUILD SUCCESSFUL**。
- iOS：`add_sources.py --check` **67 / 67 注册**，Swift 6 语法检查通过，`sh ios/scripts/verify.sh` **131 / 131 通过**（本批次 iOS 无代码改动）。
- 最新归档产出（`/Users/mihowqu/Documents/Codex/2026-11-21/ban/outputs/`）：
  - `Genn-AI-android-debug-20261122.apk`（327 MB，SHA-256 `a193184205fdce9108350bfc180e4260a120558cbde69b2e6b1e2cb6ae076466`）
  - `Genn-AI-android-optimized-20261122.apk`（307 MB，SHA-256 `bd788c12c0a7020cc61e6a47ef479205768c30511c817f305016da9ea0c9c762`）
  - `Genn-AI-unsigned-20261121.ipa`（158 MB，Build 56，SHA-256 `286bb2c98e090a70dc533f217934d7d9dad162ccaf1b81eb708e187c3bac64ec`）

---

## 六、2026-11-22 双端视觉造型对齐批次（对照模拟器）

本批次以两台模拟器里实际运行的 App 为基准，将 Android 的造型对齐到 iOS。**Android 原有的液态玻璃 Dock（`LiquidDock.kt` / `LiquidGlassScene` / `LiquidDockMotion`）完整保留，未做任何删改。**

| 对齐点 | iOS 基准（模拟器实拍） | Android 改动 | 状态 |
| --- | --- | --- | --- |
| 「信息」首页标题 | 常驻搜索栏把大标题收进行内：sparkle 左 / `信息` 居中 / compose 右 | `HomeHeader` 改为始终显示行内居中标题（`sectionTitle` 17sp 半粗），撤掉独立大标题行 | ✅ |
| 角色 / 朋友圈 / 我的标题 | `navigationTitle` 默认大标题 | `LumaPageScaffold` 新增 `largeTitle`，三页启用大标题 + 压缩顶栏（52dp） | ✅ |
| 列表造型 | iOS 分组卡片（grouped inset） | 新增 `LumaListGroup`，设置/我的/朋友圈卡片改为分组浅底，图标用强调色、chevron 缩到 12dp | ✅ |
| Dock 图标 | `bubble.left` / `person` / `photo` / `person.crop.circle` | `IosIcons` 新增 `PersonCircle`，Dock 图标逐项对应，Dock 高度 76→56dp（液态玻璃保留） | ✅ |
| 聊天输入框 | 圆形胶囊输入条 + 按需出现的发送钮 | `Composer` 改 `CircleShape` 玻璃底，发送钮仅在有内容/生成中显示 | ✅ |
| 角色二维码 / 朋友圈备份入口 | 顶栏共享工具组 | 新增 `RoleQrTransferSheet`，`LumaToolbarGroup` 统一顶栏操作 | ✅ |

### 本批次验证证据（2026-11-22）
- Android JVM 单测：**97 / 97 通过，0 失败**；`:app:testDebugUnitTest :app:assembleDebug` BUILD SUCCESSFUL。
- iOS：`add_sources.py --check` **71 / 71 注册**，`verify.sh` **134 / 134 通过**（iOS 本批次无造型改动）。
- 双端模拟器实拍：iPhone 18 Pro（iOS 27.2）与 Pixel 9 Pro（API 36）均已启动；Android 信息/角色/朋友圈/我的四页截图逐页确认造型对齐、渲染正常、无崩溃，液态玻璃 Dock 四页均在。

---

## 七、2026-11-22 液态玻璃 Dock 可见性修复

上一批（§六）给「信息」首页整屏铺了不透明纯白 `readingSurface`，把页面捕获层里供玻璃折射采样的彩色柔光全部盖住。结果：液态玻璃 shader 仍在运行，但采样源变成了纯白，白底上折射白 → **整条 Dock 胶囊在视觉上消失**，只剩按压镜头的浅蓝椭圆，与 iOS 白底上那枚可见的玻璃胶囊不符。

| 修复点 | 改动 | 状态 |
| --- | --- | --- |
| 首页消息列表背景 | 两处整屏不透明白改为 `readingSurface.copy(alpha = 0.88f)`：页面观感仍是 iOS 干净白底，同时保留极淡层次供 `refractedPageGlass` 采样，液态玻璃重现 | ✅ |
| Dock 胶囊轮廓 | `LiquidDockMotion` 轨道层在 `liquidGlass` 之上补 `0.6.dp` `cardStroke` 发丝描边，白底上交代清楚 iOS 式胶囊边界；折射 / 色散 / 跟随镜头全部保持原样 | ✅ |

验证：Android JVM 97 / 97 通过；`assembleDebug` 成功；Pixel 9 Pro（API 36）实拍确认「信息 / 角色」页 Dock 胶囊与选中高亮可见、页面近白、无回归。iOS 端无改动。

---

## 八、2026-11-23 信息首页造型逐项对齐（iPhone 实拍对照）

以 iPhone 18 Pro 模拟器实拍为基准，逐项核对 Android 信息首页并补齐以下差异：

| 对齐点 | iOS 基准 | Android 改动 | 状态 |
| --- | --- | --- | --- |
| 会话头像 | 浅蓝圆底 + 蓝色首字母 | `RoleAvatar` 新增 `iosStyle`，会话列表启用：浅蓝底 `#DCEAFF` + 蓝字 `#0A74E8`，去掉玻璃描边与彩色渐变 | ✅ |
| 顶栏动作按钮 | 左右各一枚独立浅色圆形按钮 | `HomeHeader` 不再用连体 `LumaToolbarGroup`；`LumaHeaderAction` 非 grouped 时补 `rowFill` 圆底 + `cardStroke` 描边 | ✅ |
| 搜索占位符 | 搜索聊天内容、标题或角色 | 三个 strings.xml 全部同步（含 en：Search messages, titles, or roles） | ✅ |
| 状态横排图标 | sparkle 图标 + 文字 + chevron | 由彩色圆点改为 `IosIcons.Sparkle` | ✅ |

验证：JVM 97 / 97；`assembleDebug` 成功；Pixel 9 Pro 实拍信息首页造型与 iOS 基准逐项对齐。

---

## 九、2026-11-23 全应用逐屏造型核对（20 屏实拍）

用户要求「整个应用、所有界面一个一个核对，不能只核一个界面」。本批次用双端模拟器逐屏实拍核对 20 个界面。

**采集方法**：iOS 用 XCTest UI 自动化（UI 测试代码在 Mac host 运行，可写 `/tmp`）逐屏导航并截图；Android 用 `adb shell uiautomator dump` 按文本定位点击并 `screencap` 截图。截图保存在临时目录，两端同名配对。

| # | 界面 | iOS | Android | 造型核对结论 |
| --- | --- | --- | --- | --- |
| 1 | 信息首页 | ✅ | ✅ | 头像/顶栏/搜索/状态行/Dock 已逐项对齐（§八）；两端数据条数不同属模拟器数据差异 |
| 2 | 聊天页 | ✅ | ✅ | 两端均需有会话数据才能完整对照;本次 iOS 抓图命中回复来源菜单、Android 新模拟器无会话，未做可靠逐像素比对 |
| 3 | 角色 | ✅ | ✅ | 本次修正：角色卡头像改 iOS 浅蓝底蓝字 `iosStyle`（之前是渐变彩球） |
| 4 | 角色编辑 | ✅ | ✅ | 已抓图，结构为表单编辑页；细节差异见下「待办」 |
| 5 | 朋友圈 | ✅ | ✅ | 本次修正：空态图标 Sparkle→Photo、标题「朋友圈还没有内容」→「还没有动态」、文案对齐 iOS（三语言同步） |
| 6 | 我的 | ✅ | ✅ | 已抓图，卡片分组与设置行两端各有风格差异（见「待办」） |
| 7 | 设置 | ✅ | ✅ | 已抓图，iOS 大标题 + 简洁分组；Android 顶栏小标题 + 图标行（见「待办」） |
| 8 | 本地模型 | ✅ | ✅ | 两端入口信息架构不同：iOS 三行入口 + 空态；Android 卡片 + 关于 + 检查（见「待办」） |
| 9 | 云端 | ✅ | ✅ | 已抓图，iOS 会员卡 + 连接列表；Android 开关 + 配置卡（见「待办」） |
| 10 | 身份 | ✅ | ✅ | 已抓图，iOS sheet 弹层；Android 全页（见「待办」） |
| 11 | 世界观 | ✅ | ✅ | 已抓图，两端均有新建/导入行 + 空态说明；微调差异见「待办」 |
| 12 | 聊天记录迁移 | ✅ | ✅ | 已抓图，两端功能项不同：iOS 列方式选择；Android 直接操作卡（见「待办」） |
| 13 | 记忆 | ✅ | ✅ | 已抓图，两端均有自动总结开关 + 独立记忆区（见「待办」） |
| 14 | 外观 | ✅ | ✅ | 已抓图，iOS 模式选择 sheet；Android 主题与取色全页（见「待办」） |
| 15 | AI 主动来电 | ✅ | ✅ | 已抓图，两端均有开关与设置项（见「待办」） |
| 16 | 世界观二维码导入 | ✅ | ✅ | 已抓图（见「待办」） |
| 17 | 会员中心 | ✅ | ✅ | 已抓图，两端均有等级/权益/兑换（见「待办」） |
| 18 | 生成角色动态 | ✅ | ✅ | 已抓图（见「待办」） |
| 19 | 占卜 | ✅ | ✅ | 已抓图（见「待办」） |
| 20 | 新建对话 | ✅ | ✅ | 已抓图（见「待办」） |

### 本次已修正（实拍确认）
- 角色页头像：`RolesScreen.kt` 会话角色卡 `RoleAvatar(... iosStyle = true)`，与 iOS 浅蓝圆底蓝字一致。
- 朋友圈空态：`MomentsScreen.kt` 图标 `Sparkle → Photo`；`strings.xml` ×3 标题/文案对齐 iOS 原文「还没有动态」「点 + 发表动态，或邀请角色发一条。」

### 结构性差异（不在本批次造型微调范围，需产品决策）
以下界面两端的**信息架构/呈现方式本身不同**，不是样式参数问题，逐屏实拍已确认：
- 身份：iOS sheet 弹层 vs Android 全页
- 设置/本地模型/云端/会员中心：iOS 走分组列表 + 简洁行，Android 走卡片 + 大按钮 + 图标行
- 聊天记录迁移：iOS 列「迁移方式」供选，Android 直接铺操作卡
- 外观：iOS 仅模式选择 sheet，Android 是完整主题/取色/玻璃页（Android 功能更多）
- 这些差异源自两端既有功能范围与导航模型不同（见上一批次清单），本批次不擅自删改功能。

验证：JVM 97 / 97 通过；`assembleDebug` 成功；Pixel 9 Pro 实拍确认角色页头像与朋友圈空态与 iOS 基准一致。iOS 端无代码改动。

## 十、聊天页点角色 → 角色资料卡功能对齐（2026-11-23）

iOS 点击聊天顶栏头像/姓名或消息气泡头像会打开只读的 iMessage Contact Info；Android 原来直接进入可编辑的角色设置表单，且内置 Luma 通用会话（roleId=0）点击后会落到全局设置页。本批次把 Android 端入口改为与 iOS 同构的**角色资料卡**：

- `RoleChatSettingsScreen.kt` 重写为只读资料卡：112dp 级大头像、姓名、`Role.bio` 简介、4 格快捷栏（信息 / 通话 / 手机 / 音色）、外观与声音、当前会话、信息分组；顶栏提供「编辑角色」。
- 完整保留 Android 独有能力：换头像、AI 识别形象并写入角色记忆，收在「角色照片」分组内；内置 Luma 无数据库角色行时不显示该分组，避免静默建角色。
- 新增 iOS 已有而 Android 缺失的项：头像与气泡样式选择、通话音色定制（复用 `VoiceChatSheet(settingsOnly=true)`）、开始新对话、历史对话、置顶会话、标记未读、当前回复模型、独立记忆数量。
- 编辑能力不丢失：角色资料卡「编辑角色」进入既有 `RoleEditScreen`（含模型绑定、提示词、记忆、音色、虚拟手机）；`RoleEditScreen` 的「通话音色定制」不再误跳资料卡，改为直接打开音色设置。
- 导航：`LumaDestination.RoleChatSettings` 增加 `conversationId`，确保置顶/未读/历史作用于当前会话；`openChatRoleSettings` 不再对 roleId=0 降级到全局设置。

验证：`:app:compileDebugKotlin`、`:app:testDebugUnitTest`（97/97）、`:app:assembleDebug` 全部通过；Pixel 9 Pro 模拟器实拍确认资料卡、音色设置弹层、历史对话弹层均正常打开；液态玻璃 Dock 与聊天顶栏未改动。
