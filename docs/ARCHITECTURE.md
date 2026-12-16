# LumaLocal 技术架构

> 本文基于对真实源码的分析（2026-11-09，对应分支 `ios/native-port`）。所有路径均以仓库根目录为基准。
> Android 基线交接见根目录 [HANDOFF.md](../HANDOFF.md)；iOS 进度交接见 [ios/ANDROID-PARITY-HANDOFF.md](../ios/ANDROID-PARITY-HANDOFF.md)。

## 1. 总览

LumaLocal 是一个双平台 AI 陪伴应用（聊天、角色、身份、朋友圈、本地/云端推理、离线语音）：

- **Android**：Kotlin + Jetpack Compose，单模块 `:app`，包名 `com.luma.local`，基线 v0.11.3（已完成、已验收，是 iOS 移植的功能基准）。
- **iOS**：Swift/SwiftUI 原生移植（非跨端复用），最低 iOS 17，XcodeGen 管理 `ios/LumaLocal.xcodeproj`，分支 `ios/native-port`，持续开发中。

两端的领域模型、提示词组装顺序、下载行为、会员规则都刻意逐字对齐，但**代码完全独立、UI 各自实现**，无共享代码。

## 2. Android 架构

代码根：`app/src/main/java/com/luma/local/`

| 层 | 位置 | 职责 |
| --- | --- | --- |
| 入口 | `LumaApplication.kt`、`MainActivity.kt`、`ui/LumaRoot.kt` | 构建 DI 容器、唯一 Activity、Compose 导航根 |
| DI | `di/AppContainer.kt` | 手工依赖注入（无 Hilt），持有 DB、仓库、引擎 |
| UI | `ui/`（chat/home/roles/models/moments/membership/settings/voice/modeldetail/components） | 全部 Compose 界面 + ViewModel |
| 数据 | `data/db/`（Room）、`data/repo/`、`data/prefs/`、`data/download/` | 存储、仓库、DataStore 偏好、模型下载 |
| 领域 | `domain/` | 纯 Kotlin 模型：Role、Moment、Membership、CloudConnection 等 |
| 推理 | `inference/` | 本地引擎路由 + llama.cpp JNI + LiteRT-LM + 云端 HTTP |
| 语音 | `voice/` | 离线 ASR（sherpa-onnx/vosk）、系统 TTS 封装 |

### 数据存储（Android）

- **Room 数据库** `luma_local.db`（v10，9 条 Migration）：`data/db/AppDatabase.kt`，实体在 `data/db/Entities.kt`。含聊天（ConversationEntity/MessageEntity）、角色（RoleEntity）、身份（UserIdentityEntity）、朋友圈（moments/likes/comments 三表）、世界书、私语、语音配置等。
- **DataStore**（`data/prefs/SettingsRepository.kt`，文件 `luma_settings`）：全局设置、会员状态、云端连接列表（JSON 序列化）。
- **文件**：模型权重与语音模型由 `data/download/ModelDownloadManager.kt`、`voice/VoiceModelStore.kt` 管理。
- 应用内数据导入导出已实现（身份、聊天、朋友圈、世界观、设置）。

### 推理与云端（Android）

- `inference/LocalEngineRouter.kt` 按文件格式路由：`.gguf → LlamaCppEngineManager`（JNI 对象 `LumaLlama`，native 层 `app/src/main/cpp/luma_llama.cpp`，静态编译 `cpp/llama.cpp/`，预编译 so 在 `src/main/jniLibs/`）；`.litertlm → LiteRtLmEngineManager`。同一时刻仅加载一个引擎。
- `inference/CloudChatClient.kt`：HttpURLConnection 手写实现，支持 OpenAI 风格 `/chat/completions` 与 Anthropic 原生 `/messages`，SSE 流式、可取消。服务编排入口 `data/repo/ChatRepository.kt`。
- 语音：`voice/OfflineStt.kt`（AudioRecord PCM → `SpeechDecoder.kt`，普通话 X-ASR Zipformer INT8 随 APK 内置，英语可选 Vosk）、`voice/OfflineTts.kt`（系统 TextToSpeech）。

