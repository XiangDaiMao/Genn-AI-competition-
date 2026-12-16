# Genn AI iOS 开发交接 · 2026-11-16

继续在 `/Users/geekaca-rental/Documents/Codex/2026-11-15/jian-c/work/LumaLocal` 开发。分支为 `ios/native-port`，交接时本地 HEAD 为 `8523891`，GitHub 远端为 `XiangDaiMao/222`。本轮改动都在当前工作树，新增目录也在这个工作树里。接手先看 `git status --short --branch` 和 `git diff`，保留已有 WorkBuddy 本地提交。`LumaWatch.xcscheme` 的工作树变更、未跟踪的 `app/`、`build/` 和 `ios/AppTests/Fixtures/` 中的 WAV/ZIP 文件在本轮之前已存在。上一版 IPA 已交付。本轮未提交或推送 GitHub，也未导出或上传新 IPA。

## 目标和现状

- **iOS 界面设计。** [官方设计指南摘录和项目实施建议](DESIGN-GUIDELINES.md) 覆盖信息、聊天、角色资料卡、朋友圈、设置，以及系统组件、动态字体、触控区和对比度。此次界面改动集中在聊天设置和消息内折叠展示。聊天输入区只承载附件、输入和发送相关操作，深度思考继续由会话工具栏控制。面向用户的界面使用 Genn AI 的名称与自己的功能文案。
- **灵动岛与锁屏。** 正常文字对话开始时创建 Live Activity，分准备、生成和整理回复阶段。成功后短暂显示完成，停止或失败时结束。系统卡片只显示应用名与状态，点按通过会话 UUID 返回当前身份对应的聊天。聊天的正文、角色名、思考内容留在应用内。用户可在「我的 → 设置 → 聊天」关闭实时活动。
- **后台生成。** 前台发起的文字生成通过 `UIApplication.beginBackgroundTask` 申请有限的后台时间。系统回收时取消任务，保留已接收的正文或落下失败提示，回到聊天后可重试。强退、系统回收进程或超出后台时间均会结束进程内生成。Live Activity 负责状态展示，执行时间由系统分配。
- **供应商允许的思考内容。** DeepSeek 官方接口读取受支持模型的 `reasoning_content`，Claude 官方接口在会话开启「深度思考」时请求自适应思考摘要。消息内使用原生折叠控件标注来源。关闭「显示模型思考内容」立即隐藏旧内容和正在显示的思考，后续请求只保存正文。Apple 智能、本地模型、其他接口继续显示正文，旧记录里缺少来源的思考字段保持隐藏。

## 代码入口

| 位置 | 职责 |
| --- | --- |
| `ios/LumaLocal/LiveActivity/ChatGenerationActivity.swift` | 申请后台时间，管理 Live Activity 创建、更新、结束及孤立活动清理。 |
| `ios/LumaLocal/LiveActivity/ChatGenerationAttributes.swift` | App 和扩展共享状态、文案和会话链接。 |
| `ios/GennLiveActivity/` | Lock Screen 和 Dynamic Island 的 WidgetKit 界面。已在 `project.pbxproj` 和 `project.yml` 注册并嵌入 App。 |
| `ios/LumaLocal/ChatStore.swift`、`LumaLocalApp.swift` | 生成流程、用户偏好、身份校验与会话导航。 |
| `ios/LumaLocal/ChatModels.swift`、`CloudChat.swift` | 供应商地址与模型识别、请求与流式解析、思考来源持久化。 |
| `ios/LumaLocal/UI/Chat/`、`Markdown/RichTextBlocks.swift` | 正文、流式气泡以及带来源的原生折叠区。 |
| `ios/AppTests/ChatStoreTests.swift` | 新增思考来源、开关持久化、拒绝未知来源以及 ActivityKit 生命周期测试。 |

## 验证与接手顺序

1. 已通过 115 项独立逻辑测试和 Xcode 模拟器测试构建。已检查模拟器产物，`GennLiveActivity.appex` 打进了 `LumaLocal.app`，主应用声明了 `NSSupportsLiveActivities`。源码注册检查为 56 项、0 缺失，`git diff --check` 通过。
2. 本次 3 项定向模拟器测试全部通过。覆盖 ActivityKit 创建、更新、结束与链接解析，模拟 DeepSeek 官方思考字段的保留和开关持久化，以及未知来源的思考内容过滤。完整日志在仓库根目录的 `../genn-live-targeted.log`。
3. 优先在带灵动岛的实体 iPhone 验证生成中按 Home 和锁屏、展开活动、点按回到原会话、停止、网络失败和系统结束后台任务。模拟器的 ActivityKit 用例只能验证状态生命周期，真机锁屏和持续时间还需实测。无灵动岛设备验证锁屏入口。
4. 用有效的 DeepSeek 和 Claude 官方账号实测两种设置状态，确认服务端摘要和公开字段符合预期。用真机的大字号与 VoiceOver 检查设置和折叠控件。交付新 IPA 前用已有签名流程检查 WidgetKit `.appex` 的签名、嵌入与安装结果。

```sh
sh ios/scripts/verify.sh
python3 ios/scripts/add_sources.py --check
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
xcrun simctl list devices available
xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocal \
  -configuration Debug \
  -destination 'platform=iOS Simulator,id=0CF1FE8B-EBF0-4330-A578-67900FF33706' \
  -derivedDataPath ../DerivedData -parallel-testing-enabled NO \
  CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- OTHER_SWIFT_FLAGS=-disable-sandbox \
  -only-testing:LumaLocalTests/ChatStoreTests/testUntrustedThinkingDoesNotPersistOrAppearInTheAnswer \
  -only-testing:LumaLocalTests/ChatStoreTests/testOfficialThinkingPersistsWithSourceAndRespectsPreference \
  -only-testing:LumaLocalTests/ChatStoreTests/testGenerationActivityLifecycleAndChatLink test
```

`OTHER_SWIFT_FLAGS=-disable-sandbox` 是这台机器的 Swift 宏插件编译参数，`CODE_SIGN_IDENTITY=-` 仅为模拟器使用。真机签名按项目现有配置走。

[Apple Live Activities](https://developer.apple.com/design/human-interface-guidelines/live-activities) · [ActivityKit](https://developer.apple.com/documentation/activitykit/displaying-live-data-with-live-activities) · [UIKit 后台执行](https://developer.apple.com/documentation/uikit/extending-your-app-s-background-execution-time) · [DeepSeek 思考模式](https://api-docs.deepseek.com/guides/thinking_mode/) · [Claude 思考摘要](https://platform.claude.com/docs/en/build-with-claude/thinking)
