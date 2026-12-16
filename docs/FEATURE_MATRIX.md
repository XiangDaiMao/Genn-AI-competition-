# LumaLocal 功能完成度矩阵（Android vs iOS）

> 更新：2026-11-09，基于分支 `ios/native-port` 真实代码与验收记录。
> 状态定义：✅ 已实现且已验证｜🟡 已实现但未验证｜🔧 部分实现｜🚧 开发中｜⬜ 尚未开始｜⛔ 暂不支持
> **原则：代码写出来 ≠ 验证成功。**验证指有模拟器/真机/测试证据的记录（证据索引见 [ios/ANDROID-PARITY-HANDOFF.md](../ios/ANDROID-PARITY-HANDOFF.md)）。

> ⚠️ **2026-11-09 用户实际使用后新增待解决清单：** [iOS 用户实测反馈与下轮验收单](IOS-USER-ACCEPTANCE-2026-11-09.md)。本表“✅”表示**此前模拟器/逻辑测试口径**，不意味着该功能已通过用户真机验收。用户已报告 ASR 实际不可用、断网下载疑似崩溃、中国大陆语音模型下载失败等 P0，及深度思考、云端/设置、角色关系/记忆、首页操作和 Token 统计等体验问题。继续开发时以上述实测清单为待办，不得机械沿用旧“已完成”结论。

## 聊天

| 功能 | Android | iOS | 代码位置 | 验证情况 | 已知问题 / 下一步 |
| --- | --- | --- | --- | --- | --- |
| 本地/云端双模式聊天 | ✅ | ✅ | Android `ui/chat/`、`inference/`；iOS `ChatStore.swift`、`UI/Chat/ChatScreen.swift` | 模拟器回归覆盖 | 长会话真机表现待测 |
| 深度思考（思考内容分离） | ✅ | ✅ | iOS `ChatModels.swift` 思考标签过滤 | 模拟器回归 | — |
| Markdown 渲染 | ✅ | ✅ | iOS `Markdown/` | 模拟器回归 | — |
| 图片附件发送/预览 | ✅ | ✅ | iOS `Attachments/` | 模拟器回归 | 本地模型是否真能理解图片取决于具体模型 |
| 快捷回复建议 | ✅ | ✅ | iOS `ChatModels.swift` QuickReplies（41 项逻辑测试） | 逻辑测试全过 | — |
| 会话管理/搜索/时间线 | ✅ | ✅ | iOS `ChatModels.swift`（61 项逻辑测试） | 模拟器回归 | — |
| 失败/停止消息与重新生成 | ✅ | ✅ | iOS `ChatStore.swift` | 模拟器回归 | — |
| 生成期间全局单会话限制 | ✅ | ✅（架构取舍） | iOS `ChatStore.send()` guard | 有意保留 | 放开需按会话重构状态，未做 |

## 本地推理

| 功能 | Android | iOS | 代码位置 | 验证情况 | 已知问题 / 下一步 |
| --- | --- | --- | --- | --- | --- |
| GGUF（llama.cpp） | ✅ | ✅ | Android JNI `cpp/luma_llama.cpp`；iOS `LocalInference.swift` | 模拟器实测生成回复 | iOS GGUF 强制 CPU（n_gpu_layers=0） |
| LiteRT-LM | ✅ | ✅ | iOS `LiteRTInference.swift` | 模拟器实测 E2B/E4B | — |
| Metal GPU 解码 | ✅ | 🔧 | iOS `LiteRTInference.runWithCPUFallback` | 模拟器实测 E2B GPU；**真机 GPU 未实测** | 真机回退是第二批次验收项 |
| GPU 失败 CPU 回退（跨启动保留） | — | ✅ | iOS 同上 + 共享模型库回退记录 | 模拟器实测（含 GPU 半句后失败场景） | 真机未验 |
| 模型下载（多源/暂停/续传/SHA-256） | ✅ | ✅ | iOS `ModelDownload.swift` | 模拟器实测含真实续传最后 1MiB | — |
| 每模型生成参数 | ✅ | ✅ | iOS `LocalGenerationSettings`（71 项逻辑测试的一部分） | 模拟器回归 | — |
| 上下文裁剪 | ✅ | ✅ | iOS `ContextWindow.trim`（1.6 字符/token） | 逻辑测试 | — |