### 关键依赖（Android，app/build.gradle.kts）

| 依赖 | 版本 | 用途 |
| --- | --- | --- |
| Compose BOM | 2025.06.01 | UI |
| Room | 2.7.2（KSP） | 数据库 |
| DataStore Preferences | 1.1.7 | 设置 |
| com.google.ai.edge.litertlm:litertlm-android | 0.18.1 | LiteRT-LM 推理 |
| sherpa-onnx | 2.0.1（本地 AAR `libs/`） | 离线语音识别 |
| vosk-android | 0.3.75 | 英语离线识别 |
| haze | 1.6.10 | 毛玻璃效果 |
| Gradle 8.14.3 / AGP 8.13.2 / Kotlin 2.3.21 / JDK 21，SDK API 36，minSdk 26 | | |

## 3. iOS 架构

工程根：`ios/`。三个 target：`LumaLocal`（App）、`LumaLocalTests`（单测，源码 `AppTests/`）、`LumaLocalUITests`。工程文件由 `ios/project.yml`（XcodeGen）定义；**`project.pbxproj` 的唯一合法变更通道是 `ios/scripts/add_sources.py`（幂等行级插入）**。

主要源码（均在 `ios/LumaLocal/`）：

| 文件/目录 | 职责 |
| --- | --- |
| `LumaLocalApp.swift` | App 入口，注入各 Store 与语言环境 |
| `ChatStore.swift`（约 1763 行） | **中枢 Store**：会话、角色、连接、预设、模型、世界书的持久化与编排 |
| `ChatModels.swift` | 会话数据模型 + 纯逻辑（QuickReplies、ContextWindow、PromptComposer、ChatHistory、ChatErrorText、ChatTimeline 等） |
| `CloudChat.swift` | 云端流式协议（URLSession + SSE，OpenAI 兼容 + Anthropic Messages） |
| `Cloud/ConnectionTester.swift`、`Cloud/GenerationParameters.swift` | 连通测试、生成参数 |
| `LocalInference.swift` | llama.cpp C API 链路（GGUF，`n_gpu_layers = 0` 强制 CPU） |
| `LiteRTInference.swift` | LiteRT-LM 链路（`Frameworks/CLiteRTLM.xcframework`），核心 `runWithCPUFallback`：GPU 失败→等 CPU 会话就绪→丢弃 GPU 半截回复→CPU 重试，回退记录跨启动保留 |
| `LocalModel.swift`、`ModelCatalog.swift`、`ModelDownload.swift` | 模型定义、下载目录（Android 同款 Gemma 条目）、下载（优先源/回退/暂停/HTTP Range 续传/SHA-256） |
| `CredentialStore.swift` | 连接 API 密钥（钥匙串） |
| `Identity/` | 身份模型与 Store（按 UUID 迁移旧身份） |
| `Moments/` | 朋友圈数据层 + ZIP v2 备份（`PortableZip.swift`，与 Android 格式互认） |
| `Voice/` | `VoskSpeech.swift`（Vosk C API）、`OfflineSpeech.swift`（sherpa-onnx + bundle 内 X-ASR `x-asr-480ms`）、`VoiceCallScreen.swift`（含 AVSpeechSynthesizer 播报） |
| `UI/`（Chat/Models/Personas/Connections/Moments 五组） | 全部页面视图 |
| `L10n.swift`、`AppLanguageStore.swift` | **开发中**：应用内语言切换（system/zh/en，UserDefaults 键 `ui_language`，切换即重绘免重启） |

### 数据存储（iOS）——与 Android 关键差异

iOS **不用 Room/SQLite**，全部 JSON 文件落盘：

