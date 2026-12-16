# 臻 AI / Genn AI Android P2 开发报告

日期：2026-11-23  
分支：`feat/android-virtual-phone-parity-20261123`  
开发基线：`f593eae`（P1 HEAD）

## 1. 结论摘要

| 任务 | 源码 | JVM 单测 | 设备验收 |
|---|---|---|---|
| P0-1 会话草稿隔离/恢复 | 完成 | 通过 | 未做 |
| P0-2 已删除角色明确状态 | 完成 | 通过 | 未做 |
| P0-3 下载 HTTP 416 恢复 | 完成 | 通过 | 未做 |
| P1-4 多图片附件 | 完成 | 通过 | 未做 |
| P1-5 剪贴板图片粘贴 | 完成 | 通过 | 未做 |
| P1-6 会话列表分组 | 完成 | 通过 | 未做 |

最终验证：26 个测试套件、211 个 JVM 测试全部通过（0 失败、0 错误、0 跳过）；`compileDebugAndroidTestKotlin` 通过；`assembleDebug` 通过。设备级行为、Room v1–v16 迁移和真机性能均未验证，不能等同于真机验收通过。

## 2. 六项任务

### 2.1 P0-1 按会话保留输入草稿

- `data/prefs/ConversationDraftStore.kt`：SharedPreferences `luma_conversation_drafts`，键 `draft_<identityId>_<conversationId>`，复用现有 SharedPreferences，不新建数据层。
- `data/prefs/ConversationDrafts.kt`：内存态为 `ConcurrentHashMap`，与落盘状态分离。
- `ui/chat/ChatViewModel.kt`：`onDraftChange` 先更新内存再持久化；`stashDraft` / `restoreDraft` / `discardDraft` 接入身份切换、打开会话、新会话、删除会话、选角色、`onCleared`；发送成功落库后才清草稿，失败保留。
- 测试：`ConversationDraftsTest`，5 项。

覆盖：键隔离、保存/恢复、清除、发送失败保留等纯状态逻辑。快速切换、异步保存竞争、进程重建后的恢复未做设备验证。

### 2.2 P0-2 已删除角色的明确状态

实际缺陷：原 `RoleRepository.delete()` 在删除角色后执行 `UPDATE conversations SET roleId=0`，把会话永久降级成普通 Luma 会话，UI 无法再区分“角色已删除”，与 iOS 保留 `personaID` 的语义相反。

修复：

- `data/repo/RoleRepository.kt`：只删除角色，不再改写会话的 `roleId`；移除无用的 `ChatDao` 构造依赖，`di/AppContainer.kt` 同步。
- `domain/ConversationRolePolicy.kt`：`NO_ROLE / ACTIVE / DELETED` 与 `canSend()`。
- `ui/chat/ChatViewModel.kt`：从 `roles + currentConversationRole` 派生 `currentRoleDeleted`；发送、生成、定时投递、定时创建、快捷回复、自动记忆摘要统一拦截；发送失败保留草稿。
- `ui/chat/ChatScreen.kt`：显示“角色已删除，历史记录仅可查看；发送已停用”，禁用输入、图片、工具、快捷回复、通话；顶栏和消息署名不再回退成 Luma。
- `ui/home/HomeScreen.kt`：`roleId > 0 && role == null` 的会话行显示“角色已删除”。
- 资源：`values`、`values-zh`、`values-en` 的 `role_deleted`。
- 测试：`ConversationRolePolicyTest`，5 项。

覆盖：策略状态与发送约束；不覆盖 UI 渲染、角色恢复/重新选择交互和真实数据库删除流程。

### 2.3 P0-3 模型下载 HTTP 416 恢复

- `data/download/RangeDownloadClient.kt`：`ContentRangeParser` 支持 `bytes x-y/total` 与 `bytes */total`；严格校验 206 起点等于本地偏移、总长等于期望、end 合法；416 时读取服务器总长，不一致直接失败；本地已完整则进入校验，否则删残片后仅重试一次完整请求。
- 206 支持分段继续，最多 32 次；200 忽略 Range 时丢弃残片覆盖；无进展/超长失败，避免无限重试和错误追加。
- `data/download/ModelDownloadManager.kt`：接入 Range client；part 已等于期望大小时先 SHA-256，通过直接 rename 导入，损坏才删除重下；原 dest 校验保留。
- 测试：`RangeDownloadClientTest`，8 项，使用 JDK `ServerSocket` 自建 HTTP/1.1 服务。

