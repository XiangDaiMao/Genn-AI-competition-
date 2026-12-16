# LumaLocal AI 开发接力文档（HANDOFF）

> **这是下一位 AI/开发者的总入口。**读完本文不需要任何聊天记录即可继续工作。
> 最后更新：2026-11-09 14:30（JST）· 分支 `ios/native-port` · 更新时基线提交 `453c96b`（此后可能有新提交，以 `git log` 为准）

> **【最新用户实测反馈｜2026-11-09｜下次租 Mac 必读】** 用户在 iOS 实际使用中报告语音识别不可用、模型下载断网可能闪退、大陆网络下语音模型下载失败、深度思考显示/体验差、云端及设置混乱、世界观/关系/记忆缺失、Token 统计与首页已读/置顶操作欠缺。详见 [IOS-USER-ACCEPTANCE-2026-11-09.md](IOS-USER-ACCEPTANCE-2026-11-09.md)，**此为真实用户未闭合验收问题，不得因此前模拟器测试通过而忽略**。优先 P0 稳定性及真机可用性，之后按文档推进交互/数据体系。此条为 2026-11-09 晚新增；下面较早的阶段时间快照仍作历史保留。

> **【用户追加的 iOS 聊天 / Dock 改版｜2026-11-09 晚】** 完整规范见 [IOS-CHAT-UX-REDESIGN-2026-11-09.md](IOS-CHAT-UX-REDESIGN-2026-11-09.md)，已同步至 [用户验收清单 IOS-QA-17～21](IOS-USER-ACCEPTANCE-2026-11-09.md)。要点：本地/云端角色回复将动作 `（……）` 独立显示在台词 `“……”` 上方；聊天详情参考 iMessage 精简，右上角语音通话、深度思考独立行、详情隐藏主 Dock；直接选择多云端 API / 本地模型列表；主 Dock 仅「对话/角色/朋友圈」，朋友圈顶部切世界观；保留列表「全部」筛选及右上 `+`；默认身份对齐 Android、深浅色可手动切换。**这些全部是待实现用户要求，不得声称已完成**。优先级排在 P0 语音/下载崩溃之后。

