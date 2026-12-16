# PR #23 逐文件差异清单（2026-11-24）

基线：本分支 `feat/android-virtual-phone-parity-20261123`（P0 提交 `d3e647e`）对比 PR #23 head `16e3228`，共同祖先 `2d3f93f`。

- 本线改动 `app/src/main` 文件：123
- PR #23 改动 `app/src/main` 文件：86
- 双方重叠：50
- 仅 PR #23：36

分类口径：**已有等价**（本线已实现，不重复开发）／**已移植**（本批直接采用并接入）／**已语义融合**（保留本线功能后接入 PR 成果）／**语义融合(待评估)**（有价值但改造面大或收益未验证）／**过时或不适配**（架构/版本已被本线取代）／**不整文件覆盖**（按功能点单项核对）。

## 一、仅 PR #23 存在的 36 个文件

| 文件 | 结论 | 依据 |
|---|---|---|
| `data/db/MemoryDao.kt` | 已有等价 | 当前 AppDatabase v19 已含 memory_entries 与 CompanionDao，PR 为 v13 旧实现 |
| `data/download/DownloadResponsePolicy.kt` | 已移植 | 本批接入 RangeDownloadClient，公网 HTTP 拒绝、私网 HTTP 兼容 |
| `data/repo/MomentArchiveLimits.kt` | 已移植 | 本批接入朋友圈 ZIP 导入，限制条目数/解压字节/路径穿越 |
| `domain/MemoryPolicy.kt` | 已有等价 | 自动总结与注入上限由 MemorySummaryPolicy + MemoryRepository 覆盖 |
| `domain/MemoryScope.kt` | 已有等价 | MemoryRepository.promptFor 已按 identity/role/world 过滤并剔除 localOnly |
| `domain/ModelBindingPolicy.kt` | 已有等价 | LumaSettings.forRole 已解析 local/cloud/connection: 前缀；仅缺统一 Choice DTO |
| `domain/RoleLikePolicy.kt` | 语义融合(待评估) | 当前自动点赞在 MomentRepository 内直接校验，纯策略未抽取；非安全阻塞 |
| `domain/RoleReplySegment.kt` | 语义融合(待评估) | 展示层动作/台词分段未实现；TTS 分句已由 SpeechChunker 覆盖 |
| `incoming/CloudCallPlanner.kt` | 过时/不适配 | 当前来电为 IncomingCallRepository + IncomingCallScreens 架构，不替换 |
| `incoming/IncomingCallManager.kt` | 过时/不适配 | PR 采用前台/调度管理器，与本线生命周期不同 |
| `incoming/IncomingCallMigrationContract.kt` | 过时/不适配 | 本线无对应表结构，迁移契约不适用 |
| `incoming/IncomingCallModels.kt` | 过时/不适配 | 模型定义与本线 IncomingCallRepository 不一致 |
| `incoming/IncomingCallNotifier.kt` | 过时/不适配 | 通知链未验证，且需独立提交评估 |
| `incoming/IncomingCallPlanEntity.kt` | 过时/不适配 | 依赖 PR 独有表 |
| `incoming/IncomingCallReceiver.kt` | 过时/不适配 | Manifest/广播架构不同 |
| `incoming/IncomingCallRepository.kt` | 过时/不适配 | 同名文件本线已存在，禁止整文件覆盖 |
| `incoming/IncomingCallScheduler.kt` | 过时/不适配 | 调度策略收益未验证 |
| `incoming/IncomingCallSettingsRepository.kt` | 过时/不适配 | 本线设置已并入 SettingsRepository |
| `ui/chat/ChatModelPickerSheet.kt` | 语义融合(待评估) | 当前 ModelsScreen 已可选择模型，需逐控件核对再决定 |
| `ui/chat/QuickReplyPolicy.kt` | 已有等价 | ChatViewModel 已实现多轮建议/关闭/去重，纯策略未抽取 |
| `ui/components/LumaImageLoader.kt` | 语义融合(待评估) | 统一缓存/EXIF/降采样有价值，但需替换 AttachmentImage 与 MomentsScreen 解码，风险中等 |
| `ui/incoming/IncomingCallScreen.kt` | 过时/不适配 | 本线 IncomingCallScreens 已实现，禁止覆盖 |
| `ui/incoming/IncomingCallSettingsScreen.kt` | 过时/不适配 | 同上 |
| `ui/roles/PromptEditorViewModel.kt` | 过时/不适配 | 本线 ViewModel 结构不同 |
| `ui/roles/RoleEditViewModel.kt` | 过时/不适配 | 同上 |
| `ui/roles/RolesViewModel.kt` | 过时/不适配 | 同上 |
| `util/BoundedTextImport.kt` | 已有等价 | 备份导入已有 BoundedZipReader/BackupFormat 限额；无新增调用点 |
| `voice/VoiceCallAudio.kt` | 过时/不适配 | 本线音频由 VoiceCallScreen/OfflineTts 管理 |
| `voice/VoiceCallManager.kt` | 过时/不适配 | 禁止替换本线 VoiceCallScreen；前台服务未验证 |
| `voice/VoiceCallNotifications.kt` | 过时/不适配 | 依赖 PR 服务架构 |
| `voice/VoiceCallService.kt` | 过时/不适配 | 前台服务收益/回归未验证，按用户要求需独立提交 |
| `voice/VoiceCallState.kt` | 过时/不适配 | 状态机与本线 asrSession 令牌模型不同 |
| `res:drawable/ic_stat_call_back.xml` | 过时/不适配 | 当前通知资源体系已存在对应图标 |
| `res:drawable/ic_stat_call_end.xml` | 过时/不适配 | 同上 |
| `res:drawable/ic_stat_mic_toggle.xml` | 过时/不适配 | 同上 |
| `res:drawable/ic_stat_voice_call.xml` | 过时/不适配 | 同上 |

