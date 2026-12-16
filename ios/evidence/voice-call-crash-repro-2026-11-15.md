# 语音通话「一按开始就闪退」复现记录（2026-11-15）

## 环境

- 设备：iPhone 18 Pro Simulator，UDID `2CEAC8E3-AE9C-474A-AAAD-95320A47BB13`，iOS 27.2（Xcode 27.2 / 27B52）。
- **无物理设备**：`xcrun devicectl list devices` 只列出模拟器，`xcrun xctrace list devices` 只有本机。因此**不是真机复现**。
- 麦克风授权：`xcrun simctl privacy <UDID> grant microphone com.luma.local`（授权状态 granted）。
- 识别模式：中文 X-ASR / `x-asr-480ms`（`-lumaVoiceLanguage zh-CN`）。构建产物内四个模型文件齐全且非 LFS 指针。
- 复现方式：`/tmp/luma-voice-repro` 是从 HEAD `f1793a2` 导出的**独立临时副本**，产品代码零改动，只加了一个启动参数自动打开语音页的钩子与 stage 日志；用 `xcrun simctl launch --console` 触发 `listen()`。

## OSLog（subsystem `com.luma.local` / category `VoiceRecognition`）

```
16:35:44.923 REPRO autostart listen()
16:35:44.923 REPRO stage=permission
16:35:44.949 REPRO stage=audio session
16:35:44.986 REPRO stage=session active
16:35:44.986 REPRO stage=inputNode
16:35:45.010 REPRO bypass format guard rate=0.000000 channels=2
16:35:45.604 REPRO stage=installTap
16:35:45.604 REPRO explicit tap format installed
```

无可用输入设备的对照组（`installTap(format: nil)` + `engine.start()`）：

```
16:34:00.084 Voice recognition failed locale=zh-CN stage=capture start
             domain=com.apple.coreaudio.avfaudio code=-10868
```

即：`setCategory` / `setActive` / `inputNode` 在模拟器上不抛异常；无输入格式时 `engine.start()` 抛的是可捕获的 `NSError`；**只有 tap 格式不匹配会抛不可捕获的 ObjC 异常**。

## 完整崩溃栈

stderr（`libc++abi: terminating due to uncaught exception of type NSException`）：

```
*** Terminating app due to uncaught exception 'com.apple.coreaudio.avfaudio',
reason: 'Failed to create tap due to format mismatch, <AVAudioFormat 0x102138c80: 1 ch, 16000 Hz, Float32>'
*** First throw call stack:
  0  CoreFoundation  __exceptionPreprocess + 172
  1  libobjc.A.dylib objc_exception_throw + 72
  2  CoreFoundation  -[NSException initWithCoder:] + 0
  3  AVFAudio        AVAudioEngineGraph::InstallTapOnNode(AVAudioNode*, unsigned long,
                      unsigned int, AVAudioFormat*, void (^)(AVAudioPCMBuffer*, AVAudioTime*), NSError**) + 548
  4  AVFAudio        -[AVAudioNode installTapOnBus:bufferSize:format:error:block:] + 452
  5  LumaLocal.debug.dylib  closure #1 in VoiceCallScreen.listen() + 2628
  6  LumaLocal.debug.dylib  partial apply for closure #1 in VoiceCallScreen.listen()
  7  libswift_Concurrency.dylib  completeTaskWithClosure(...)
libc++abi: terminating due to uncaught exception of type NSException
```

崩溃报告：`~/Library/Logs/DiagnosticReports/LumaLocal-2026-11-15-163548.ips`

| 字段 | 值 |
|---|---|
| exception | `EXC_CRASH (SIGABRT)` |
| termination | `Abort trap: 6`，byProc `LumaLocal`，pid 44428 |
| faultingThread | 0 |
| 栈顶 | `__pthread_kill → pthread_kill → abort → __abort_message → _objc_terminate → __cxa_throw → objc_exception_throw → +[NSException raise:format:] → AVAudioEngineGraph::InstallTapOnNode → -[AVAudioNode installTapOnBus:bufferSize:format:error:block:] → closure #1 in VoiceCallScreen.listen()` |

## 根因结论

1. `AVAudioNode.installTapOnBus:bufferSize:format:error:block:` 在输入格式与 tap 格式不匹配（以及输入路线在检查与安装之间发生变化）时抛的是 **Objective-C `NSException`**。Swift 的 `do/catch` 只处理 `Error`，异常穿透到 `objc_exception_throw` → `abort()` → `SIGABRT`，这就是「一点开始就闪退」。
2. 原实现只在检查阶段读一次 `input.outputFormat(forBus: 0)`，随后用 `format: nil` 安装 tap，且 `setCategory` / `setActive` / `inputNode` / `installTap` / `engine.start()` 全都没有 ObjC 异常兜底；任何一项失败都可能变成未捕获异常。
3. 生命周期由多个 `@State`、`onChange(of: store.generatingFor)`、`speakReply() → resumeAfterSpeaking() → listen()` 递归、`scenePhase` 与 `onDisappear` 分散管理，连续对话可能重复 `installTap`、对已停止的 engine 调 `removeTap`、或并发访问同一个 C recognizer。
4. 已排除：`INFOPLIST_KEY_NSMicrophoneUsageDescription` 已在 `project.yml` / pbxproj 声明；中文 `x-asr-480ms` 四个文件真实存在且构建产物齐全；`Vosk` 动态框架未回退静态链接（K2）。

## 修复对应关系

- `VoiceAVFCatchException.{h,m}`：`@try/@catch` 把任何 AVFoundation `NSException` 转成 `String` 交给 Swift 侧显示。
- `VoiceCallState.swift`：单一状态机 + 代次 ID，防重入、拒绝旧代次与重复事件；21 类失败原因全部有中文 UI 提示。
- `VoiceEnvironmentProbe.swift`：启动前只读检查权限、`currentRoute.inputs`、采样率/声道/格式、模型文件与回复模型；不可用即禁用入口并给出原因。
- `VoiceCallScreen.swift`：单个 Task 驱动整通通话；每轮用 `inputNode.outputFormat(forBus:)` 作显式 tap 格式；先 `removeTap` 再 `stop`，`setActive(false)` 幂等；连续对话循环代替递归。

## 修复后验证（2026-11-15）

- `sh ios/scripts/verify.sh`：**103/103**；`python3 ios/scripts/add_sources.py --check`：**46/46 已登记**。
- iPhone 18 Pro / iOS 27.2 模拟器：`xcodebuild ... build` **`** BUILD SUCCEEDED **`**；`build-for-testing` **`** TEST BUILD SUCCEEDED **`**。
- 定向 `xcodebuild test`：**7/7 全过，`** TEST SUCCEEDED **`**。`LumaLocalTests/VoiceAVFExceptionBridgeTests` 2/2；`LumaLocalUITests/ConversationFlowTests` 的 4 个语音用例 + `testChatComposerPlusHoldsModelOptions` 5/5。
- 未改动基线 `f1793a2` 上 `testRoleMomentsAndWhispersFromTheirEntryPoints()` 同样失败，确认是既有失败、非本次语音改动引入；本轮未跑全量 UI 回归。

## 仍未验收

真机麦克风 → 中文 X-ASR → 本地回复 → TTS 完整闭环、真机签名、Apple 智能实际生成。**模拟器通过不等于真机可用**（IOS-QA-01 明确要求不得用模拟器 PCM 测试代替真机闭环）。
