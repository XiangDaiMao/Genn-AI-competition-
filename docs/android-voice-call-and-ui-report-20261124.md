# 臻 AI Android：语音通话稳定化与全局 UI 优化报告（2026-11-24）

分支：`feat/android-virtual-phone-parity-20261123`（未改 main、未合并任何 PR、未强推）
仓库：`XiangDaiMao/222`，本地 `/Users/mihowqu/Developer/GennAI-dev/repo`
本轮起点：`54f0277` → 语音修复 `5b8878d` → 本轮 UI/质量 `281e1b8`、`e9f0787`

---

## 一、P0 语音通话：修的是真实链路缺陷

未重写引擎，按真实失败路径逐条定位。全部改动集中在
`ui/voice/VoiceCallScreen.kt`、`voice/OfflineTts.kt`、新增 `voice/SpeechChunker.kt`、`voice/VoiceTurnPolicy.kt`。

| 现象 | 根因 | 修复 |
| --- | --- | --- |
| ASR 重复 / 截断 | `onEndOfSpeech` 立刻置 `listening=false`，自动聆听在 `onResults` 回来前重启并销毁识别器；`onError` 把半句 partial 当最终结果提交 | 新增 `asrSession` 会话令牌，旧识别器迟到回调一律失效；只提交 `onResults` 最终结果；静音判定放宽到 1600/1300ms + 最短 400ms；统一入口 `submitRecognizedText` 增空白过滤与 1.8s 同句去重 |
| 空白提交 | 空串/纯空白仍进入发送流程 | `submitRecognizedText` 先判空；`VoiceTurnPolicy.shouldSubmit` 统一策略并加单测 |
| AI 播报被麦克风回灌 | 播报前只停不销毁，识别器可能仍在收音 | 播报前 `cancelOnly` 分支递增令牌并 `cancel()+destroy()`、置空实例；`beginListening` 增 `speaking` 守卫；播报后延迟 700ms 再开麦；通话进入 `MODE_IN_COMMUNICATION` 并在退出时还原原 mode/扬声器状态 |
| 回复后无法恢复聆听 | 自动聆听条件含 `error == null`，任何一次性错误永久锁死 | `error`（阻断）与 `hint`（非阻断）分离，自动聆听不再依赖 `error`；5s 超时改 8s 且只写 hint；TTS 无音色/启动失败保留文字回复并继续下一轮 |
| 长回复整段没声音 | `OfflineTts` 超过 `getMaxSpeechInputLength()` 直接 `return false` | 新增 `SpeechChunker`（160 字/句、24 字合并阈值、按 `。！？!?；;` 与换行切分），逐句 `QUEUE_ADD`，用 `pendingUtterances` 等全部 `onDone` 才算播报完成 |
| 角色人格/记忆/独立模型未进语音 | 提示链本就共用，真正缺口在 `LumaSettings.forLocalCall`：云端角色会借用全局 `selectedModelId`（可能为 0 导致开不了通话） | 只要 `role.defaultModelId > 0` 就优先使用角色自己的模型，通话强制 `cloud = CloudSettings()` 不带云端凭据；新增单测断言不污染全局模型、不携带 apiKey |
| 打断 / 静音 / 后台 / 挂断 | — | 生成中麦克风按钮变「打断」；静音同时停播报；退后台记住 `autoRelistenPref` 并在回前台恢复；`endCall` 清播报、取消生成、复位偏好 |

本轮新增修复（`281e1b8`）：`cancelOnly` 只 `cancel()` 时系统识别器仍会回调
`ERROR_CLIENT`，在 AI 播报期间被误显示为「识别被中断」。现已在取消路径直接销毁实例并递增令牌。

**证据等级**：编译通过；语音 4 个测试类通过；**未做真机/模拟器通话验收**，ASR/TTS 为设备行为，本轮无法实测（见第五节）。

---

## 二、P1 全局 UI：源码级修复（无模拟器截图）

> 2026-11-24 17:30 补记：用户随后在 Pixel 9 Pro API 36 模拟器完成 4 笔全局 UI 提交的实测与截图验收，并据截图反馈修复 11 个文件；本轮结论与验证等级见 `docs/android-release-candidate-report-20261124.md` 第八节。本机 `adb devices` 仍为空，47/47 仪器测试为用户报告，未独立复跑。

