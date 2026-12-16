# 臻 AI Android 安全收口与稳定性报告（2026-11-24）

分支：`feat/android-virtual-phone-parity-20261123`
起点：`29e6a74`
本轮提交：`d3e647e`（P0）、`1a4b9db`（P1）、`8210b35`（P2）。

> 后续第二轮：朋友圈 ZIP 导入收口、凭据/网络回归与设备验收矩阵见 `docs/android-release-candidate-report-20261124.md`。

## 一、P0：真实安全缺口已修复

### 1. API Key 全量加密

- 新增 `data/prefs/ApiKeyCipher.kt`：`AndroidKeystoreApiKeyCipher` 使用 Android Keystore `AES-256-GCM`，别名 `genn_cloud_api_keys_v1`，随机 IV，信封前缀 `genn-keystore-v1:`。
- 覆盖范围：全局 `cloud_api_key`、所有服务商 `cloud_profile_<provider>_key`、`cloud_connections_v1` JSON 的 `key` 字段。
- 写入路径统一加密：`setCloudApiKey`、`saveCloudProfile`、`writeConnections`、`activate`。
- `switchCloudProvider` 仅搬运密文，不解密、不落明文。
- `deleteConnection` 改为先解密再比较，避免密文与明文永远不等而留下孤立凭据。

### 2. 向后兼容、幂等迁移

- 启动时在单个 `dataStore.edit` 内执行 `migratePlaintextApiKeys()`：要么全部成功，要么整体回滚。
- 已带前缀的值不二次加密；迁移失败仅记录异常类型，不打印凭据。
- 解密失败（密文损坏 / Keystore 失效）不抛到 UI、不删除密文；`CloudSettings.accessIssue` 提示「已保存的 API 密钥无法解密，请重新填写密钥；原有配置不会被删除」。
- 补丁：当某条密钥不可读时，用户保存其他配置或切换连接不得把该条写成空串；`writeConnections` / `activate` / `saveCloudProfile` 会保留原密文。

### 3. 公网 HTTPS 强制、私网 HTTP 兼容

- 新增 `domain/CloudTransportPolicy.kt`：公网 HTTP 拒绝、HTTPS 允许；`localhost`、`.local`、`::1`、IPv6 ULA/link-local、10/127/172.16-31/192.168/169.254 允许 HTTP。
- 设置页 `configurationIssue` 接入 `transportIssue`；局域网 HTTP 给出明文风险提示。
- 真实请求边界：`CloudChatClient.streamEvents` 建立连接前再次校验；`instanceFollowRedirects=false`，3xx 返回「Redirect refused; credentials will not be forwarded」，不转发凭据、不跟随跳转。
- 日志核查：全仓库无打印 API Key 的日志；服务端回显密钥时错误文本经 `redactKey` 脱敏。

### 4. 模型下载链路

- `DownloadResponsePolicy`：公网 HTTP 与 HTTPS→HTTP 降级拒绝，仅回环/私网可明文（兼容局域网模型镜像）。
- `ModelDownloadManager.openWithRedirects` 与 `RangeDownloadClient` 的每一跳都经 `resolveRedirect` 校验协议，降级在发出下一跳请求前失败。
- 朋友圈 ZIP 导入改为流式：不再整包读内存；条目上限 2000、JSON 24 MB、单图 64 MB、解压总量 4 GB，路径仅允许 `images/<安全文件名>`，拒绝 `..` 与空字节。

### 5. 自动化测试

新增/覆盖：

- `SettingsCredentialMigrationTest`：迁移值不变、幂等不双加密、失败保留明文、损坏密文提示且保留原值、新写入加密与删除比较、不可读密文在其他保存后仍保留。
- `CloudTransportPolicyTest`：公网/HTTPS/私网矩阵（含 IPv6）、畸形主机与伪装主机、LAN 提示。
- `CloudTransportEnforcementTest`：公网明文在 socket 建立前被拒；loopback 302 不跟随；服务端 401 回显密钥不出现在错误文本。
- `DownloadResponsePolicyTest` / `RangeDownloadClientTest`：重定向降级拒绝、416 现有用例回归。
- `MomentArchiveLimitsTest`：路径穿越、JSON 膨胀、条目字节上限。
- `VoiceCallbackGateTest`：取消后迟到回调、识别器被替换、通话结束、快速重启只保留最新会话。

结果：**253 个 JVM 单元测试，0 失败**；`:app:lintDebug` **0 errors / 77 warnings / 15 hints**；`:app:assembleDebug` 成功。

