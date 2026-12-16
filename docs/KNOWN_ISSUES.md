# LumaLocal 已知问题与风险记录

> 目的：让下一位开发者**不重复消耗时间**。每个问题都记录了已尝试但无效的方法。
> 格式：问题 / 触发条件 / 现象 / 涉及文件 / 排查结果 / **已试无效** / 下一步 / 是否阻塞。
> 更新：2026-11-09。

---

## K1. iOS 构建宏展开错误风暴（**2026-11-09 在 Xcode 27.2 上再次复现，不是历史问题**）

- **现象**：`xcodebuild` 报 `external macro implementation type 'ObservationMacros.ObservableMacro' / 'SwiftUIMacros.StateMacro' could not be found ... 'swift-plugin-server' produced malformed response`，随后派生出一连串看似产品代码的错误（`cannot assign to property: 'self' is immutable`、`cannot find '$newName' in scope`、`no exact matches in call to initializer`）。这些**全是宏未展开的次生错误**，不要误判成刚改的代码写错了语法。
- **触发条件**：Xcode 27.2 / Swift 6.4.2 下仍会间歇性出现；本阶段 `build` 与 `test` 都复现过，带自定义 `-derivedDataPath` 时更易触发。与产品代码无关。
- **已验证有效**：`xcodebuild` 命令追加 `OTHER_SWIFT_FLAGS='-disable-sandbox'`，`build` 与 `test` 均返回 0。
- **已试无效**：原样命令反复重试（时好时坏，不可靠）；把这些报错当成语法错误去改 `LumaLocalApp.swift`（完全无效）。
- **下一步**：本阶段所有构建/测试统一带 `-disable-sandbox`；新环境再现时先查本条，**不要动产品代码**。
- **阻塞**：否（有稳定规避方式）。

## K2. Vosk 静态链接与 sherpa-onnx OpenFST 符号冲突 → 启动崩溃（已解决，方案不可回退）

- **现象**：早期 Vosk 静态链接进 App 后模拟器启动即崩。
- **根因**：与 sherpa-onnx 的 OpenFST 符号重复。
- **解决**：Vosk 改为只导出 vosk C API 的**动态框架**（`Frameworks/VoskC.xcframework`，`prepare-vosk.sh` 重打包），由 App 嵌入并签名。之后英语 ZIP 安装、实时解码均通过（work/parity-vosk-isolated.xcresult）。
- **约束**：**不要把 Vosk 改回静态链接**；重建依赖一律走 `ios/scripts/prepare-vosk.sh`。
- **阻塞**：否（已解决）。

## K3. E4B 自动模式 Metal 初始化失败（现象已知，已由 CPU 回退机制覆盖）

- **现象**：E4B 在自动后端模式下 Metal 初始化失败。
- **排查结果**：`LiteRTInference.runWithCPUFallback` 按设计回退 CPU 成功识图；且回退记录跨启动保留（第二次打开直接用 CPU，work/delivery-followup/fallback.xcresult 验证）。
- **残留风险**：**真机上从未实测** GPU 故障回退（第二批次验收项 8）。
- **阻塞**：否。

## K4. 冷启动首帧白屏（未定位成因，只有未证实假设）

- **现象**：模拟器冷启动后首张截图（约 1–2 秒内）整片白屏；6 秒后与 13 分钟后截图 UI 均正常，进程持续存活无崩溃。
- **排查结果**：定性为冷启动首帧时序现象，非持续白屏。
- **未证实假设**（不要当成结论）：Info.plist `UILaunchScreen` 为空字典、无 `UISupportedInterfaceOrientations`，日志有 `Manifest is empty` / `doesn't support any valid orientations`。未做逐帧计时、未做对照实验。
- **已试无效**：无（未动过）。
- **下一步**：若用户可感知，再做 Info.plist 对照实验；否则低优先级。
- **阻塞**：否。

## K5. saveConnection 钥匙串读取失败时的语义（逻辑已修复，真机未验）

- **历史缺陷**：读取旧密钥失败会中止整个保存（连改名都存不了）。已改为"读取失败按无旧值保存，回滚时清除本次写入密钥"，有单测。
- **残留隐患**：「读取瞬时失败但确有旧密钥」时是否误清密钥，这个数据安全隐患只在单测层覆盖，**真实钥匙串 + 真机路径未验证**。
- **下一步**：真机验收云端连接保存/回滚时重点覆盖。
- **阻塞**：否。

## K6. 本机缺 git-lfs 导致推送被钩子拦截（已解决）