模拟器三条路径均失败（HVF `HV_DENIED`；`-accel off` 要求 `ANDROID_I_WANT_MY_TCG`；强制 TCG 被 `Killed: 9`），
`adb devices` 始终为空，因此本轮**没有逐屏截图**，只做可编译、可静态验证的修改，未做大重构、未新增设计令牌。

1. **小屏（320dp）朋友圈评论多选页**：`已选 N 人` 与 `全选 / 取消全选` 由同一 Row 改为两行，消除挤压换行。
   `ui/moments/MomentGenerationScreen.kt`。
2. **触控区无障碍**：朋友圈「更多」32→48dp、用户评论删除 28→48dp、聊天快捷建议关闭 32→48dp。
   这三处正是 PR #23 已修而本分支仍缺的项，属于合并时容易丢失的成果，先在本线补齐。`MomentsScreen.kt`、`ChatScreen.kt`。
3. **液态玻璃正确性**：`chatBubbleSurface` 里 `border(...)` 在 `Modifier.then{}` 内使用隐式接收者，导致同一条 `clip/background` 链被重复挂两次；改为显式 `Modifier.border`。`LiquidGlass.kt:138`。
4. **字体层级统一**：多图气泡 `+N` 角标从 `MaterialTheme.typography.titleMedium` 改为设计令牌 `Luma.type.cardTitle`。`AttachmentImage.kt`。
5. **质量门禁**：`lintDebug` 由 24 errors 降到 **0 errors / 76 warnings**——`refractedPageGlass` 标注 `@RequiresApi(33)`（调用点已有 `SDK_INT >= 33` 守卫）、`windowLightNavigationBar` 加 `tools:targetApi=27`、file:// 模型导入 filter 标注 `tools:ignore="AppLinkUrlError"`。这些是静态可验证的修复，不改运行时行为。

已核对为**无需改动**：`LumaDesign.kt` 令牌齐全（明暗色、圆角 sm/md/lg/pill/dock、间距、11 级字号、阴影、动效）；
`HomeScreen` 四 Tab + 液态玻璃 Dock 结构完整；聊天顶栏仅「返回/通话/更多」三个 48dp 玻璃圆钮，320dp 下不拥挤；
通话页控件为 84dp×3 + 96dp 头像，320dp 可容纳。硬编码颜色集中在虚拟手机 OS 界面（刻意）与深色全屏通话页（刻意）。

仍未做：逐页像素级核对（字体实际渲染、深色模式对比度、卡片留白与圆角在真机上的观感）——没有设备就没有结论。

---

## 三、P2 跨平台 / PR 核对

- **PR #22**：head `e561b89` 已是本分支祖先（`merge-base --is-ancestor` 为真），其 Android 改动已在，无丢失风险。
- **PR #23**（`[Android] Mini 审查联合整合`，head `16e3228`，Draft）：**不是祖先**，merge-base `2d3f93f`。
  我方 121 个 `app/src/main` 改动文件中 **48 个与 PR #23 重叠**（`ChatViewModel.kt`、`ChatScreen.kt`、`HomeScreen.kt`、`Moments*`、`AppDatabase.kt`、`SettingsRepository.kt`、`VoiceCallScreen.kt`、`LumaDesign.kt` 等），
  PR #23 另有 38 个我方不存在的文件（`VoiceCallManager.kt`、`IncomingCallManager.kt`、`MemoryPolicy.kt`、`ApiKeyCipher.kt`、`CloudTransportPolicy.kt`、`LumaImageLoader.kt` 等）。
  结论：**必须按文件语义合并，禁止整文件覆盖**；PR #23 把通话迁到前台服务/`VoiceCallManager`，与本轮 `VoiceCallScreen` 修复正面冲突，合并时要保留本轮的 `asrSession`、`hint/error` 分离、分句播报与 `autoRelistenPref`。