- 聊天数据：每个身份一份 `chat.json`（Application Support，由 `ChatStore.swift` 首次保存时创建），内含会话、角色、连接、预设、生成参数、世界书、已装模型记录。
- 身份快照：`IdentityStore.swift`（Application Support，Codable JSON）。
- 朋友圈：`MomentsStore.swift` JSON + `MomentBackup.swift` ZIP 导入导出。
- 云端密钥：钥匙串（`CredentialStore.swift`）。
- 语言偏好：UserDefaults 键 `ui_language`（与 Android 同键）。

### 二进制依赖（iOS）

`ios/Frameworks/` 下 6 个 xcframework：`llama`（本地编译）、`CLiteRTLM`（下载 pinned v0.18.1 + sha256 校验）、`VoskC`（动态框架，解决符号冲突）、`libvosk`、`sherpa-onnx`、`onnxruntime`。llama/sherpa/onnxruntime 静态链接（embed: false），CLiteRTLM/VoskC 动态嵌入。全部由 `ios/scripts/prepare-*.sh` / `build-llama.sh` 幂等准备，产物不入库（`ios/.gitignore`），恢复方式见 [BUILD_AND_TEST.md](BUILD_AND_TEST.md)。

## 4. 端到端调用路径（两端同构）

```
用户输入 → ChatRepository/ChatStore 组装请求
  提示词：系统规则 → 预设（{{char}}/{{user}} 填充）→ 角色设定 → 角色记忆 → 身份 → 世界观 → 深度思考后缀
  历史：过滤未完成/错误/空正文/仅本机消息，本地长会话按 ContextWindow 裁剪
→ 来源路由（角色绑定优先，否则全局）
  ├─ 本地 GGUF：llama.cpp（Android JNI / iOS C API），chat template，流式
  ├─ 本地 LiteRT-LM：运行时引擎，iOS 侧带 CPU 回退状态机
  └─ 云端：HTTP SSE（OpenAI /chat/completions 或 Anthropic /messages），密钥 Android DataStore / iOS 钥匙串
→ 流式输出 → Markdown 渲染 → 深度思考内容与正文分离 → 落库
```

语音通话路径：麦克风 → X-ASR（sherpa-onnx，普通话内置；英语 Vosk 可下载）→ 句尾检测 → **强制本地模型**回复 → 系统 TTS 播报 → 连续聆听。

## 5. 为什么这样设计

- **iOS 原生重写而非跨端**：目标是与 Android 行为逐字对齐（文案、提示词顺序、错误映射），SwiftUI 原生实现玻璃材质与系统体验；代价是双份维护，收益是单端体验与对齐的确定性。
- **iOS 用 JSON 文件而非数据库**：早期移植的数据量级小、结构变化频繁，JSON + Codable 迁移成本低；聊天按身份分文件天然实现身份隔离。约束：会话数据量极大后可能需要重新评估。
- **llama.cpp 静态编译进 App**：避免用户安装运行时；Android 预编译 so、iOS 用 CMake 交叉编译 XCFramework。
- **Vosk 改为动态框架**：静态链接与 sherpa-onnx 的 OpenFST 符号冲突导致启动崩溃（详见 [KNOWN_ISSUES.md](KNOWN_ISSUES.md)），这是不可回退的决定。
- **iOS LiteRT CPU 回退状态机**：Metal 在部分模型上初始化失败，回退必须等 CPU 会话就绪后再丢弃 GPU 半截回复，且回退记录跨启动保留——不要简化这个时序。

## 6. 重要约束（不可随意改变）

1. 从现有代码继续推进，不重构推倒；不引入第三方 UI 框架/网络库（保持 SwiftUI + 系统库）。
2. `project.pbxproj` 只能通过 `ios/scripts/add_sources.py` 修改。
3. 提示词组装顺序、快捷回复参数（云端 temp 0.9/max 200、本地 max 300、thinking 关闭）等与 Android 逐字对齐的行为，改动前先核对 Android 源码。
4. 密钥、模型权重不进仓库（.gitignore 已覆盖）；LLFS 跟踪的大文件（普通话编码器等）依赖 `git lfs pull`。
5. 每批改动需构建 + 逻辑测试 + 模拟器回归通过后再提交（见 BUILD_AND_TEST.md）。
