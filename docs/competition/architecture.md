# 竞赛版架构

## 总览

```
用户消息
   │
   ▼
ChatViewModel.runGeneration
   │
   ├─ ① 组装上下文（历史 + 世界观 + 记忆 + 思绪 + 位置）
   │
   ├─ ② EdgeCloudRouter.decide  ──► LOCAL / CLOUD / BLOCKED + 原因码
   │      判定顺序：可用性 → 手动模式 → 隐私 → 网络 → 用户指定 → 复杂度 → 偏好
   │
   ├─ ③ LOCAL  ──► LocalEngineRouter（.litertlm → LiteRT-LM，.gguf → llama.cpp）
   │
   └─ ④ CLOUD
         ├─ PrivacyGuard.redactAll   敏感片段 → 占位符（原文只在本机内存）
         ├─ 普通模式：CloudChatClient SSE 流式
         ├─ 智能体：AgentOrchestrator（工具调用，≤ 4 轮）
         ├─ 多智能体：CrewOrchestrator（起草 → 审核 → 修订）
         └─ PrivacyGuard.restore     回复展示前还原占位符
   │
   ▼
GenerationTrace ──► ExperimentStore（metrics.jsonl）──► 统计 / CSV
```

关闭「端云协同」后，② 直接返回原版结论（角色绑定了云端就走云端），③④ 不脱敏、不回退，行为与改造前一致。

## 1. 基础改造

- `app/build.gradle.kts`：`flavorDimensions += "edition"`，新增 `competition` 风味（`applicationIdSuffix = ".competition"`，`buildConfigField COMPETITION_EDITION true`）。原 `assembleDebug` 等聚合任务不变。
- `domain/Edition.kt`：集中声明各功能的可见性（`companionFeatures`、`momentsEnabled`、`virtualPhoneEnabled`、`whispersEnabled`、`divinationEnabled`、`groupChatEnabled`、`storyWorldsEnabled`、`incomingCallsEnabled`、`membershipEnabled`）与应用名。
- 隐藏入口的位置：首页 Dock 的朋友圈项、顶栏的占卜与新建群聊、我的页的会员 / 世界观 / 导入世界观 / AI 来电、聊天工具菜单的「悄悄话」、角色页的「TA 的手机」。对应页面与路由全部保留，只是不可达。
- 系统提示词：`LumaSettings.DEFAULT_SYSTEM_PROMPT` 按版本取 `COMPETITION_SYSTEM_PROMPT` 或 `STANDARD_SYSTEM_PROMPT`。

## 2. 端云协同路由

代码：`domain/EdgeCloudRouter.kt`（纯 Kotlin，无 Android 依赖，可直接单测）。

### 判定顺序（先命中先返回）

| 顺序 | 条件 | 结果 |
| --- | --- | --- |
| 1 | 本地与云端都不可用 | BLOCKED（`LOCAL_NOT_READY` / `CLOUD_NOT_CONFIGURED` / `BOTH_UNAVAILABLE`） |
| 2 | 模式 = 仅本地 / 仅云端 | 硬约束；不可用或被隐私策略禁止时 BLOCKED |
| 3 | 只有一端可用 | 用可用的一端；上云需过隐私关，离线则 BLOCKED |
| 4 | 两端可用 + 含敏感信息 + 策略 = 本地优先 | LOCAL（`PRIVACY_LOCAL_FIRST`） |
| 5 | 离线 / 弱网 | LOCAL |
| 6 | 用户指定本地 / 云端 | 按指定 |
| 7 | 复杂度 ≥ 60 | CLOUD（`TASK_COMPLEX`） |
| 8 | 复杂度 < 25 | LOCAL（`TASK_SIMPLE`） |
| 9 | 25–60 | 按偏好模式 → 成本敏感 → 默认云端 |

- 「本地可用」= 所选本地模型已加载 **且** 可用内存 ≥ 模型体积 × 1.25 + 512 MB。
- 复杂度是启发式：输入长度（每 50 字 +1，上限 40）、≥ 6000 字 +15、需要工具 +25、领域关键词每个 +3（上限 15）、深度分析词 +5，范围 0–100。它不是对任务难度的测量，只用于分流。
- 网络质量：无网络或无 INTERNET 能力 = 离线；未验证（`NET_CAPABILITY_VALIDATED` 缺失）或下行 < 2 Mbps = 弱网；其余良好。