## 云端 API

| 功能 | Android | iOS | 代码位置 | 验证情况 | 已知问题 / 下一步 |
| --- | --- | --- | --- | --- | --- |
| OpenAI 兼容 + Anthropic SSE | ✅ | ✅ | iOS `CloudChat.swift` | mock 与协议层逻辑测试（73 项含 SSE 解析） | **真实服务商（如 DeepSeek）未联调** |
| 多连接管理/连通测试 | ✅ | ✅ | iOS `UI/Connections/`、`Cloud/ConnectionTester.swift` | mock 验证 | 真实服务商待验 |
| 密钥钥匙串存取/回滚 | — | 🔧 | iOS `CredentialStore.swift`、`ChatStore.saveConnection` | 单测覆盖读取失败回滚逻辑 | 真实钥匙串回滚路径未在真机验证 |
| 云端失败降级到本地 | ✅ | ✅ | iOS `recoverToLocal` | 模拟器回归 | — |
| 「AI 识别头像」 | ✅ | 🟡 | iOS 调用角色当前云端模型 | 代码已接入，**真实云端调用待联调** | 第二批次验收项 |

## 角色 / 身份 / 社交

| 功能 | Android | iOS | 代码位置 | 验证情况 | 已知问题 / 下一步 |
| --- | --- | --- | --- | --- | --- |
| 角色人设/预设/照片/绑定模型 | ✅ | ✅ | iOS `UI/Personas/`、`Persona.avatar` | 模拟器回归 | — |
| 提示词预设体系 | ✅ | ✅ | iOS `PromptComposer`（顺序与 Android 一致） | 逻辑测试 | — |
| 身份隔离（聊天/朋友圈/世界观） | ✅ | ✅ | iOS `IdentityStore.swift` | 单测覆盖身份迁移 | — |
| 朋友圈（三图/点赞/评论/角色发帖） | ✅ | ✅ | iOS `UI/Moments/`、`Moments/` | 模拟器回归 + ZIP 单测 | — |
| 朋友圈 ZIP v2 备份互认 | ✅ | ✅ | iOS `PortableZip.swift` | 单测覆盖 Android v2 格式 | — |
| 世界观/悄悄话/占卜（22 张牌） | ✅ | ✅ | iOS 对齐实现 | 文案逐条核对 | — |
| 角色/预设 JSON 导入导出分享 | ✅ | ✅ | iOS 导入逻辑 | 模拟器回归 | — |

## 语音

| 功能 | Android | iOS | 代码位置 | 验证情况 | 已知问题 / 下一步 |
| --- | --- | --- | --- | --- | --- |
| 普通话 X-ASR（sherpa-onnx） | ✅ | ✅ | bundle 内 `x-asr-480ms`（LFS 148MiB） | 测试音频转写驱动本地回复 | **真机麦克风闭环未实测** |
| 英语 Vosk 下载/导入 | ✅ | ✅ | iOS `VoskSpeech.swift`（v0.3.50 动态框架） | 官方源真实下载 + SHA-256 实测 | 同上 |
| 句尾检测/连续聆听/系统 TTS | ✅ | ✅ | iOS `VoiceCallScreen.swift` | 模拟器验证 | 真机闭环待验 |

## 会员 / 设置 / 数据