## 二、双方重叠的 50 个文件

| 文件 | 结论 | 依据 |
|---|---|---|
| `AndroidManifest.xml` | 语义融合 | usesCleartextTraffic 仍为 true 以兼容局域网 HTTP；未采纳 PR 的服务/权限声明 |
| `data/db/AppDatabase.kt` | 已有等价 | 本线 v19 已包含 PR v13 的 memory 表与索引，PR 迁移过时 |
| `data/db/CompanionDao.kt` | 已有等价 | 本线已含记忆查询且为更新版本 |
| `data/db/Daos.kt` | 已有等价 | 本线表结构更新，禁止整文件覆盖 |
| `data/db/Entities.kt` | 已有等价 | 本线字段更多（localOnly 等） |
| `data/download/ModelDownloadManager.kt` | 语义融合 | 本批仅在 RangeDownloadClient 边界接入策略，未整体替换管理器 |
| `data/prefs/ApiKeyCipher.kt` | 已语义融合 | 本批已按 PR 语义实现 Keystore AES-GCM 信封 |
| `data/prefs/SettingsRepository.kt` | 已语义融合 | 保留本线会员/多连接逻辑，接入加密、幂等迁移与失败降级 |
| `data/repo/ChatRepository.kt` | 不整文件覆盖 | 功能已存在，PR 差异大，按需单项核对 |
| `data/repo/MemoryRepository.kt` | 已有等价 | 本线作用域过滤/localOnly 已比 PR 更新 |
| `data/repo/ModelRepository.kt` | 不整文件覆盖 | 按需单项核对 |
| `data/repo/MomentRepository.kt` | 语义融合 | 本批接入 MomentArchiveLimits，其余保持本线 |
| `data/repo/RoleRepository.kt` | 不整文件覆盖 | 按需单项核对 |
| `data/repo/WorldRepository.kt` | 不整文件覆盖 | 按需单项核对 |
| `di/AppContainer.kt` | 不整文件覆盖 | 依赖本线组件图 |
| `domain/CloudLlm.kt` | 已语义融合 | configurationIssue 已接入 transportIssue |
| `domain/CloudTransportPolicy.kt` | 已语义融合 | 本批实现并单测 |
| `domain/LumaSettings.kt` | 已有等价 | 本线 forRole/连接解析已覆盖 |
| `domain/Membership.kt` | 不整文件覆盖 | 本线会员等级逻辑保留 |
| `inference/CloudChatClient.kt` | 已语义融合 | 请求边界强制策略、不跟随 3xx、错误脱敏 |
| `LumaApplication.kt` | 不整文件覆盖 | 仅按需核对初始化 |
| `MainActivity.kt` | 不整文件覆盖 | 仅按需核对 |
| `ui/chat/ChatScreen.kt` | 不整文件覆盖 | 本线 UI 已独立演进 |
| `ui/chat/ChatViewModel.kt` | 不整文件覆盖 | 本线语音/建议/记忆逻辑保留 |
| `ui/components/AttachmentImage.kt` | 不整文件覆盖 | 图片加载统一化留待 LumaImageLoader 评估 |
| `ui/components/IosIcons.kt` | 不整文件覆盖 | 设计资源差异 |
| `ui/components/LiquidGlass.kt` | 不整文件覆盖 | 设计资源差异 |
| `ui/components/LumaCard.kt` | 不整文件覆盖 | 设计资源差异 |
| `ui/components/LumaScaffold.kt` | 不整文件覆盖 | 设计资源差异 |
| `ui/components/MarkdownContent.kt` | 不整文件覆盖 | 本线渲染逻辑保留 |
| `ui/components/RoleAvatar.kt` | 不整文件覆盖 | 设计资源差异 |
| `ui/home/HomeScreen.kt` | 不整文件覆盖 | 角色删除提示已存在，仅核查 |
| `ui/home/MyScreen.kt` | 不整文件覆盖 | 按需核对 |
| `ui/LumaRoot.kt` | 不整文件覆盖 | 本线导航保留 |
| `ui/LumaViewModelFactory.kt` | 不整文件覆盖 | 依赖本线组件图 |
| `ui/models/ModelsScreen.kt` | 不整文件覆盖 | 本线模型页保留 |
| `ui/moments/CompanionScreens.kt` | 不整文件覆盖 | 本线朋友圈 UI 保留 |
| `ui/moments/MomentsScreen.kt` | 不整文件覆盖 | 本线多图/多角色 UI 保留 |
| `ui/moments/MomentsViewModel.kt` | 不整文件覆盖 | 本线多角色评论逻辑保留 |
| `ui/roles/PromptEditorScreen.kt` | 不整文件覆盖 | 本线 UI 保留 |
| `ui/roles/RoleChatSettingsScreen.kt` | 不整文件覆盖 | 本线 UI 保留 |
| `ui/roles/RolesScreen.kt` | 不整文件覆盖 | 本线 UI 保留 |
| `ui/settings/SettingsScreen.kt` | 语义融合 | API Key 输入仍需配合加密迁移做文案核对 |
| `ui/settings/SettingsViewModel.kt` | 不整文件覆盖 | 按需核对 |
| `ui/theme/LumaDesign.kt` | 不整文件覆盖 | 设计资源差异 |
| `ui/voice/VoiceCallScreen.kt` | 过时/不适配 | 保留本线 ASR 令牌/取消销毁/分句 TTS/hint-error 分离 |
| `voice/OfflineTts.kt` | 过时/不适配 | 保留本线 SpeechChunker 分句实现 |
| `res/values-en/strings.xml` | 不整文件覆盖 | 仅按新增文案单项补充 |
| `res/values/strings.xml` | 不整文件覆盖 | 仅按新增文案单项补充 |
| `res/values/themes.xml` | 不整文件覆盖 | 设计资源差异 |