## 二、P1：PR #23 逐文件整合

清单见 `docs/pr23-integration-inventory-20261124.md`：86 个 PR 文件 = 50 重叠 + 36 独有，已逐文件标注「已有等价 / 已移植 / 已语义融合 / 待评估 / 过时或不适配 / 不整文件覆盖」。

关键结论：

- `MemoryPolicy`、`MemoryScope`：本线 `MemoryRepository.promptFor` 已按身份/角色/世界观过滤并剔除 `localOnly`，`AppDatabase` v19 已含记忆表；PR 为 v13 旧实现，不移植。
- `ModelBindingPolicy`：本线 `LumaSettings.forRole` 已解析 `local/cloud/connection:`，无重复开发。
- `BoundedTextImport`：本线备份导入已有 `BoundedZipReader` + `BackupFormat` 限额，无调用点。
- `LumaImageLoader`、`RoleReplySegment`、`RoleLikePolicy`：有价值但改造面大/非安全阻塞，标记待评估。
- PR 的 `VoiceCallManager` / `VoiceCallService` / `VoiceCallState` / `VoiceCallAudio` 与本线 `VoiceCallScreen` 架构冲突，**未替换**；ASR 会话令牌、取消后销毁识别器、迟到回调拦截、分句 TTS、hint/error 分离、恢复聆听、模型选择均保留。
- Room 迁移：PR 止于 v13，本线 v19，PR 迁移不适用。
- 未整体覆盖 `SettingsRepository.kt`、`ChatViewModel.kt`、`MomentRepository.kt`、`VoiceCallScreen.kt` 任一文件。

## 三、P2：稳定性核查结果

### 已自动验证

- 语音：`VoiceCallbackGate` 已接入 `VoiceCallScreen` 的 `alive()`，覆盖取消竞争与迟到回调；`SpeechChunkerTest` 验证分句不丢字、硬切上限；`VoiceTurnPolicyTest` 验证 1.8s 去重。
- 模型下载：`ModelDownloadManager` 实际构造 `RangeDownloadClient`，416 分支有实现与回归测试；本轮核对了 416 → 重置残片 → 重新请求的调用链。
- 朋友圈多角色评论：`MomentsViewModel.generateComments` 去重角色、并发上限、单角色失败可重试、运行中重复点击忽略、取消保留已写评论；`MomentRepository.generateComment` 校验身份所有权、禁止角色评论自己、仅自己可见/指定可见范围。
- 身份隔离：`MomentRepository.requireOwned` 在删除/点赞/评论前校验 `identityId == currentId`。
- 多图附件：聊天侧 `PickMultipleVisualMedia(MAX_MESSAGE_ATTACHMENTS)`、超限截断提示、1/2/3/4 张布局与 `+N`、全屏画廊均在调用链中。
- 角色删除提示：**实际位于 `ui/roles/RolesScreen.kt:211` 的确认弹窗，不在 `HomeScreen.kt`**；功能存在，无需重复开发。
- 备份：全量备份 `FullBackupRepository` 不包含朋友圈；朋友圈使用独立 ZIP 导出/导入（`MomentRepository.exportTo/importFrom`），本轮已为导入加上限额。这是既有产品边界，不是本轮引入的缺陷。

### 未验证 / 需真机验收

- Android Keystore 真机加解密、进程杀死后重启再解密、旧版本明文数据升级迁移。
- 真实设备上的公网 HTTP 拒绝、局域网 HTTP 提示、401/重定向凭据边界。
- 语音 ASR 真机取消/迟到回调、TTS 分句播放、断线恢复聆听；**无麦克风/无设备，未验收**。
- 朋友圈 ZIP 超大包/损坏包在设备上的提示与回滚；多角色评论真实模型调用。
- 模型下载真实 416 续传与服务端重定向降级。
- 模拟器本轮未重试：此前 HVF `HV_DENIED`、TCG `Killed: 9`、`adb devices` 为空，重复同一路径无收益。所有设备侧结论标记「未验收」。

## 四、遗留问题

1. `LumaImageLoader` 统一缓存/EXIF 未移植，当前图片解码分散在 `AttachmentImage` / `MomentsScreen`。
2. `RoleReplySegment` 动作/台词展示分段未实现；仅 TTS 分句已覆盖。
3. 前台服务化语音通话的收益与回归风险未验证，按约束未做。
4. `AndroidManifest.xml` 仍保留 `usesCleartextTraffic="true"`，用于兼容局域网 HTTP 与模型镜像；公网限制在应用层强制。