- **现象**：`git push` 报 "git-lfs was not found on your path"，exit 2。
- **根因**：仓库配置了 LFS（.gitattributes 跟踪普通话编码器等），pre-push/post-commit 钩子要求 git-lfs；该 Mac 无 Homebrew、无 git-lfs。
- **解决**：下载官方 v3.8.1 darwin-arm64 二进制装到 `~/.local/bin/git-lfs`；自动备份脚本已把该路径写入 PATH。
- **注意**：新开 shell 会话若 PATH 不含 `~/.local/bin`，先 `export PATH="$HOME/.local/bin:$PATH"`。
- **阻塞**：否（已解决）。

## K7. 真机与真实服务验收全空缺（最大的验收风险）

- **未验清单**：真机麦克风→X-ASR→本地回复→TTS 闭环；真机 Metal 故障回退；签名安装；真实云端服务商（流式聊天/连通测试/错误映射/AI 识别头像）。
- **前置条件**：物理 iPhone（当前未连接）；可用 API Key（用户提供后进钥匙串）；代码签名身份（无则先用免费个人签名）。
- **阻塞**：阻塞第二批次全部验收项，不阻塞第一批功能开发。

## K8. 自动备份与人工提交的并发风险（机制已加固，仍需行为配合）

- **背景**：launchd 每 5 分钟自动 commit+push 工作区**全部**改动（含未完成的半成品）。
- **已加固**：mkdir 锁防并发 git 进程；推送失败自动 pull --rebase 重试一次；失败如实写日志 `~/.lumalocal-backup/lumalocal-backup.log`，不伪装成功。
- **残留风险**：半成品代码会被自动提交入库（提交信息含 auto-backup 可识别）。**建议**：人工开发完一批就手动提交，别依赖自动备份当作提交机制；手动 push 前看一眼日志避免同时推。
- **阻塞**：否。

## K9. 大文件/依赖不在仓库，本机丢失即需重建

- 不入库内容：`ios/Frameworks/` 6 个 xcframework、`ios/.build/`、模型权重（Qwen/Gemma 完整包）、测试夹具 GGUF。
- **可复现方式**：`ios/scripts/build-llama.sh`（本地源码编译）、`prepare-litert.sh`/`prepare-vosk.sh`/`prepare-offline-speech.sh`（下载 + sha256 校验）、`prepare-gguf-test.sh`；聊天模型权重按 FEATURE_MATRIX 下载目录重新下载。
- **校验**：各脚本内置 sha256；LFS 文件按 BUILD_AND_TEST.md 第 1 节校验大小。
- **阻塞**：否，但 Mac 被回收后首次恢复需重建（约 30–60 分钟）。

---

## K10. SwiftUI 容器挂 accessibilityIdentifier 会合并子元素，XCUITest 找不到子按钮

- **现象**：语言选择器容器 `language-picker` 能被 XCUITest 找到，但容器内三个 `language-option-system/zh/en` 按钮全部 `exists == false`，用例报 `缺少语言选项 system`。
- **涉及文件**：`ios/LumaLocal/AppLanguageStore.swift`（`LanguagePicker`）、`ios/UITests/ConversationFlowTests.swift`。
- **排查结果**：SwiftUI 给 `VStack` 直接挂 `.accessibilityIdentifier` 会隐式把该 Stack 合并成单个 accessibility 元素，子视图不再单独暴露给 XCUITest。不是按钮 identifier 拼错，也不是面板未渲染。
- **解决**：容器先显式 `.accessibilityElement(children: .contain)` 再挂 identifier；UI 用例改用 `app.buttons["language-option-\(mode)"]` + `waitForExistence(timeout:)`。定向复测 13 秒通过，随后全量回归 0 失败。
- **已试无效**：`app.descendants(matching: .any)["language-option-..."].exists`（容器未声明 `.contain` 时恒为 false）。
- **阻塞**：否（已解决）。

## K11. UI test runner "crashed with signal kill before establishing connection" 与模拟器状态污染

- **现象**：多次 `xcodebuild test` 报 `LumaLocalUITests-Runner ... Test crashed with signal kill before establishing connection.`；`simctl spawn <UDID> launchctl list` 中 `com.apple.testmanagerd` 状态为 `-9`，并有残留 `UIKitApplication:com.luma.local[rb-legacy]`。
- **触发条件**：连续 `simctl terminate/launch/shutdown/boot` 造成 CoreSimulator 竞态；另有 UI 用例内部 `terminate()` + 重启 App + 修改全局语言，连带使后续中文文案用例失败。
- **排查结果**：与产品代码无关。`simctl shutdown` 后立刻 `simctl boot` 曾报 `code=405 Unable to boot device in current state: Booted`（shutdown 尚未落地就发起 boot）。
- **解决**：等状态稳定后确认设备为 `Shutdown`，再 `simctl boot` + `bootstatus -b`，确认 `testmanagerd` 回到 `0` 后重跑；把会改全局语言并重启 App 的 UI 用例改成只读可达性校验，把「即时生效 / 重启保留 / 不依赖系统语言」的验证放到 `AppTests` 纯逻辑测试里。
- **已试无效**：在 `Booted` 竞态中反复 shutdown/boot；带全局语言切换 + `terminate()` 的 UI 用例。
- **阻塞**：否（已解决，最终全量回归 `** TEST SUCCEEDED **`）。