| 功能 | Android | iOS | 代码位置 | 验证情况 | 已知问题 / 下一步 |
| --- | --- | --- | --- | --- | --- |
| 会员等级/兑换码/降级锁定 | ✅ | ✅ | iOS `MembershipCodes.swift` | 模拟器回归 | 兑换为本地机制 |
| 会员中心页 | ✅ | ⬜ | iOS 无对应页面 | — | 第一批任务第 3 项 |
| 应用内语言切换 | ✅ | ✅ | iOS `L10n.swift`（中文源文案即 key 的字符串表）+ `AppLanguageStore.swift` + `LanguagePicker` | 81 项逻辑测试全过、模拟器全量回归 0 失败、浅深 × 中英 4 张截图 | 已完成；仅 UI 文案本地化，用户内容不翻译；后续设置页复用 `LanguagePicker` |
| 统一设置页（我的） | ✅ | ⬜ | iOS 设置入口散落 | — | 第一批任务第 2 项 |
| 应用内全量数据导出/导入 | ✅ | ⬜ | iOS 仅朋友圈 ZIP | — | 第一批任务第 4 项 |
| Android 在线下载页顶栏玻璃改版 | 🚧 | — | Android `ui/models/ModelsScreen.kt` ModelsTopBar | 需求已定稿（根目录 HANDOFF.md + 下一步开发提示词），源码未动 | 第一批任务第 5 项 |

## UI 与系统交互（新任务书阶段 B）

| 项目 | 状态 | 依据 / 说明 |
| --- | --- | --- |
| 原生 TabView + 5 个 tab / 系统 Liquid Glass | ✅ | 保留系统原生，未改 `.tabItem` 与 UI 测试依赖的标识 |
| 状态栏时间/图标重影 | ✅ 已排除 | `simctl` 原始浅深截图无重影，属滚动动画/截图时机假象（K13）；**未改系统状态栏行为** |
| 浮动 Dock 与 Tab Bar 间距 | ✅ | overlay padding 58→80，浅深截图 `ui-dock-before/after-*` |
| `TabView.safeAreaInset` 方案 | ⛔ 已否决 | 实测与 Tab Bar 文字重叠（K14），已回退 |
| 键盘弹出时 Dock 避让 | ✅ | 取证用例断言 `dock.isHittable == false`，截图 `ui-keyboard-visible.png` |
| 键盘收起后布局恢复 | ✅ | 截图 `ui-keyboard-dismissed.png` |
| 长列表滚到底不被遮挡 | 🔧 未闭合 | `contentMargins` 未见明显效果（K15）；角色/模型/云端/朋友圈四页未逐一验证 |
| CallKit | ⛔ 不适用 | Apple 官方定义 CallKit 面向 VoIP services；纯本地 AI 角色通话不属该范围，阶段 C 正式落地时说明限制 |
| Apple Speech 可选引擎 | ⬜ 未开始 | 阶段 C |
| Foundation Models / App Intents | ⬜ 未开始 | 阶段 D |
| 阶段 E 新 IPA | ✅ 本地已生成 / ⚠️ 异地备份未上传 | `~/LumaLocal-Delivery/ipa-8d4ca9a/LumaLocal-unsigned-8d4ca9a.ipa`（155 MiB，SHA-256 `323a7fea…`），未签名、真机安装未验证；本机无 Google Drive/夸克挂载，异地上传待用户手动或授权 |

## 说明

- 「✅ Android」均为 v0.11.3 已验收基线（64 项 JVM 单测 + 41 项模拟器回归）。
- iOS 最新全量证据（阶段 B，`453c96b` + 阶段 B 验收提交）：**81 项独立逻辑测试全过**；模拟器回归 **72 项中 65 通过、0 失败、7 跳过**（设计性跳过，需外部夹具/在线下载开关）。证据索引见 [ios/ANDROID-PARITY-HANDOFF.md](../ios/ANDROID-PARITY-HANDOFF.md) 第 11–12 条。历史 73 项 / 67 项口径对应 `7d00a34`。
- 明确不做/暂不支持：真机签名分发（当前未签名 IPA + 免费个人签名 7 天）、iOS 端第三方大依赖。
