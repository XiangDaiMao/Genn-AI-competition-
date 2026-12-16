# iOS → Android 功能与 UI 差异核对（2026-11-23）

> **2026-11-24 复核修正（本节优先于下方旧结论）**：以下旧条目在 `feat/android-virtual-phone-parity-20261123` 上已过时，
> 逐条给出当前证据，避免后续代理按旧结论重复开发：
>
> | 旧结论 | 当前事实 | 证据 |
> | --- | --- | --- |
> | 聊天只支持单图、无多选 | 支持最多 4 张：`PickMultipleVisualMedia(MAX_MESSAGE_ATTACHMENTS)`、`attachmentUris` 多值列、1/2/3/4 张堆叠布局与 `+N` 角标、全屏画廊 | `ui/chat/ChatScreen.kt:238`、`data/db/Entities.kt` `attachmentUris`、`ui/components/AttachmentImage.kt:140` |
> | 无剪贴板图片入口 | 工具菜单已有「粘贴图片」 | `ui/chat/ChatScreen.kt` `onPasteClipboard` |
> | 切会话丢草稿 | 草稿按 identity+conversation 落盘，切回可恢复 | `data/prefs/ConversationDraftStore`、`ChatViewModel.kt:210/309` |
> | 会话列表无 Section / 群聊分组 | 已有「置顶会话」「多角色群聊」Section 与 `GroupConversationRow` | `ui/home/HomeScreen.kt:297/319/332` |
>
> 仍未解决的真实差异保留在下方（尤其「已删除角色」提示、`416` 分支、像素级视觉）。

> 方法：直接对 `ios/LumaLocal/` 源码与 `app/src/main/java/com/luma/local/` 做逐项 grep 取证，
> 每条结论都标了证据位置。**没核对到的写「未核对」，不推测**。
> 旧文档 `docs/ANDROID-IOS-FEATURE-DIFF.md`（2026-11-16 基线）中「快捷回复条数与字数不一致」一条已过期，见第三节。

## 一、确认的实质差异（需要处理）

### 1. 聊天多图附件：iOS 支持 1 / 2–3 / 4+ 张的堆叠布局与全屏画廊，Android 只支持单图

- iOS：`ios/LumaLocal/UI/Chat/PhotoStackView.swift:29` 按附件数量分 `.none / .single / .grid / .stack` 四态渲染，
  `.fullScreenCover` 打开 `PhotoGallery(attachments:initialIndex:)` 支持左右翻页与索引定位。
- Android：`MessageEntity.attachmentUri` 是一个字符串（`data/db/Entities.kt:219`），
  气泡只渲染这一张（`ui/chat/ChatScreen.kt:1239`），云端生成也只挑这一张（`ui/chat/ChatViewModel.kt:934`），
  选图入口没有多选（`ui/chat/` 内无 `PickMultipleVisualMedia` / `GetMultipleContents`）。
- 影响面（改造前必须一起改，否则数据/备份会分裂）：
  1. `messages.attachmentUri` → 需要多值列（如 `attachmentUris` TEXT，分号或 JSON），并新增 Room 迁移（v18→v19）；
  2. `ChatRepository.addMessage`、`ChatViewModel.sendMessage`、云端多模态请求参数列表；
  3. `FullBackupRepository` 的消息序列化与 `BackupImportPlanner` 的字段映射（须兼容旧单值备份）；
  4. 生成语境只取「最近一条用户消息的图片」，多图时需明确取几张（iOS 取全部）。
- 本轮**未实施**：属于功能新增而非性能优化，且需要设备验证布局与画廊手势。

### 2. 平台独占能力（Android 侧不存在，属预期差异，不移植）

| 能力 | iOS 实现 | Android 现状 |
| --- | --- | --- |
| Siri / App Intents | `ios/LumaLocal/Siri/` | 无（Android 无对应系统入口） |
| Apple Watch 配套 | `ios/LumaLocal/Watch/`、`ios/LumaWatch/` | 无（可对应 Wear OS，未规划） |
| Live Activity / 灵动岛 | `ios/LumaLocal/LiveActivity/` | 无（可对应前台通知，未规划） |

## 二、本轮已核对为「一致或等价」的项目（附证据）