覆盖：200/206/416、Content-Range 错位、完整文件零请求、长度不匹配、分段恢复、解析。未接真实 CDN/代理服务器验证。

### 2.4 P1-4 多图片附件

- Room v19：`data/db/Entities.kt` 增加 `MessageEntity.attachmentUris`（换行分隔路径，默认空串）；`AppDatabase.kt` 增加 `MIGRATION_18_19`，仅 `ALTER TABLE messages ADD COLUMN`，不删除/重建表、不改索引；`schemas/.../19.json` 已导出。
- `data/db/MessageAttachments.kt`：最多 4 张；编码/解码；新列优先，旧 `attachmentUri` 回退，过滤空值、重复、超限。
- `data/repo/ChatRepository.kt`、`FullBackupRepository.kt`、`backup/BackupImportPlanner.kt`：写入、备份、导入均包含新列，旧备份回退单图。
- `ui/chat/ChatViewModel.kt`：`pendingAttachments` 列表；逐张拷贝私有目录，部分失败保留成功项，超限提示；切换会话删除新拷贝；移除单张；发送成功落库后只清状态、不删除已引用文件；失败保留附件。
- `ui/components/AttachmentImage.kt`：复用 `rememberAttachmentBitmap` 缓存键，新增缩略图与 1/2/3–4 张网格。
- `ui/chat/ChatScreen.kt`：系统 `PickMultipleVisualMedia(4)`；横向缩略图、单张移除、`n/4`；气泡多图网格；全屏 `LazyRow` 分页预览。
- 测试：`MessageAttachmentsTest` 3 项、`Migration18To19Test` 1 项（JVM sqlite 真迁移）；`Migration18To19AndroidTest` 仅编译。

未做设备级 Photo Picker 多选、预览分页、部分失败恢复验证。

### 2.5 P1-5 剪贴板图片粘贴

- `domain/ClipboardPastePolicy.kt`：`normalize()` 去空、去重、最多 4 图；`mergeDraft()` 不覆盖原草稿，换行追加。
- `ui/chat/ChatViewModel.kt`：`onClipboardPasted` 文本并入草稿、图片复用多图拷贝流程；无内容/读取失败提示。
- `ui/chat/ChatScreen.kt`：仅点击“粘贴图片”时读取主剪贴板；遍历多个 `ClipData.Item`，图片 URI 按 mime 过滤，非图片 URI 取文本；异常/无权限捕获后提示；不注册监听器、不后台轮询。
- 资源：`tools_paste_image` 三语。
- 测试：`ClipboardPastePolicyTest`，4 项。

覆盖：策略归一化与草稿合并；无效 URI、跨应用权限、OEM 剪贴板差异未做设备验证。

### 2.6 P1-6 会话列表分组

- `domain/ConversationListGrouping.kt`：按 iOS 语义分为“置顶（群聊 + 单聊）”“未置顶多角色群聊”“普通会话”；分区内按 `updatedAt` 倒序；群聊角色筛选按成员 id，搜索覆盖群标题与成员名。
- `ui/home/HomeScreen.kt`：LazyColumn 插入“置顶会话”“多角色群聊”分区头；群聊行展示标题、成员名、更新时间、置顶标记；普通会话沿用原行与长按操作。
- `ui/LumaRoot.kt`：首页接收群聊列表；点击群聊 `close()` 后 `open(id)` 并压栈，新建群聊传 `null`。
- 未改 Room schema，复用 `GroupConversationEntity.isPinned/updatedAt`。
- 测试：`ConversationListGroupingTest`，4 项。

未做设备级分组滚动、置顶切换、群聊行点击验收；群聊行暂未提供长按置顶菜单。