### 隐私策略

| 策略 | 含敏感信息时 |
| --- | --- |
| 本地优先（竞赛版默认） | 只走本地模型 |
| 脱敏后上云 | 替换为占位符后发送，回复在本机还原 |
| 每次询问 | **当前版本没有授权弹窗**：直接停止并提示改策略或切仅本地，不会静默出云 |
| 仅本地 | 绝不云端；本地不可用则 BLOCKED |

### 接入点（`ui/chat/ChatViewModel.kt`）

- `routeGeneration()`：组装 `RouteEnvironment` 并调用 `decide()`。隐私扫描范围是**可能出云的全部文本**（整段会话历史 + 世界观 + 记忆 + 当前输入），复杂度只按当前用户输入计算。
- 记忆上下文按「云端口径」生成（超集），保证路由看到的是云端实际会收到的内容。
- 脱敏用 `PrivacyGuard.redactAll()`：占位符编号跨文本连续，一个映射表即可还原整段回复。工具调用的中间轮次只携带占位符，不携带原文。
- 回退：云端失败、策略允许回退、本地模型已绪且尚未落盘时，清空半截输出改走本地；指标里记 `fallback_used = true`。
- 端云协同开启且模式不是「仅云端 / 云端优先」时，云端角色也会保持本地模型加载（`effectiveLocalModelId()`），否则本地永远不可用、回退无从谈起。

## 3. 智能体系统

代码：`agent/`。编排器只依赖 `AgentLlm` 接口，单测用脚本化的假模型覆盖全部控制流。

- **工具调用（`AgentOrchestrator`）**：有界 ReAct 循环，默认最多 4 轮。超轮后不带工具强制收尾（`FORCED_ANSWER`）。工具异常转为文本结果回传模型，不会让会话崩溃；`CancellationException` 原样上抛。内置工具：`calculator`（递归下降求值，拒绝除零与非有限结果）、`current_time`、`search_conversation`。
- **云端适配（`CloudAgentLlm` + `CloudChatClient`）**：OpenAI 兼容的 `tools` / `tool_choice` 字段与流式 `delta.tool_calls` 分片重组（按 `index` 拼接）。Claude 原生 Messages 协议不支持，自动退回普通模式。
- **多智能体（`CrewOrchestrator`）**：规则分类 → 专业智能体起草（可用工具）→ 审核智能体（只输出 `PASS` 或 `REVISE: …`）→ 需要时修订。每次回复至少 3 次云端调用，**延迟和费用明显高于普通模式**，默认关闭。
- `LocalAgentRunner` / `TextProtocolToolParser` 是给不支持原生工具调用的本地模型准备的文本协议实现，已有单测，**尚未接入聊天链路**。

## 4. 本地推理优化

代码：`inference/LocalLoadGuard.kt`，接入在 `ChatViewModel.loadModel()` 与前后台切换。

| 措施 | 行为 | 备注 |
| --- | --- | --- |
| 加载前内存预检 | 可用内存 < 模型 × 1.25 + 512 MB，或系统报告低内存时拒绝加载，写入模型检查记录并提示 | 公式与路由的「本地可用」一致 |
| 加载标记 | 加载前写标记，加载成功清除；进程在加载中途被杀，下次启动提示「上次加载未正常结束」 | 只提示一次，不会永久禁止该模型 |
| 后台闲置卸载 | 退到后台闲置 10 分钟且没有生成任务时卸载模型，回到前台自动重新加载 | 需要端云协同开启 |

这些措施的目的是减少「加载大模型时被系统杀掉」和「后台占用内存」，**没有做过帧率或耗时对比**，不能声称提升了推理速度。

## 5. 设置

`domain/EdgeCloudSettings.kt`（JSON 存入 DataStore，键 `edge_cloud_settings_v1`；未知枚举名回落默认值）。入口：设置 › 挑战杯 2027 › 竞赛功能。原版不显示入口，深链进入也为空白。