| 功能 | iOS 证据 | Android 证据 |
| --- | --- | --- |
| 快捷回复条数与字数 | `ChatInteractiveFeatures.swift:220` maxSuggestions=4、提示词 28 字 | `ui/chat/ChatViewModel.kt:1548/1550/1552` = 4 / 28 / 50（与 iOS 完全一致） |
| 世界二维码导入 | `UI/Moments/WorldQRImportScreen.swift` | `ui/worlds/WorldQrImportScreen.kt`、`domain/WorldQrTransfer.kt` |
| 聊天记录迁移 | `UI/Moments/ChatMigrationScreen.swift` | `ui/settings/ChatMigrationScreen.kt` |
| 朋友圈导出 / 导入 | `UI/Moments/MomentBackupScreen.swift`（独立页） | `ui/settings/SettingsScreen.kt:110–113`（导出/导入入口，功能等价，UI 形态不同） |
| 聊天壁纸 | `UI/Chat/ChatWallpaperViews.swift` | `ui/chat/ChatInteractiveDialogs.kt:56 ChatWallpaperOverlay`、`ChatWallpaperDialog` |
| 消息操作菜单 | `UI/Chat/MessageActions.swift`（复制/重新生成/删除） | `ui/chat/ChatScreen.kt` 长按菜单（复制/编辑/反应/重新生成/删除，超集） |
| 地点卡片 / 思考链 / 火花 | iOS 交互组件 | `ChatInteractiveDialogs.kt:163 LocationCardDialog`、`:209 ThoughtLinkDialog`、`:270 SparkDialog` |
| 来电界面 | `UI/Incoming/IncomingCallScreens.swift` | `ui/incoming/IncomingCallScreens.kt` |
| 虚拟手机 | `UI/Personas/VirtualPhoneScreens.swift` | `ui/roles/VirtualPhoneScreen.kt` + `VirtualPhoneViewModel` |
| 记忆界面 | `UI/Moments/MemoryViews.swift` | `ui/moments/MemoryScreen.kt` |
| 故事世界观 / 关系 | `UI/Moments/StoryWorldViews.swift`、`StoryWorldRelations.swift` | `ui/worlds/`、`domain/` 世界观实现 |
| 角色预设 | `UI/Personas/PersonaPresets.swift` | `data/db/PromptPresetDao` + `ui/roles/PromptEditorScreen.kt` |
| 模型下载 / 连接测试 | `UI/Models/ModelDownloadsScreen.swift`、`UI/Connections/ConnectionTestView.swift` | `ui/models/ModelsScreen.kt`、`ui/settings/` 云端连接页 |

## 三、旧文档需要修正的一处（已过期）

`docs/ANDROID-IOS-FEATURE-DIFF.md` 第 123 行记「快捷回复 Android 3 条 / iOS 4 条，字数 25 vs 28」。
实测当前代码：Android `QUICK_REPLY_MAX_SUGGESTIONS = 4`、`QUICK_REPLY_MAX_CHARS = 28`、
`QUICK_REPLY_PARSE_MAX_CHARS = 50`，与 iOS `maxSuggestions = 4`、提示词 28 字完全一致。
该条应改为已对齐；旧文档仍保留原样是因为其包含 2026-11-16 的历史上下文，本文件作为最新核对结果。

## 四、逐项核对结果（2026-11-23 第二轮，源码级）

> 上一版标为「未核对」的 5 项已全部落到源码；能确认等价的写等价，能确认差异的写差异。
> 仍无 iOS 模拟器截图，因此**像素级间距/颜色/动效未核对**，不得把下表当作视觉验收结论。

### 4.1 输入区：语音手势 / 行数 / 草稿

| 项目 | iOS | Android | 结论 |
| --- | --- | --- | --- |
| 按住说话/拖动取消 | `ChatComposer.swift` 全文无录音手势，语音入口是独立通话（`onCall`） | `ChatScreen.kt:1648` 工具菜单「语音通话」，无输入区录音手势 | **一致**：双方都没有「按住录音、拖动取消」；上一版文档的该项前提不成立 |
| 输入框行数与最小高度 | `lineLimit(1...6)`、`minHeight 38`（`ChatComposer.swift:156/171`） | `heightIn(min=38.dp, max=144.dp)`、`maxLines=6`（`ChatScreen.kt:1674/1676`） | **一致** |
| 草稿存储 | 按会话 ID 存内存字典，切会话保留各自草稿（`ChatStore.swift:677–704`） | 单个 `draft: MutableStateFlow`，`selectConversation/selectRole` 调用 `clearComposer()` 清空（`ChatViewModel.kt:195/559/574`） | **真实差异**：Android 切走再切回会丢草稿 |
| 图片粘贴 | plus 菜单有「粘贴图片」（`ChatComposer.swift:120`） | 无剪贴板图片入口，仅系统选图 | **真实差异**（与多图附件同属附件体系，见 1.1） |
| 附件数量 | 多附件横向列表 + 逐张删除 | 单张 `pendingAttachment` | **真实差异**（已在第 1 节记录） |

草稿只存内存、进程重启丢失这一点双方一致；差异在「切会话是否保留」。Android 当前行为与 `ChatStore.swift:677` 注释里写的「对齐 Android」相反，属于需要后续修的功能差异。

### 4.2 会话列表：未读 / 分组 / 已删除角色