## 3. 测试与构建

执行环境：JDK 21，Gradle 8.14.3，项目缓存 `/tmp/luma-p2-cache`。

- `:app:testDebugUnitTest`：26 suites，211 tests，0 failures，0 errors，0 skipped。
- 新增测试 30 项：P0-1 5、P0-2 5、P0-3 8、P1-4 4、P1-5 4、P1-6 4；基线 181。
- `:app:compileDebugAndroidTestKotlin`：成功（仅编译，未运行模拟器/设备）。
- `:app:assembleDebug`：成功；仅有既有 `libjnidispatch.so` strip 警告。
- Room v1–v16 历史 schema 设备级迁移验证缺口仍然存在；本轮只验证 v18→v19。

## 4. 实际发现并修复的缺陷

1. 删除角色会把关联会话永久降级成普通会话，无法显示删除状态。
2. 下载器缺少 416 分支，且未校验 206 起点/总长，存在错误追加和无限重试风险。
3. 多图附件新增列后，原备份序列化未包含该列，备份恢复会丢失多图；已同步备份/导入并保留旧单图回退。
4. P0-2、P1-4、P1-5 的接口变更导致旧 androidTest 无法编译（`RoleRepository` 构造参数、`Composer` 参数）；已同步测试调用，未删除测试或削弱断言。

## 5. 对 P1 性能优化的影响

- `VisibleAnswerCache` 未改动，长聊天增量缓存逻辑未触碰。
- 图片缓存键与 SingleFlight 未改动；`AttachmentImage.kt` 仅新增组件并复用既有缓存入口。
- Room v19 只加一列，未改 v18 索引；迁移为 additive `ALTER TABLE`。
- 自动记忆摘要取消/落库约束未改动。
- `RolesScreen` 非 Lazy 布局未重构。
- 本轮未重跑 P1 微基准，不能给出新的性能数字；也未观察到代码路径变化。

## 6. 尚未验证的设备行为

- 草稿：快速切会话、异步落盘竞争、进程被杀后恢复。
- 删除角色：真实删除后的首页/会话 UI、角色恢复或重新选择交互。
- 下载：真实服务器/CDN 的 416、代理篡改 Content-Range、断网恢复。
- 多图：Photo Picker 各版本/OEM、预览分页、发送失败后的附件恢复。
- 剪贴板：跨应用图片、无权限、超大剪贴板、OEM 差异。
- 会话分组：置顶排序、群聊行点击、滚动状态、键盘弹出。
- Room v1–v16 设备迁移；所有 androidTest 均未运行。

## 7. Git

P2 功能提交（从旧到新）：

- `210699b` P0-1 草稿
- `5da5aa9` P0-2 删除角色
- `d66fc13` P0-3 下载 416
- `a7dab25` androidTest 构造签名同步
- `91ab206` P1-4 多图附件
- `474dc0c` P1-5 剪贴板粘贴
- `605db6d` P1-6 会话列表分组
- 报告提交：本文件所在提交

代码 HEAD（报告提交前）：`605db6d45e7364eac6321311d8a3c9330abd3e24`。未合并 main、未 push、未创建 PR。

说明：本代理作业期间，另一代理向同一分支提交了 `ef57152 feat(watch)`（3 个 iOS watch 脚本）。该提交不是本代理创建或修改；本代理提交均基于其后的 HEAD 继续，未操作其他代理的模拟器、进程或工作树。

工作区：P2 文件全部提交后为干净状态（`git status --short` 无输出）。

## 8. 下一阶段建议

1. 在真机/模拟器运行现有 androidTest，并补 UI 测试：草稿进程重建、删除角色只读、群聊分区。
2. 用真实下载服务器回放 416/206/200 与中断场景，验证 SHA-256 与状态机。
3. 在 Android 13–16 及主要 OEM 上验收 Photo Picker 多图与剪贴板权限。
4. 补 Room v1–v16 历史 schema 迁移测试，再评估设备级迁移验收。
5. 重跑 P1 长聊天与图片解码基准，确认无回退后再考虑 `RolesScreen` LazyColumn。
