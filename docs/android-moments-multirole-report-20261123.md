# 臻 AI / Genn AI Android 朋友圈多角色评论开发报告

日期：2026-11-23 夜间开发，2026-11-24 交付  
分支：`feat/android-virtual-phone-parity-20261123`  
开发基线：`2afef9c`（虚拟手机 / Watch 收尾提交）

## 1. 结论摘要

| 任务 | 源码 | JVM 单测 | 设备验收 |
|---|---|---|---|
| 朋友圈入口收敛（无独立“广场”） | 核查确认：本就不存在，无需删改 | 不适用 | 未做 |
| 多角色评论：单选改真多选 | 完成 | 通过 | 未做 |
| 批量生成进度 / 取消 / 失败重试 / 防重 | 完成 | 通过 | 未做 |
| 评论可见范围收敛 | 完成 | 4 例通过 | 未做 |
| 评论提示词角色个性强化 | 完成 | 文案类无法断言，未单测 | 未做 |
| 第二批 语音通话诊断修复 | **未开始**，代码未改 | — | — |
| 第三批 全局 UI 优化 | **未开始**，代码未改 | — | — |
| 第四批 P2 复核与回归 | **未开始** | — | — |

本轮验证：`compileDebugKotlin` 通过；全量 `testDebugUnitTest` 27 个测试套件 / 215 个用例，0 失败、0 错误、0 跳过；`assembleDebug` 成功，产物 `app/build/outputs/apk/debug/app-debug.apk`（约 328 MB，debug 未裁剪）。**未做任何真机/模拟器交互验收**，因此不能等同于设备验收通过。

## 2. 任务细节

### 2.1 “取消广场”：Android 本就不存在独立广场，未做删除

核查方式与结果：

- 在 `app/src/main` 的 Kotlin 与 XML 中检索“广场 / Plaza / Square”，仅命中 `AttachmentSquareImage`（聊天方图缩略组件），与广场功能无关。
- 主页 `ui/home/HomeScreen.kt` 只有 4 个平级 Tab：信息、角色、朋友圈、我的（`HomeTab.Messages/Roles/Moments/Me`）。
- 朋友圈唯一入口为 `HomeScreen.kt:250` 的 `MomentsScreen`；生成页路由在 `LumaRoot.kt`。

结论：没有可删的重复页面、入口、导航或展示逻辑，**本轮不执行删除动作**。`moments`、`moment_likes`、`moment_comments` 三张表及用户已有动态、评论、点赞数据均未触碰。未新增公共推荐流、陌生人社区或排行榜。

### 2.2 多角色评论：单选 → 真多选

- `ui/moments/MomentGenerationScreen.kt`
  - 评论模式候选角色统一由 `MomentCommentPolicy.commentableRoles(...)` 计算，与仓储层使用同一纯函数，避免 UI 与落库规则漂移。
  - 选择状态由单值改为集合，支持逐角色勾选/取消；提供“全选 / 取消全选 / 已选 N 人”。
  - 主按钮文案随已选数量变化（“为 N 位角色生成评论”）。
  - 评论模式的忙碌态改为读取 `commentBatch.running`，不再误用发动态的 `generating`，避免两套任务互相锁死。
  - 进度卡：`LinearProgressIndicator` + “已完成 x/y” + 失败数；“取消生成”仅在运行中出现，“重试失败角色”在结束后且有失败时出现。
- 资源：`values`、`values-zh`、`values-en` 各新增 12 个键（全选、取消全选、已选人数、按数量生成、进度、失败数、成功数、重试失败、取消生成、无可评论角色等）。

键完整性校验（对比父提交）：三套 strings **丢失 0 个键、各新增 12 个键**。需要说明的是，三套文件在本次提交中出现了整文件级别的格式重排（Insertions/Deletions 约 350/340），导致 diff 噪音较大；键名与取值未丢失，编译与运行不受影响。

### 2.3 批量生成：进度、并发、取消、重试、幂等

`ui/moments/MomentsViewModel.kt`

- `MomentCommentBatch(momentId, total, completed, succeeded, failedRoleIds, running)` 作为单一进度源。
- `generateComments(momentId, roleIds)`：`distinct()` 去重；`commentJob?.isActive` 时直接返回，防重复点击；`Semaphore(COMMENT_CONCURRENCY = 2)` 限制瞬时并发，避免一次性打满云端。
- 每个角色在 `Mutex` 保护下累加 `completed / succeeded / failedRoleIds`，进度只增不减。
- `finally` 使用 `NonCancellable` 收尾：落 `lastFailedRoleIds`、置 `running=false`、发布汇总提示（成功 N 条 / 失败 M 位可重试 / 已取消）。
- `cancelCommentBatch()`：取消尚未执行的任务，**已写入的评论保留**，提示“已取消，已生成的评论保留”。
- `retryFailedComments()`：只重试 `lastFailedRoleIds`，已成功角色不重复生成。
- `generateComment(momentId, roleId)` 保留为单角色兼容入口，内部等价于只勾选一个角色的批量。

`data/repo/MomentRepository.kt`

- `commentableRoles(momentId)` 改为调用 `MomentCommentPolicy`。
- `generateComment` 三重保护：可见范围防御校验（越界直接抛错）、`roleId == moment.roleId` 拒绝自评、**幂等**——该角色对同一条动态已有 AI 评论时 `return 0L`，不重复写库。
- 每个角色生成时独立读取该动态当前已有评论（含本轮此前已落库的其他角色评论），并按“作者名 + 评论内容”注入提示词，因此评论有明确角色归属，且后生成的角色可回应先前的评论。