| 项目 | iOS | Android | 结论 |
| --- | --- | --- | --- |
| 未读标记 | 行首蓝色圆点 + 「未读」无障碍标签（`ConversationListScreen.swift:457`） | 标题前 8dp 圆点（`HomeScreen.kt:767`） | **等价**，视觉尺寸/颜色未像素级核对 |
| 置顶分组 | 「置顶会话」Section，群聊与会话分列；普通群聊另有「多角色群聊」Section（`ConversationListScreen.swift:53–73`） | 单层 LazyColumn，按 `isPinned DESC, updatedAt DESC` 排序，行内显示「置顶」文字（`Daos.kt:63`、`HomeScreen.kt:777`） | **UI 结构差异**：Android 无 Section 标题、无群聊独立分组 |
| 已删除角色 | 副标题明确显示「角色已删除」，不静默显示旧名（`ConversationListScreen.swift:459` 附近） | 角色缺失时 `RoleAvatar` 与标题回退到 `displayTitle`（`HomeScreen.kt:760/775`），无删除提示 | **真实差异** |
| 长按菜单 | 置顶/删除/标为已读 | 置顶/标为已读/标为未读/删除等 | Android 为超集 |

### 4.3 角色头像：裁剪 / 灰度 / 降级

| 项目 | iOS | Android | 结论 |
| --- | --- | --- | --- |
| 裁剪 | `scaledToFill` + 圆形/圆角形状裁切，居中（`PersonaAvatarView.swift:100` 起） | `ContentScale.Crop` + `Bitmap.createBitmap` 居中方形裁切（`RoleAvatar.kt:100` 起） | **等价** |
| 灰度 | 源码无 grayscale/saturation 处理；照片原色显示 | 无 `ColorFilter`/灰度处理；照片原色 | **一致**：上一版「iOS 灰度策略」前提不成立 |
| 无照片降级 | SF Symbol，空/默认符号时用姓名首字母，强调色底（`PersonaAvatarView.swift:160–205`） | 渐变字母头像（`iosStyle` 时浅蓝底蓝字） | **视觉差异**，非功能缺失 |
| 缩略图缓存 | `AvatarThumbnailCache`，32MB，按文件名+像素尺寸键（`PersonaAvatarView.swift:12–58`） | `DecodedImageCache` + 文件修改标识键（`RoleAvatar.kt:90`） | Android 键含 mtime，覆盖旧图会失效；iOS 仅按文件名，覆盖同名照片理论上可能命中旧缩略图（未实测） |

### 4.4 模型下载：断点续传 / 校验

| 项目 | iOS | Android | 结论 |
| --- | --- | --- | --- |
| Range 续传 | 有，206 才追加；200 从头覆盖；严格校验 `Content-Range`，不匹配报 `invalidRange`（`ModelDownload.swift:25–33`） | 有，206 追加、200 从头；服务器忽略 Range 时删残片重下；只校验 `Content-Range` 总大小（`ModelDownloadManager.kt:231–253`） | **基本等价**；Android 不逐字节校验 `Content-Range` 起点 |
| 完整性校验 | SHA-256 + 大小；不匹配丢弃残片（`ModelDownload.swift:4–12`） | SHA-256 + 期望大小（`ModelDownloadManager.kt:340–352`） | **等价** |
| 断点失效处理 | Range/大小/校验失败或 416 时丢弃 partial 重下 | Range 被忽略、大小不符时从头下载；校验失败的处理需继续核对 | **iOS 更细**，Android 缺 `416` 专门分支 |

### 4.5 定时角色消息：重试退避

| 参数 | iOS | Android | 结论 |
| --- | --- | --- | --- |
| 发送中超时 | 90s（`ChatStore.swift:1389`） | `RETRY_BACKOFF_MILLIS = 90_000`（`ScheduledMessageRepository.kt:28`） | **完全一致** |
| 引擎忙碌退避 | 20s（`ChatStore.swift:1414`） | `BUSY_BACKOFF_MILLIS = 20_000`（`:29`） | **完全一致** |
| 真失败 | `status=failed`，`nextAttemptAt=nil`，不自动重试（`:1417`） | `markFailed` 置 failed、`nextAttemptAt=0`（`:106–115`） | **一致** |
| 重试计数 | 每次发送 `retryCount+1`（`:1390`） | `markSending` 时 `retryCount+1`（`:83`） | **一致** |

## 五、仍未核对（不得当作结论）

- 上述所有条目的**像素级**间距、字号、颜色、圆角、动效曲线；本文件只做源码行为核对。
- iOS 相册多选/粘贴图片的失败提示与 Android 系统选图取消路径的 UX 一致性。
- Android 模型下载在 HTTP 416、代理返回异常 `Content-Range` 时的实际恢复行为（需设备/网络故障注入）。
- 会话列表 Section 标题若补齐，需先确认与 Android 现有吸顶头部/滚动联动的交互，不能只按 iOS 结构照搬。