## 三、本批实际落地（P1）

1. 移植 `DownloadResponsePolicy` 与 `MomentArchiveLimits` 及对应 JVM 测试。
2. `RangeDownloadClient` 改为手动逐跳跟随 3xx：每一跳都经过 `requireHttps`，公网 HTTP 与 TLS 降级在发出第二跳请求前拒绝；初始 URL 同样校验。本机/私网 HTTP 仍允许，以保留 LAN 模型镜像。
3. 朋友圈 ZIP 导入改为流式读取：不再把整包读入内存；限制条目数 2000、JSON 24 MB、单图 64 MB、解压总量 4 GB，并拒绝 `images/` 路径穿越。
4. `MemoryPolicy` / `MemoryScope` / `ModelBindingPolicy` / `BoundedTextImport` 经核对为本线已有等价实现，不移植。
5. PR #23 的 `VoiceCallManager`/`VoiceCallService`/`VoiceCallState`/`VoiceCallAudio` 与本线 `VoiceCallScreen` + `OfflineTts` + `SpeechChunker` 架构冲突，且前台服务收益与回归风险未验证，本轮不替换。

## 四、明确未做

- 未整体替换任何 `SettingsRepository`、`VoiceCallScreen`、`ChatViewModel`、`MomentRepository` 文件。
- 未合并 PR #23，未修改 `main`，未强推。
- `LumaImageLoader` 统一图片缓存/EXIF 仍待评估；`RoleReplySegment` 展示分段仍待评估；`RoleLikePolicy` 纯策略抽取仍待评估。