- **两项真实安全缺口**（相对 PR #23，本分支未做）：API Key 仍明文存 DataStore；云请求无 HTTPS/传输策略校验且 `usesCleartextTraffic=true`。未擅自引入半套加密迁移（会破坏现有用户密钥），建议按 PR #23 的 `ApiKeyCipher` + `CloudTransportPolicy` 整体迁入。
- **功能矩阵纠偏**：`docs/ANDROID-IOS-FEATURE-DIFF-2026-11-23.md` 顶部已加 2026-11-24 复核段，纠正「只支持单图/无多选」「无粘贴图片」「切会话丢草稿」「会话列表无分组」四条已过时结论，并给出源码证据，避免后续重复开发。

### 回归测试证据（JVM）

`gradle :app:testDebugUnitTest --no-build-cache`：**226 tests / 0 failures / 0 errors**（29 个测试类），含本轮新增
`SpeechChunkerTest`(5)、`VoiceTurnPolicyTest`(5)、`ChatModelReadinessTest` 新增用例。

与本轮 P2 要求直接相关的既有覆盖：
朋友圈多角色评论策略 `MomentCommentPolicyTest`；角色隔离 `ConversationRolePolicyTest`；多图附件 `MessageAttachmentsTest`（旧单图回退、多图去重、上限 4 张）；备份恢复 `BackupFuzzTest`、`BackupImportPlannerTest`；迁移 `Migration17To18Test`、`Migration18To19Test`；跨端契约 `CrossPlatformParityTest`、`VirtualPhoneParityTest`。

---

## 四、验证等级（严格区分）

| 项目 | 结果 | 说明 |
| --- | --- | --- |
| 编译 | ✅ 通过 | `:app:compileDebugKotlin` EXIT=0（`/tmp/compile-p1b.log`、`/tmp/compile-p1c.log`） |
| JVM 单测 | ✅ 226/226 | 禁用构建缓存强制重跑（`/tmp/test-full3.log`） |
| Debug 构建 | ✅ 通过 | `:app:assembleDebug`，APK 328M（`/tmp/assemble-p1.log`） |
| Lint | ✅ 0 errors / 76 warnings | `/tmp/lint-p1b.log` |
| 模拟器 | ❌ 不可用 | HVF 拒绝 / TCG 被 kill，`adb devices` 为空；**无截图** |
| 真机 | ❌ 未执行 | 无设备；**语音识别/播报回声抑制等设备行为未验收** |
| 仪器化测试 | ❌ 未执行 | `androidTest` 需设备（含 `IdentityIsolationTest` 等） |

---

## 五、剩余问题与下一阶段建议

1. **真机语音验收是唯一未闭环项**：需要实际跑「连续 10 轮对话 / 播报中打断 / 静音 / 免提 / 后台返回 / 挂断重进」，重点看识别重复率、首字延迟与 TTS 回灌；代码层已按上述机制处理，但设备侧参数（各 ROM 的 `EXTRA_*` 支持度）只能实测。
2. **PR #23 合并方案**：先合并 `ApiKeyCipher`/`CloudTransportPolicy`/`MemoryPolicy` 等独立文件，再逐文件语义合并 48 个重叠文件；`VoiceCallManager` 迁移必须在保留本轮修复的前提下做，不能回退。
3. **UI 逐屏核对**：待有可用模拟器或真机时，按「信息/聊天/角色/朋友圈/虚拟手机/设置/通话」七页截图对照 iOS，重点看 320dp、深色模式与大字模式。
4. **会话列表「角色已删除」提示**：矩阵里仍是真实差异，可低成本补齐（行副标题显示状态）。
5. **模型下载 416 分支**：Android 缺专门处理，属既有差异，未在本轮改动。

---

## 六、提交

| SHA | 内容 |
| --- | --- |
| `5b8878d` | P0 语音链路修复（识别令牌、hint/error 分离、分句播报、通话模型选择） |
| `281e1b8` | 触控区/小屏布局、取消识别彻底失效旧回调、`chatBubbleSurface` 修饰符链、`@RequiresApi(33)` |
| `e9f0787` | Lint 归零（主题/清单标注）+ 多图角标字号统一 |
| `25d78f1` | 首页顶栏 `height` → `heightIn(min)`，放大字体/大字号设置下不裁切标题 |