> **【朋友圈点赞补充｜IOS-QA-22】** 用户要求 iOS 支持**角色点赞用户动态、不同角色互相点赞彼此动态**，并保证点赞者身份、去重/取消、数量与列表展示、重启持久化及多身份隔离正确；现有朋友圈点赞曾有模拟器测试，但**此细分能力尚未验收**。下一轮请先复用现有 `Moments/` 点赞机制排查，再按 [IOS-USER-ACCEPTANCE-2026-11-09.md](IOS-USER-ACCEPTANCE-2026-11-09.md#六2026-11-09朋友圈角色点赞能力补充ios-qa-22待验收待补齐) 的 IOS-QA-22 验收。仅记录需求，当前未改应用源码。

> **【角色生活系统 + 聊天增强｜2026-11-09 晚最新追加】** 下次 Mac 开发**必读**：[IOS-ROLE-LIFE-AND-CHAT-FEATURES-2026-11-09.md](IOS-ROLE-LIFE-AND-CHAT-FEATURES-2026-11-09.md)；已索引到 [用户验收清单 IOS-QA-23～31](IOS-USER-ACCEPTANCE-2026-11-09.md)。包含：占卜移至对话首页左上且设置可隐藏、按上下文生成可编辑的用户回复建议、自定义地点卡片、续火花及脑控续火花、限定轮次的“思维连接”、在**对话首页**创建多 AI 群聊（顺序或指定角色回复）、角色**虚拟手机**的短信/二手/备忘录。**角色短信必须先建立世界观及角色关系，属于虚构内容，非真实系统 SMS；“日记”正式改为“备忘录”。** 保留全局三个 Dock（对话/角色/朋友圈）与朋友圈/世界观切换，不增加主 Tab。图文需求已落库，**未实现**，勿误标记。P0 语音与下载稳定性优先。

## 1. 项目最终目标

把 Android 端 **LumaLocal**（AI 陪伴应用，v0.11.3 已验收基线）的所有行为，用 Swift/SwiftUI **原生移植**到 iOS，做到文案、提示词、下载行为、会员规则逐字/逐项对齐。仓库 `XiangDaiMao/222` 同时容纳 Android（`app/`）与 iOS（`ios/`）两套源码。

## 2. 当前工作的具体目标

执行根目录《下一步开发提示词.md》的第一批任务（按序，每项独立提交）：

1. **应用内语言切换** —— ✅ **已完成并验证**（提交 `193c9bb`：verify.sh 81/81、模拟器回归 71 项 64 过 0 失败 7 设计性跳过，证据 `ios/evidence/language-*.png`）
2. 统一设置页（我的）
3. 会员中心页
4. iOS 全量数据导出/导入
5. Android 在线下载页顶栏玻璃改版（此项在 Android 侧）

第二批次（真实环境验收，需外部条件）：真实云端服务商联调、真机语音闭环、真机 GPU 回退、Qwen 整包下载回归。

**另有《LumaLocal iOS 下一阶段开发任务书》（2026-11-09 追加，不取代上述任务）**：阶段 A 保护成果 → 阶段 B UI 修复（Dock/键盘/安全区/状态栏）→ 阶段 C 角色语音通话增强（CallKit 可行性 + Apple Speech 可选引擎）→ 阶段 D Foundation Models / App Intents → 阶段 E 未签名 IPA 交付。优先级：数据安全与现有功能稳定 > UI 关键问题修复 > 可用 IPA 交付 > 角色通话增强 > Apple Intelligence 扩展。

**阶段进度（14:30）**：阶段 A ✅ 已完成；阶段 B 🔧 部分完成——状态栏重影已排除、Dock 与 Tab Bar 间距已修并回归、键盘弹出/收起已取证，**长列表底部遮挡未闭合（K15）**；阶段 C/D/E ⬜ 未开始。

## 3. 最近完成的开发任务（按提交顺序）

- `7d00a34` feat(ios): 补齐模型与角色管理并预加载本地模型；IPA 验收与交付（`4c31cfe`）
- `e5d907f` docs: 下一步开发提示词入库
- `14494a6` chore(auto-backup): 语言切换初版入库——`ios/LumaLocal/L10n.swift`（384 行文案表）、`ios/LumaLocal/AppLanguageStore.swift`、`ios/Tests/LogicTests.swift` 新增 71 行、`verify.sh` +1
- `ae2e8b3` chore(auto-backup)：应用内语言切换完整代码 + 浅/深 × 中/英 4 张截图入库（**自动备份，非人工显式提交**）
- `193c9bb` feat(ios): 补齐应用内语言切换并归档验收证据（验收记录、进度与证据索引；verify.sh 81/81，回归 71/64/0/7）
- `f666811` / `453c96b` chore(auto-backup)：阶段 B 代码（Dock 间距、会话列表 contentMargins、视觉取证用例）与 7 张 UI 证据截图入库（**自动备份**）
- 本次阶段 B `feat(ios)` 提交：验收记录、证据索引与文档状态归档
- 更早的完整历史见 `git log --oneline` 与 [ios/ANDROID-PARITY-HANDOFF.md](../ios/ANDROID-PARITY-HANDOFF.md)「验证和接手顺序」第 1–12 条。

## 4. 当前正在修改的文件（⚠️ 接手时先确认）

**语言切换已于 2026-11-09 完成并全量回归通过**（见 [ios/ANDROID-PARITY-HANDOFF.md](../ios/ANDROID-PARITY-HANDOFF.md) 第 11 条），当前工作区干净、代码与截图已推送。

**当前进行中的是新任务书阶段 A/B**，涉及 `ios/LumaLocal/Theme/AdaptiveDock.swift`、`Theme/LiquidGlassModifiers.swift`、`LumaLocalApp.swift`、`UI/Chat/ChatScreen.swift`、`UI/Moments/MomentsScreen.swift`、`UI/Personas/PersonaEditor.swift`。经 `git log` 核实：`LiquidGlassModifiers.swift` 自基线 `d497d3a` 起**从未改动**，`keyboardAware()` / Dock 键盘淡出 / `.padding(.bottom, 58)` 都是原始基线代码，**不是并行 AI 的半成品**，可安全修改。

**接手第一步仍是运行 `git status` + `git log --oneline -5`**：仓库有每 5 分钟自动备份（K8），且有其他 AI 任务可能并行（本机有 Codex 进程），不要基于本文快照直接改代码。任务书提到的「七张用户截图」在当前消息与仓库交付目录中**均未找到**，阶段 B 需自行用 `xcrun simctl io ... screenshot` 取原始截图取证，不得凭猜测修改状态栏行为。

**14:30 快照**：阶段 B 代码与截图已由自动备份 `f666811` / `453c96b` 入库并推送，工作区干净。注意本机确有并行 AI 在维护 `docs/HANDOFF.md`（`1156c9e`），改文档前先看 `git log`，不要覆盖别人的增量。

## 5. 哪些功能已可用 / 6. 哪些功能有问题

完整对照表见 [FEATURE_MATRIX.md](FEATURE_MATRIX.md)。速记：

- 可用（有模拟器/测试证据）：聊天全链路（本地 GGUF/LiteRT + 云端协议）、角色/身份/朋友圈/世界观/悄悄话/占卜、模型下载（续传/校验）、模拟器级 Metal GPU + CPU 回退、朋友圈 ZIP v2 互认、普通话 X-ASR + 英语 Vosk（模拟器）、**应用内语言切换（中/英/系统跟随，即时生效重启保留）**。
- 有问题/未验证：真实云端服务商零联调；真机一切（麦克风、TTS、GPU 回退、签名安装）；iOS 全量数据备份未开始。

## 7. 上一次成功编译和测试的结果（截至阶段 B，`453c96b`）

- iPhone arm64 Release 构建：通过（`work/ipa-finish/`，未签名 IPA，对应 `7d00a34`）
- 独立逻辑检查 `sh ios/scripts/verify.sh`：**81 项全过**（语言切换新增 8 项纯逻辑测试）
- 模拟器全量回归（阶段 B，`/tmp/luma-stageB.xcresult`，QA 模拟器 iPhone 18 Pro / iOS 27.2）：**72 项中 65 通过、0 失败、7 跳过**（单元测试 60 项其中 6 跳过；UI 测试 12 项其中 1 跳过），`** TEST SUCCEEDED **`。新增 1 项为 `testVisualEvidenceKeyboardAndDock`。7 项跳过均为需外部夹具/在线下载开关的设计性跳过。**本阶段构建与测试统一加 `OTHER_SWIFT_FLAGS='-disable-sandbox'` 规避 K1 宏插件沙箱故障**（K1 已在 Xcode 27.2 上复现，不再是历史问题）。历史「67 项 / 66 过 1 跳」是 `7d00a34` 时期旧口径；判定标准是 0 失败且无新增功能回归。

## 7.1 阶段 E 未签名 IPA 交付（2026-11-09 14:31）

- 产物：`~/LumaLocal-Delivery/ipa-8d4ca9a/LumaLocal-unsigned-8d4ca9a.ipa`（155 MiB），SHA-256 `323a7fea1990d615901f7cc64c4532afd4e341de5ac12a846994493d61669d8e`；`SHA256SUMS.txt` 与 `DELIVERY-NOTES.md` 同目录。
- 构建时源码 SHA `8d4ca9a`；iPhone arm64 Release `** BUILD SUCCEEDED **`，随包普通话 X-ASR 编码器 148 MiB 为真实 LFS 文件而非指针。
- **未签名**（本机 `security find-identity -v -p codesigning` 返回 `0 valid identities found`）、**真机安装未验证**。按任务书「不要为了等待所有新功能而延迟已有稳定版本的打包」，本次在代码稳定后立即打包，未等待阶段 C/D。
- **异地备份未完成**：本机只有 `~/Library/CloudStorage/O+互联-DeviceSpace` 一个云盘挂载且为空，没有 Google Drive / 夸克网盘的本地挂载，也没有上传工具授权；**未对任何外部服务发起上传**，需用户手动上传或授权。
- 交付物刻意放在仓库外：`.gitignore` 未覆盖 `work/` 与 `*.ipa`，放进仓库会被每 5 分钟自动备份误提交 155 MiB 大文件（GitHub 单文件上限 100 MB，且违反「不提交模型权重」）。

## 8. 哪些测试还没有执行

- 语言切换：`verify.sh` 与模拟器全量回归**均已重跑通过**（见第 7 节）。
- `TEST_RUNNER_LUMALOCAL_RUN_LIVE_DOWNLOADS=1` Qwen 整包下载（需未装 Qwen 的干净模拟器）
- 真机：麦克风→转写→本地回复→TTS 闭环；Metal 失败真机回退；签名安装
- 真实服务商（DeepSeek 等）流式聊天、连通测试、错误映射、AI 识别头像

## 9. 接下来最优先的三个任务

1. **（已完成）收尾语言切换**：81 项逻辑测试 + 71 项模拟器回归 0 失败 + 4 张浅深/中英截图 + 显式提交推送。
2. **新任务书阶段 B（部分完成）**：✅ simctl 原始截图排除状态栏重影（K13）、✅ Dock 与 Tab Bar 间距修复（padding 58→80）与浅深截图、✅ 键盘弹出/收起取证与 Dock 避让断言、✅ 72 项回归 0 失败；🔧 **未闭合**：长列表滚到底仍被 Tab Bar 玻璃压住（K15），朋友圈/角色/模型/云端四页的键盘与长列表未逐一验证。按 K15 的下一步继续，不得宣称阶段 B 全部完成。
3. **回到第一批第 2/3 项**：统一设置页（我的）、会员中心页（按 Android `SettingsScreen.kt` / `MembershipScreen.kt` 分组与锁定规则）。
4. **新任务书阶段 C/D/E**（部分需真机条件）：按 Apple 官方定义，CallKit 面向 VoIP services，纯本地 AI 角色通话**不属于适用范围**，按任务书改用原生 SwiftUI 应用内通话界面并在文档说明限制；其后 Apple Speech 可选引擎、Foundation Models、App Intents 与 IPA 交付。

## 10. 继续开发时的注意事项

1. **从现有代码继续，不重构推倒；不引入第三方 UI/网络依赖。**
2. `project.pbxproj` 只能经 `ios/scripts/add_sources.py` 修改（XcodeGen 的 `project.yml` 是定义源）。
3. 每批改动：构建 + 逻辑测试 + 模拟器回归通过后再提交；commit message 用中文 `feat(ios): ...` 格式。
4. 新增源文件必须同时加入 `project.yml`（经 add_sources.py）。
5. 与 Android 对齐的逐字行为（提示词顺序、快捷回复参数、错误文案）改动前先核对 Android 源码，不得凭感觉改。
6. 不要把密钥、模型权重提交进仓库；LLF 大文件依赖 `git lfs pull`（本机 git-lfs 已装在 `~/.local/bin`，PATH 不含时 export 一下）。
7. 存在每 5 分钟自动备份（launchd `com.lumalocal.autobackup`，日志 `~/.lumalocal-backup/lumalocal-backup.log`）：它会自动 commit+push 工作区改动，**人工提交前留意别和它打架**——写完一批就手动提交，别留半成品太久；推送冲突时脚本会自动 `pull --rebase` 重试一次。
8. 禁止 `git reset --hard`、`git clean -fd`、强推。出问题先备份分支（历史上用 `backup/ios-parity-YYYYMMDD-HHMM` 命名）。

## 11. Git 状态

- 分支：`ios/native-port`（Android 基线在 `main` 历史中）
- 远程：`https://github.com/XiangDaiMao/222.git`（私有）
- 更新本文档时最新已推送提交：`453c96b`（自动备份）+ 本次阶段 B 显式 `feat(ios)` 提交（如对不上以 `git log`/`ls-remote` 为准）
- 测试模拟器：iPhone 18 Pro / iOS 27.2，UDID `D5596FC0-F4DA-441A-AA5C-293AE579AC68`（"LumaLocal Port80 QA"）

## 12. 文档索引与更新记录

| 文档 | 内容 |
| --- | --- |
| [README.md](../README.md) | 项目总入口 |
| [ARCHITECTURE.md](ARCHITECTURE.md) | 双端技术架构、数据流、依赖 |
| [FEATURE_MATRIX.md](FEATURE_MATRIX.md) | 功能完成度对照表 |
| [BUILD_AND_TEST.md](BUILD_AND_TEST.md) | 构建/测试/环境恢复 |
| [KNOWN_ISSUES.md](KNOWN_ISSUES.md) | 已知问题与失败经验（**先读，避免重复踩坑**） |
| 根目录 [HANDOFF.md](../HANDOFF.md) | Android v0.11.3 交接基线（含 Android 下载页改版需求） |
| [ios/ANDROID-PARITY-HANDOFF.md](../ios/ANDROID-PARITY-HANDOFF.md) | iOS 移植全量进度与验收证据索引 |
| 根目录《下一步开发提示词.md》 | 第一/二批次任务书 |

文档更新历史：2026-11-09 初版建立（对应提交见 `git log -- docs/`）。**每次交接前更新本文第 3/4/7/9/11 节并提交，commit message 建议 `docs: 更新交接文档 - <要点>`。**

---

## 《下一位 AI 应当如何继续工作》

按顺序执行，每步都有明确的完成标准：

**第 0 步：恢复现场（约 10 分钟）**
1. `git clone` 或 `git -C <repo> pull`，`git lfs pull`（确认 `app/src/main/assets/speech/x-asr-480ms/encoder.int8.onnx` 是真实文件不是指针文本）。
2. 读本文 + `git log --oneline -10` + `git status`；若工作区有未提交改动，先判断是否是语言切换半成品（对照第 4 节）。
3. 按 [BUILD_AND_TEST.md](BUILD_AND_TEST.md)「从全新 Mac 恢复」或「依赖已就位」两条路径之一，跑通 `verify.sh` 和一次模拟器构建。**跑不通先解决环境，不要改产品代码。**

**第 1 步：收尾语言切换（第 9 节任务 1）**
完成标准：`verify.sh` 全过 + 模拟器全量回归不低于 66/67 + 浅深两主题截图 + 独立提交推送。

**第 2 步：统一设置页（任务 2）**，然后**第 3 步：会员中心页（任务 3）**。每项独立提交；完成后回到本文更新第 3/4/7/9 节并提交 `docs: 更新交接文档`。

**遇到任何失败**：先查 [KNOWN_ISSUES.md](KNOWN_ISSUES.md) 里是否已有失败记录（已试过的方案不要重试），再把新失败如实补录进去——失败经验与成功同等重要。