## K12. 自动备份会在人工验收前抢先提交并推送功能代码

- **现象**：语言切换代码与截图在完成全量回归前，已由 `ae2e8b3 chore(auto-backup)` 提交并推送到 `origin/ios/native-port`，工作区因此变干净，人工的 `feat(ios)` 提交只剩文档与验收记录。
- **影响**：commit message 不符合约定的 `feat(ios): ...` 格式；功能代码与验收记录分处两个提交，回溯时需同时看两者。
- **处理**：**不改写历史、不强推**（K8 / HANDOFF §10 禁止）。补一个显式的 `feat(ios)` 提交承载验收记录与证据索引，并在交接文档里注明代码由 `ae2e8b3` 落地。
- **预防**：开发完一批立即手动提交，不要留半成品跨越 5 分钟备份窗口；若已被自动备份提交，按上条如实标注，不要 `--amend` 或 rebase 远端已有提交。
- **阻塞**：否。

---

## K13. 「顶部状态栏时间/图标重影」是截图时机造成的假象，不是 App 布局缺陷

- **现象**：用户提供的截图中疑似出现时间文字与状态栏图标重影。
- **取证**：用 `xcrun simctl io <UDID> screenshot` 取**原始**浅色/深色截图（`ios/evidence/ui-dock-before-{light,dark}.png`、`ui-dock-after-{light,dark}.png`），`14:06` / `14:12` 与信号、WiFi、电池图标均只渲染一次，无双层。而在滚动惯性动画中用 `app.screenshot()` 拍到的 `ui-list-scrolled-bottom.png` 顶部确实出现模糊的时间/列表文字残影。
- **结论**：重影来自滚动动画或图片查看/拼接的视觉叠加，**不是 Safe Area、透明导航栏或状态栏设置问题**。按任务书要求**未修改任何系统状态栏行为**。
- **阻塞**：否（已排除）。

## K14. 把浮动 Dock 改成 `TabView.safeAreaInset` 会与系统 Tab Bar 重叠（已试无效）

- **尝试**：为解决胶囊贴合 Tab Bar，把 `.overlay(alignment: .bottom) { Dock.padding(.bottom, 58) }` 改为 `.safeAreaInset(edge: .bottom) { Dock }`。
- **结果**：浅深色截图（`ui-dock-fixed3-*` 诊断图，未入库）显示胶囊直接落到与 Tab Bar **同一高度**，「默认身份 | 跟随系统」与「角色/本地模型/云端/朋友圈」两行文字叠在一起，比原状更差。
- **处理**：已回退为 overlay，并把 padding 从 58 增到 80（QA 模拟器实测 Tab Bar 顶部约距底 50pt，留出约 30pt 间距），浅深色截图确认两者分开且无重叠。
- **教训**：iOS 26+ 浮动 Liquid Glass Tab Bar 不参与 `TabView` 内容区的安全区计算，不要假设 `safeAreaInset` 会把它「顶开」。

## K15. 长列表滚动到底时仍有内容穿过 Tab Bar 玻璃 / 被底部控件压住（未解决）

- **现象**：`ui-list-scrolled-bottom.png` 中，会话列表尾部文字仍出现在 Tab Bar 玻璃下方。
- **已试**：`ConversationListScreen` 的 `List` 加 `.contentMargins(.bottom, 100, for: .scrollContent)` 与 140 两档，截图未见明显额外留白，怀疑 `contentMargins` 对 `List` 的实际效果有限，或滚动未真正到底。
- **未证实**：截图带滚动残影，无法据此断言 contentMargins 完全无效；也未对角色/模型/云端/朋友圈四个页面的长列表逐一验证。
- **下一步**：改用 `List` 末尾透明 footer spacer 或给每个 tab 的根滚动视图统一加底部 inset；取证用例需等待滚动完全静止、并用 `app.tables`/`collectionViews` 的末行 `isHittable` 作断言，而不是只看截图。
- **阻塞**：否，但属于阶段 B 未闭合项，**不得宣称「长列表不被遮挡」已验证**。

## K16. 语音通话「一按开始就闪退」：AVFoundation 的 ObjC 异常穿透 Swift do/catch（已修复，真机仍待验收）