本轮修复的一个语义问题：幂等跳过原本返回 `0L`，批量层把 `0L` 计为失败，会让“已经有评论”的角色显示为失败并诱导重试（重试仍会被幂等跳过）。现改为 **无异常即计入成功**，0 视为“已存在、无需生成”。

### 2.4 可见范围：不跨身份泄漏

`domain/Moment.kt` 新增纯函数 `MomentCommentPolicy`：

- `only_me`：返回空，AI 角色不可评论；
- `selected`：仅“动态指定的可见角色 ∪ @ 的目标角色”；
- `everyone`：全部角色；
- 任何情况排除动态作者本人；
- `visibleRoleIdsCsv` 解析容错：空白、空项、非数字项安全忽略。

仓储在真正写库前再次执行同一策略（防御性校验），UI 候选列表与落库规则同源。

### 2.5 提示词：角色个性而非客服腔

`MomentPrompts.commentInstruction` 强化为：

- 以“你自己的身份与说话方式”写一条只属于你的评论；
- 性格与发布者关系决定语气（调侃 / 关心 / 抬杠 / 冷淡 / 亲昵）；
- 禁止通用客服腔与万能套话；
- 可具体回应上面某条已有评论（认同 / 反驳 / 追问），但不得复述；
- 不提及 AI、不替其他角色发言。

## 3. 验证与证据

| 项目 | 命令 | 结果 |
|---|---|---|
| 编译 | `:app:compileDebugKotlin` | 通过（EXIT=0） |
| 新增单测 | `:app:testDebugUnitTest --tests "*MomentCommentPolicyTest*"` | 4/4 通过 |
| 全量单测 | `:app:testDebugUnitTest`（清空 test-results 后重跑） | 27 套件 / 215 用例，0 失败 0 错误 0 跳过 |
| APK | `:app:assembleDebug` | 成功，`app-debug.apk` 约 328 MB |
| 键完整性 | 对比父提交的 `name="..."` 集合 | 三套各丢失 0、新增 12 |

新增测试 `app/src/test/java/com/luma/local/domain/MomentCommentPolicyTest.kt` 覆盖：`everyone` 排除作者、`only_me` 空集、`selected` 仅可见与 @ 角色、CSV 含脏数据时安全解析。

未覆盖：UI 多选渲染与滚动、进度条实时刷新、取消发生在请求途中的行为、真实云端并发与限流、跨身份可见范围端到端验证、数据库落库顺序。

## 4. 本轮实际发现并修复的问题

1. 幂等跳过（`insert` 返回 0）被批量层误计为失败，产生虚假失败提示与无效重试；已改为计入成功。
2. 评论候选角色在 UI 内联过滤、与仓储规则各自实现一份，存在漂移风险；已抽为 `MomentCommentPolicy` 单一来源。
3. 评论模式按钮忙碌态误用发动态的 `generating`，会导致评论按钮状态错乱；已改用 `commentBatch.running`。
4. 三套 strings 整文件重排造成 diff 噪音（非功能缺陷，记录在案，便于后续合并时识别）。

## 5. Git

- 功能提交：`c29f200` `feat(moments): 多角色评论可多选 + 批量进度/取消/失败重试`
- 幂等语义修正：`cadb4ae` `fix(moments): 幂等跳过的角色评论不再误报为失败`
- 本报告：见本文件所在提交
- 分支：`feat/android-virtual-phone-parity-20261123`，已推送远端；未合并 `main`、未创建 PR、未强推。
- 未修改 iOS / HarmonyOS 工程，未操作远端 `harmonyos/ios-parity-20261123` 分支，未干扰其他代理的模拟器或工作区。
- 报告提交后工作区应为干净状态（构建产物 `app/build`、`ios/build` 不入库）。

## 6. 尚未完成（下一轮直接继续）

1. **第二批 语音通话**：提示词 / 上下文 / 独立模型配置与 `localOnly` 核对；ASR 截断与重复提交；AI 播报被回灌识别；回复后恢复聆听；采集→ASR→推理→TTS→播放链路延迟；静音、免提、手动说话、连续对话、打断、结束、文字回退、音色。相关文件：`ui/voice/VoiceCallScreen.kt`、`ui/voice/VoiceChatSheet.kt`、`ui/chat/ChatViewModel.kt`（`sendVoice`）、`voice/VoiceReply.kt`、`voice/VoiceModelStore.kt`、`data/repo/VoiceConfigRepository.kt`、`domain/RoleVoiceTimbre.kt`。
2. **第三批 全局 UI**：圆角/间距/字号/图标/主题一致性、液态玻璃与深色模式、聊天输入区与附件预览、角色资料卡与编辑页、朋友圈评论点赞图片的层级、通话页信息层级、按钮拥挤 / 页面跳动 / 状态栏遮挡；与 iOS 现有结构对齐。
3. **第四批 P2 复核**：草稿、已删除角色提示、置顶与群聊分组、多图附件与粘贴、HTTP 416、Room 迁移与安全；只复核有测试证据的已完成项，不重复开发。
4. **设备验收**：安装 APK，实测多选、进度、取消、重试与通话链路；本轮无设备，全部真机项未验证。

## 7. 风险与注意事项

- `strings.xml` 三套文件整文件重排，后续与其他分支合并时冲突面变大；建议合并时以键名为准逐项比对，不整文件覆盖。
- 批量并发固定为 2，属于经验值，未做云端限流压测；若云端配额较低，需下调或加入退避。
- 评论生成依赖“先落库、后读库”的顺序保证上下文关联；高并发下同一动态的评论顺序不保证与勾选顺序一致（内容归属仍正确）。
- 本轮未触碰语音、全局 UI 与 P2 代码，这三个批次的状态与昨晚一致，不因本报告而改变。