- **现象**：点进语音通话、按「开始聆听」立即闪退。此前用「隐藏 `chat-voice-call` 入口」止血，功能未修复。
- **复现与栈**：iPhone 18 Pro 模拟器 / iOS 27.2（本机无物理设备），独立临时副本加启动参数钩子触发 `listen()`；格式不匹配时 `installTap` 抛 `com.apple.coreaudio.avfaudio: Failed to create tap due to format mismatch`，栈落在 `AVAudioEngineGraph::InstallTapOnNode` → `-[AVAudioNode installTapOnBus:bufferSize:format:error:block:]` → `VoiceCallScreen.listen()`，终止类型 `EXC_CRASH / SIGABRT`。崩溃报告 `~/Library/Logs/DiagnosticReports/LumaLocal-2026-11-15-163548.ips`，完整记录见 `ios/evidence/voice-call-crash-repro-2026-11-15.md`。
- **根因**：AVFoundation 在音频会话 / 输入格式 / tap 安装失败时抛 Objective-C `NSException`，Swift `do/catch` 只处理 `Error`，未接住的异常直接 `abort()`。原实现还用 `installTap(format: nil)`、只在检查阶段读一次输入格式，且生命周期分散在 `onChange(of: generatingFor)`、`speakReply → resumeAfterSpeaking → listen()` 递归、`scenePhase` / `onDisappear` 中，可重复安装 tap 或并发访问 C recognizer。
- **已排除**：`NSMicrophoneUsageDescription` 已声明；中文 `x-asr-480ms` 四个模型文件是真实文件、非 LFS 指针且构建产物齐全；Vosk 动态框架的 K2 冲突未复现，未回退静态链接。
- **解决**：新增 `VoiceAVFCatchException.{h,m}` 的 Objective-C `@try/@catch` 桥接；纯 Foundation 的 `VoiceCallState.swift` 单一状态机 + 代次 ID；`VoiceEnvironmentProbe.swift` 只读体检；`VoiceCallScreen.swift` 改为单 Task 循环、显式 `inputNode.outputFormat(forBus:)` 作 tap 格式、先 `removeTap` 再 `stop`、`setActive(false)` 幂等；入口恢复并在环境不可用时禁用并给出原因。
- **注意**：iOS 27 SDK 的 `installTapOnBus:bufferSize:format:block:` 已标记 deprecated，替代方法 `installTapOnBus:bufferSize:format:error:block:` 为 `NS_REFINED_FOR_SWIFT`；即便走新 API，格式不匹配仍会抛 `NSException`，**不能只靠 Swift `try/catch`**。显式 format 必须与 `inputNode.outputFormat(forBus:)` 完全一致，不能凭模型采样率猜 16 kHz。
- **验证**：`sh ios/scripts/verify.sh` **103/103**；`xcodebuild ... build` **`** BUILD SUCCEEDED **`**；`build-for-testing` **`** TEST BUILD SUCCEEDED **`**；定向 `xcodebuild test` **7/7 全过**（`VoiceAVFExceptionBridgeTests` 2/2，4 个语音 UI 用例 + `testChatComposerPlusHoldsModelOptions` 5/5），`** TEST SUCCEEDED **`。未改动基线 `f1793a2` 上 `testRoleMomentsAndWhispersFromTheirEntryPoints()` 同样失败，属既有失败；本轮未跑全量 UI 回归。
- **阻塞**：否（模拟器崩溃已消除）。**真机麦克风→ASR→本地回复→TTS 闭环、真机签名、Apple 智能实际生成仍未验收**（K7 / IOS-QA-01），模拟器通过不等于真机可用。

## K-next. iOS 模拟器 test runner 连接挂起（2026-11-21，环境级，非产品代码）

- **现象**：`xcodebuild ... -only-testing:LumaLocalTests test` 编译全部成功，但测试阶段报 `LumaLocal (...) encountered an error (The test runner hung before establishing connection.)`，`** TEST FAILED **`；xcresult 显示 `passedTests=0, failedTests=1`（runner 级失败，无任何用例实际执行）。
- **触发条件**：目标模拟器 id `6D07C695-82CE-4816-8E1E-8478AF167D31`（旧文档记为 iPhone 18 Pro / iOS 27.2，实测为 **iPhone 17 Pro / iOS 26.5**）。首次为 Shutdown 状态，启动到 Booted 后重试仍然挂起，连续两次均失败。
- **已试无效**：直接 test（Shutdown）→ 失败；`simctl boot` 到 Booted 后重试 → 同样失败；加 `OTHER_SWIFT_FLAGS=-disable-sandbox`（K1 规避）仍失败。
- **结论**：属模拟器 runner 环境/版本不匹配问题，与产品代码无关（本批次 iOS 零改动，`verify.sh` 131/131 与 `xcodebuild build` 全绿）。
- **下一步**：换用与工程匹配的模拟器（如真实 iPhone 18 Pro / iOS 27.2 设备 id `3E2DCA03-...` 或 `D9866ADC-...`）或清理 DerivedData 后重跑；不要在产品代码里找原因，也不要反复重试同一 id。
- **阻塞**：仅阻塞"iOS 模拟器 XCTest 实跑"这一项证据；不阻塞构建、逻辑测试与 Android 全部验证。
