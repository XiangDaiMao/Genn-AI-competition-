# LumaLocal · iOS

原生 SwiftUI 工程，最低部署目标 iOS 17，Bundle ID `com.luma.local`。可在「本地模型」从系统「文件」导入 GGUF，并在「对话」使用端上文字推理。也可在「云端」配置 OpenAI 兼容或 Anthropic Messages 服务。角色和会话保存在设备上，云端密钥存放在钥匙串。

最新验证与接手顺序见 [Android 对齐交接](ANDROID-PARITY-HANDOFF.md)。

## AI 模型署名与北京时间（所有 AI 必须遵守）

- **接手即声明**：开始工作时，在第一份接手回复或交接记录中写明实际使用的模型名称和当前北京时间（UTC+8，Asia/Shanghai），并确认已阅读此规则；交接时记录最后提交的 SHA、实际模型和北京时间。
- **每次 Git 提交必须署名**：在 Commit Message 正文末尾单独增加一行：`实际模型名 于 YYYY 年 M 月 D 日 北京时间 上午/下午 H 时 mm 分`。例如：`DeepSeek 于 2029 年 7 月 13 日 北京时间 上午 7 时 38 分`。提交前读取实际北京时间；不能使用过期时间或猜测模型版本。模型无法确认时如实写 `模型型号未确认`，不得伪造。
- 这里的署名是 **Commit Message 正文**，不能代替正常的提交摘要，也不能冒充 Git 的 author / committer 身份；通过 GitHub API、CLI 或自动化提交同样必须遵守。禁止为补署名改写已有 Git 历史或强推。
- **每次移交必须提醒下一位 AI**：在接手文档的显眼位置重复这条规则，注明最近一次完成/未推送的提交及其模型署名与北京时间；不能把提交消息里的署名当作测试或验收通过的证据。

## GGUF 本地推理

从仓库根目录运行以下命令。需要 Git LFS、Xcode 和 CMake。Git LFS 取回随 App 打包的普通话模型。CMake 可从 PATH 使用，也可通过 `CMAKE` 指定路径。脚本从仓库已有的 llama.cpp 源码生成 Apple Silicon 模拟器和 iPhone arm64 的静态 XCFramework。

```sh
git lfs pull
sh ios/scripts/build-llama.sh
sh ios/scripts/prepare-offline-speech.sh
sh ios/scripts/prepare-litert.sh
xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocal \
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
```

在 App 的「本地模型」点击「导入 GGUF」，选取一个小型量化模型。导入完成后会选中该模型。「对话」输入框上方可以切换回复来源。GGUF 使用 CPU，在设备内加载权重并逐段生成文字。可为每个模型单独设置上下文长度和输出上限。

「本地模型 → 在线下载」提供 SmolLM2 135M 和 Qwen2.5 0.5B 的 GGUF 量化文件。目录锁定 Hugging Face 上的版本。支持前台暂停、取消和 HTTP Range 续传，重启后能继续已有的部分文件。校验文件大小与 SHA-256 后才加入模型库。设置 `TEST_RUNNER_LUMALOCAL_VERIFY_LIVE_RESUME=1` 可在模拟器验证下载已固定模型的最后 1 MiB 并校验安装。

真实下载 UI 测试默认跳过。在尚未下载 Qwen 的 QA 模拟器上，可以给下方的 `xcodebuild test` 命令加上环境变量 `TEST_RUNNER_LUMALOCAL_RUN_LIVE_DOWNLOADS=1`。该用例会取消一次进行中的下载，然后重新下载约 491 MB 并生成本地回复。

模型文件和编译出的 XCFramework 保存在本机。测试 fixture 由以下脚本校验和准备。传入独立 QA 模拟器的 UDID 时，脚本还会把模型放进该模拟器的「文件」，供文件选择器 UI 测试使用。

```sh
sh ios/scripts/prepare-gguf-test.sh <QA-模拟器-UDID>
```

已覆盖无效 GGUF 拒绝、系统「文件」选择器导入、重启后选中状态恢复、端上生成和回复持久化。测试模型仅供验证，用户需自行导入日常使用的模型。

## 当前接管状态

- WorkBuddy 拆分了聊天、角色、本地模型和云端设置页面，增加了图片附件存储、Markdown 消息渲染、角色预设、连接测试、身份与朋友圈的基础实现，以及五个原生标签和外观设置。
- 接管时整工程卡在两处聊天粘贴 API 和一处朋友圈照片 Optional 绑定。修复后可用 Xcode 27.2 构建模拟器与 iPhone 目标。聊天详情的导航注册已移入对应的导航栈。
- 聊天附件可从相册、文件或系统剪贴板添加，缩略图可打开大图。OpenAI 兼容与 Anthropic Messages 的云端请求按 Android 格式发送本轮图片，历史仍按文字发送。支持 JPEG、PNG、GIF 和 WebP。本地 GGUF 推理仅接受文字，用户可以清除附件或切换回复来源。
- 保存云端连接前会先确认旧密钥。读取失败时中止保存，已知旧值时才允许写入并在资料保存失败后回滚。同一密钥编辑连接信息时只更新资料。
- 启动时恢复上次选择的身份。会话、朋友圈与评论按身份隔离，角色、已安装模型和云端连接全局共用。首次读取旧身份时按 UUID 合并共享配置，保留旧会话文件和钥匙串记录。相同 UUID 优先保留默认资料文件的配置。
- 角色可跟随全局设置或指定本地模型、已保存的云端连接。发送和重新生成使用相同的路由，专属连接失效时提示重新选择。朋友圈支持以当前身份发帖、点赞、手动评论和删除评论。
- 朋友圈支持三张照片、角色批量发动态和单角色生成评论。角色发帖和评论使用全局模型，聊天加号里的悄悄话使用角色模型设置。三条生成路径都使用独立单轮上下文。
- 身份支持昵称、自述和本机照片。世界观按身份独立保存，角色加入新世界观时移出旧世界观。聊天和角色生成会载入当前身份资料与角色所在的世界观。占卜使用与 Android 相同的 22 张牌，在本机随机抽取三张。
- 聊天工具包含深度思考和语音通话。思考开关作用于本轮提示，流式正文过滤标签中的推理。通话沿用 Android 的中文 X-ASR 模型，通过 Sherpa-ONNX 本地转写，强制本地模型回复，使用系统语音播报。
- 已接入 LiteRT-LM 0.18.1 和 Android 的 Gemma 下载目录。使用目录中相同的 Gemma 4 E2B 文件在 iOS 模拟器导入、推理并保存了回复。下载支持优先源选择和失败回退，跨源复用部分文件后仍校验完整 SHA-256。
- 云端有 Android 的服务商预设和普通、会员、PRO 权限。降级锁定多余连接并保留记录。会员可选择在进入发动态页时自动使用已配置的云端模型，PRO 可保存默认和本次动态提示词。
- `AppTests/` 覆盖身份迁移、资料隔离、角色模型路由、密钥处理、图片请求和本地推理。`UITests/` 覆盖重启恢复、朋友圈评论、系统粘贴、附件预览和本地模型导入。
- Android 原版支持本机推理与可选云端模型。iOS 已接入仓库中的 llama.cpp 和云端模型的 SSE。真机的内存、速度和长会话表现仍需实测。

在仓库根目录运行 `sh ios/scripts/verify.sh` 可执行独立的 Swift 逻辑测试。该脚本只检查协议和数据格式，iOS App 的编译和运行使用下面的 Xcode 命令。

使用独立测试模拟器运行 Xcode 测试。在仓库根目录先通过 `xcrun simctl list devices available` 查找模拟器 ID，再运行以下命令。

```sh
xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocal \
  -destination 'platform=iOS Simulator,id=<UDID>' \
  -parallel-testing-enabled NO test
```

以下为 WorkBuddy 较早版本的历史交接记录。当前实现与构建状态见上方。

## 本次接手完成的改动（2026-11-08）

- 修复 `ChatStore.swift` / `CloudChat.swift` 中 3 处确凿缺陷，另做 1 处行为无变化的防御性重构（见文末），未改架构、未改中文 UI 文案、未改 `Package.swift`、`project.yml`、`LumaLocal.xcodeproj`，也未改动 Android 侧。
- 新增 `Tests/LogicTests.swift`（30 项断言、`@main` 入口）与 `scripts/verify.sh`，提供阶段 A 的 macOS 静态验证（只用 Swift 工具链，不调用 iOS SDK）。
- `ios/` 仍是本地未跟踪目录（`?? ios/`），尚未提交或推送。动工前已整目录备份到 `/Users/geekaca-rental/WorkBuddy/2026-11-08-11-31-09/backup/ios-before-20261108-114431/`。

## 当前环境（实测，2026-11-08）

本机 **macOS 27.2（build 26B123，arm64）**，完整 Xcode 27.2 与 iOS Simulator Runtime 已就绪：

| 检查项 | 实测值 |
| --- | --- |
| `xcode-select -p` | `/Applications/Xcode.app/Contents/Developer` |
| `xcodebuild -version` | Xcode 27.2 / Build 27B52 |
| `xcrun --sdk iphonesimulator --show-sdk-path` | `/Applications/Xcode.app/Contents/Developer/Platforms/iPhoneSimulator.platform/Developer/SDKs/iPhoneSimulator27.2.sdk` |
| `xcrun simctl list runtimes` | iOS 27.2（24B8117、24B91016s）与 watchOS 27.2；可用 iPhone 17 / 17e / 18 Pro / 18 Pro Max / iPhone Air 及 iPad 设备 |
| `swift --version` | Apple Swift 6.4.2（swiftlang-6.4.2.1.9），target `arm64-apple-macosx27.2.0` |
| 磁盘 | 可用约 168 GiB |

**工具链差异要如实保留**：阶段 A 用的是 Command Line Tools 的 Swift 6.3.3（target `arm64-apple-macosx28.0`）；阶段 B 用的是 Xcode 27.2 的 Swift 6.4.2，两者不是同一编译器。升级 macOS 本身不会自动安装完整 Xcode，Xcode 需单独安装（历史背景）；本机现已具备，无需再装。

当前状态：阶段 A 已完成；阶段 B 的 **iOS 专属编译闸门在带环境绕行参数的诊断构建下通过**（详见下节，且原样命令仍失败）；**基于该诊断构建产物，iOS App 已在 iPhone 18 Pro（iOS 27.2）模拟器启动并显示 SwiftUI 三 Tab 界面，进程持续存活、无崩溃与致命日志**（详见「阶段 B（续）」）。云端与交互功能未做真实联调，人工／真机待验清单见下。

### 环境校验命令（只读，可自行复核）

```sh
xcode-select -p
xcodebuild -version
xcrun --sdk iphonesimulator --show-sdk-path
xcrun simctl list runtimes
swift --version
```

换机或重装时，请用**本人 Apple Account** 从 **Mac App Store**（或 Apple Developer 官网）获取 Xcode 27.2，并在 Xcode → Settings → Components 安装 iOS Simulator Runtime；**不要从第三方 DMG／网盘镜像／来历不明的安装包安装，不要挂载或运行任何 `.dmg`**。上一任交接里推荐旧版 Xcode 与旧版下载页的说法已作废。

## 历史验收记录（WorkBuddy，2026-11-08）

以下日志来自 WorkBuddy 当时的环境。当前 Xcode 27.2 构建和模拟器结果见 [Android 对齐交接](ANDROID-PARITY-HANDOFF.md)。

### 阶段 A：macOS 静态验证（已执行）

在仓库根目录运行：

```sh
sh ios/scripts/verify.sh
```

脚本做三件事：① `swift build --package-path ios` 在 macOS 上编译链接全部 Swift 源码；② 用 `swiftc` 只编译 `CloudChat.swift`、`ChatModels.swift` 与 `Tests/LogicTests.swift`（排除带 `@main` 的 SwiftUI 入口、带 `@Observable` 宏的 `ChatStore.swift` 与钥匙串代码），产出临时可执行文件运行 30 项断言；③ 只打印、不执行需要 Xcode 的命令。

真实结果（阶段 A 使用 Command Line Tools 的 Swift 6.3.3）：macOS 目标编译链接成功；逻辑测试 **30 项全部通过**。覆盖 SSE 解析（OpenAI `[DONE]` / content delta / error，Anthropic `content_block_delta` / `message_stop` / error）、CRLF 与 LF 分帧、`makeRequest` 两种协议的 URL／header／body 差异（system prompt 位置、`x-api-key` 与 `Authorization`）、`Persona`／`Conversation`／`ChatData` 的 JSON 往返、`Connection.endpoint` 对非法与非 HTTPS 地址的拒绝。

系统升级前 `swift build --package-path ios` 直接成功；升级后在当时的受限执行环境中，SwiftPM 无法再嵌套自己的 manifest 沙箱（报 `sandbox_apply: Operation not permitted`），改用等价的 `swift build --package-path ios --disable-sandbox` 复跑成功（`Build complete! (0.21s)`），编译产物一致、无回归。这不是代码问题。`verify.sh` 的默认路径先跑原命令，遇嵌套沙箱自动回退 `--disable-sandbox` 并如实打印实际命令与附加参数；仍可用 `LUMALOCAL_SPM_FLAGS` 显式指定参数。

**阶段 A 只证明 macOS 目标下的纯逻辑与语法正确，不覆盖 iOS SDK 专属代码。**

### 阶段 B：当时的 iOS 专属编译结果

主理人三次实测，完整日志在 `/Users/geekaca-rental/WorkBuddy/2026-11-08-11-31-09/qa-tests/`：

| 日志 | 通道与命令 | 结果 |
| --- | --- | --- |
| `stageB-build-lead.log` | 普通通道，原样 `xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocal -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build` | `BUILD_EXIT=65`；294 处 `@Observable`／`@State` 宏展开错误、7 处 `sandbox_apply: Operation not permitted` |
| `stageB-build-nosandbox.log` | 显式无沙箱隔离通道，同一条原样命令 | `BUILD_EXIT=65`；260 处宏错误、7 处 `sandbox_apply`。证伪「换个非嵌套通道就好」 |
| `stageB-build-diag.log` | 命令行临时覆盖 `OTHER_SWIFT_FLAGS='-disable-sandbox'`（**不改工程文件、不改产品源码、不加其它 flag**） | **`BUILD_EXIT=0`，`** BUILD SUCCEEDED **`；宏错误 0、`sandbox_apply` 0、`error:` 0** |

诊断构建产物已核实完整：`/Users/geekaca-rental/Library/Developer/Xcode/DerivedData/LumaLocal-gxoabsohzfadmjaaioskahvzoxsl/Build/Products/Debug-iphonesimulator/LumaLocal.app` 含主可执行文件 `LumaLocal`（71 KB）、`LumaLocal.debug.dylib`（2.3 MB）、`Info.plist`、`PkgInfo`，`lipo -info` 为 universal x86_64 + arm64。

**结论必须分层看，两条都要在**：

- **原样命令仍然失败**，不能写成「原样构建成功」。两次失败的根因是 Xcode 的 `swift-plugin-server` 宏插件子进程内部 `sandbox_apply` 失败，属于工具链环境问题；**不是产品代码缺陷、不是 iOS SDK 专属问题、不是 Swift 6.4 严格并发问题**。
- **iOS 专属编译闸门在带环境绕行参数的诊断构建下通过**：产品代码在真实 iOS 27.2 SDK + Xcode Swift 6.4.2 下完整编译、零 error，`#if os(iOS)` 分支、`.completeFileProtectionUnlessOpen` 文件保护选项、iOS 钥匙串以及 SwiftUI 的 iOS 行为都真正过了类型检查 —— 这些是阶段 A 的 macOS `swift build` 覆盖不到的部分。
- 该成功来自命令行临时覆盖参数，**不是**工程文件或产品源码的改动，也未写回 `LumaLocal.xcodeproj`。

复现命令（供参考，注意区分两者）：

```sh
# 当时的原样命令，BUILD_EXIT=65
xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocal \
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build

# 诊断构建：临时覆盖参数，实测 BUILD_EXIT=0
xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocal \
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO \
  OTHER_SWIFT_FLAGS='-disable-sandbox' build
```

### 阶段 B（续）：iPhone 模拟器启动与界面验证（已执行）

设备与启动：**iPhone 18 Pro**，UDID `2AA66159-0A07-46E3-B97B-D466E0960984`，runtime iOS 27.2。`simctl list devices available` EXIT=0 后动态选机；`boot` EXIT=0，`bootstatus -b` 27 秒 Finished，状态 Booted。`simctl install` EXIT=0；`simctl launch` EXIT=0，输出 `com.luma.local: 13204`，**PID 13204**。

安装产物为上述诊断构建的 `DerivedData/.../LumaLocal.app`：主可执行文件 72,904 B、`LumaLocal.debug.dylib` 2,344,296 B、universal x86_64 + arm64；BundleID `com.luma.local`、MinOS 17.0、DTPlatformName `iphonesimulator`。

**三张截图全部如实记录，不只留好看的那张**（三文件均在 `qa-tests/` 下，已核实存在；第三张为全新文件名，未覆盖前两张）：

| 截图 | 时间 / 大小 | 内容 |
| --- | --- | --- |
| `qa-tests/stageB-screenshot.png` | 14:26，73,185 B | **整片白屏**，只有状态栏与 Home Indicator，界面在该时点未渲染。事实如实保留，不隐瞒、不美化；定性见下方「首张白屏的三层表述」 |
| `qa-tests/stageB-screenshot-2.png` | 14:28，150,295 B（等待 6 秒后重截） | **完整 SwiftUI 三 Tab 界面**。主理人与 QA 均用 ViewImage 实际查看并逐字记录：大标题「对话」、右上角圆角铅笔新建按钮、中部灰色双对话气泡 +「还没有对话」+「点右上角选择角色，开启一段新对话。」、底部标签栏「对话」（蓝色选中／蓝色气泡图标）、「角色」（双人图标）、「云端」（云图标）；无错误提示、无崩溃弹窗、排版正常，空状态与 README 描述一致 |
| `qa-tests/stageB-screenshot-3.png` | 14:39:51，150,489 B（`SCREENSHOT3_EXIT=0`，launch 后 13 分钟再截） | **仍是完整 SwiftUI 三 Tab 界面**。主理人用 ViewImage 实际查看确认：大标题「对话」、右上铅笔新建按钮、灰色双对话气泡 +「还没有对话」+「点右上角选择角色，开启一段新对话。」、底部「对话」蓝色选中 /「角色」/「云端」，排版正常、无错误弹窗。**第三张证明 UI 稳定存在，不是某一瞬间闪出** |

**首张白屏的三层表述（事实 / 被推翻的推断 / 未定位的成因）**：

1. **事实成立**：14:26 首张截图确为整片白屏，只有状态栏与 Home Indicator，界面在该时点未渲染；不隐瞒、不美化。
2. **推断被推翻**：曾推断为「持续白屏 / 界面一直未渲染」，但被 14:28 与 14:39:51 两张后续截图、PID 13204 持续 `running` 且 `last exit code = (never exited)`、SpringBoard `visibility: Foreground`、零崩溃报告推翻；据此把首屏现象**定性为冷启动首帧时序现象**，而非持续白屏或渲染失败。
3. **成因未定位，不写成已确认原因**：QA 找到的可证伪线索仅为**假设** —— Info.plist 的 `UILaunchScreen` 为空字典、无 `UISupportedInterfaceOrientations`，日志有 `Manifest is empty`、`doesn't support any valid orientations`、`Failed to capture launch image snapshot due to missing manifest`；假设是「冷启动无预生成快照、SplashBoard 同步兜底生成启动图导致首帧推迟」。但**未做逐帧计时、未做对照实验、未改配置验证因果**，只能标为未证实假设。WindowGroup 空内容、`@Observable` 在 `-disable-sandbox` 诊断构建下的运行时差异、SwiftUI 27.2 渲染时序等其它方向同样无证据证真／证伪，全部标为未定位假设。

**进程存活证据（用等价 launchctl 只读命令替代不可用的 ps）**：`launchctl print 'user/501/UIKitApplication:com.luma.local[a4d9][rb-legacy]'` 拿到 `state = running`、`pid = 13204`、`last exit code = (never exited)`、`active count = 1`，证明进程被拉起且从未退出。**如实记录本环境 ps 家族整体不可用**：`ps -p` 被沙箱拒绝（operation not permitted，`PS_EXIT=127`）、`ps -A` / `ps aux` EXIT=2、`/bin/ps` EXIT=111、裸 label `launchctl list com.luma.local` EXIT=113；未把 ps 失败当作进程死亡证据，改用上述等价 launchctl 只读命令。

**日志与崩溃证据**：启动日志出现 `LumaLocal[13204:1957e]` 行（14:26:34）；宿主 DiagnosticReports 无 `LumaLocal-*`、模拟器 CrashReporter 为空、`.ips` 里 grep `luma` 0 命中；模拟器侧 `--last 15m` + predicate 共 2148 行里致命关键字（`SIGABRT` / `SIGSEGV` / `NSException` / `Fatal error` / `EXC_BAD_ACCESS` 等）0 行、SwiftUI 关键字 0 行、`LumaLocal[13204]` 进程行 274 行。其中一条 `Df LumaLocal[13204] BUG in libdispatch: 26B123 ... - 0x4` 是 Df 级版本／客户端 API 提示而非崩溃，此后进程持续运行，如实记录、不夸大也不隐去。SpringBoard 有 `Bootstrapping app<com.luma.local> ... foreground-interactive` 与 `visibility: Foreground`，排除「截到主屏 / 空白启动屏」。App 相关 Error 级 30 条均为系统服务噪声（SplashBoard 缺 orientation/launch image、runningboardd Memorystatus、cfprefsd 首次启动等），最终 UI 正常，不判缺陷；设备最终仍 Booted。

**一句话结论（可直接引用）**：

> iOS App 已成功在 iPhone 18 Pro（iOS 27.2）模拟器启动并显示 SwiftUI 三 Tab 界面（对话/角色/云端），进程持续存活、无崩溃与致命日志；但这是基于 `OTHER_SWIFT_FLAGS='-disable-sandbox'` 诊断构建产物的验证，原样 `xcodebuild` 命令仍因 `swift-plugin-server` 宏插件沙箱故障失败，且云端与交互功能均未做真实联调。

**该结论的证据边界（不可省略）**：`simctl launch` 返回的 PID 13204 **只证明进程被拉起，不作为界面已渲染的证据**；界面渲染只以三张截图为准。首张 14:26 白屏按上述三层表述处理 —— 事实成立、「持续白屏／界面未渲染」推断已被推翻、定性为冷启动首帧时序现象且**成因未定位（均为未证实假设）**；三张截图合起来只证明 UI 稳定存在并显示，不证明任何交互或云端功能可用。

**以下人工／真机待验项本轮一项都没有做，不能写成已验证**：云端流式回复、停止生成保留半段、请求失败不落盘残缺回复、重启后历史恢复、角色与会话创建、连接保存与切换、`saveConnection` 真实钥匙串回滚与「读取瞬时失败但确有旧密钥时是否误清」这个数据安全隐患、真实 `URLSession` 取消路径下 `Task.isCancelled` 与 `URLError.cancelled` 一致性、`@Observable` 在 iOS 上的刷新、生成期间全局单会话限制、真实服务端 SSE、真机部署、真实服务商联调。**本轮未写入任何真实 API 密钥、未联网调用真实服务商。**

## 已修复的缺陷与保留的设计取舍

- `ChatStore.finish()` 原先无论成功／失败／取消都把 `partialReply` 当成一条完整助手消息写回：请求失败时用户已看到错误提示，聊天里却多出一条无标注的残缺回复，重启后仍在。现改为只有「正常完成」或「用户主动停止」时才提交；停止生成仍会保留已收到的半段回复。
- `ChatStore.saveConnection()` 原先先读旧密钥用于回滚，钥匙串读取失败会抛错并跳过整个保存，导致连只改名称／地址／模型也存不了。现改为读取失败按「无旧值」继续保存，回滚时清除本次写入的密钥。
- `CloudChat.EventStream.dispatch()` 原先在 Anthropic `message_stop` 等终止事件上仍要求 payload 是合法 JSON；兼容网关发 `[DONE]` 或只发 `event: message_stop` 时会误报「无效响应」或「连接中断」。现把终止标记识别提前到 payload 解析之前。
- `EventStream.end()` 现改为透传 `consumeLine()` 的返回值且不再二次 `dispatch()`，但这是**防御性重构，行为无可观测变化，不是修复了可复现缺陷**：`consumeLine()` 只有空行（`value.isEmpty`）时才可能返回非 nil，而 `end()` 调用它的前置守卫是 `!line.isEmpty`，两者互斥，`return chunk` 是死分支；流末尾最后一个 chunk 不丢失靠的是紧随其后的 `dispatch()` 派发残留 payload。QA 变异测试把该处改回丢弃返回值后，工程师 30/30 与 QA 边界 16/16 仍全部通过。代码本身正确，保持不变。
- **保留的设计取舍**：`ChatStore.send()` 的 `guard generatingFor == nil` 使任意一次生成期间所有会话都无法发送。状态只有一份 `partialReply` / `generatingFor` / `generation`，UI 发送按钮也全局禁用；放开需按会话重构状态，属于架构改动，本次不做。

`project.yml` 是 XcodeGen 配置，修改工程设置时可用 XcodeGen 重新生成随源码提供的工程文件。

## Android v0.11.3 对齐清单（早期基线）

Android 源码和仓库根目录的 `HANDOFF.md` 是功能验收基准。

| 功能 | iOS 已有 | 仍需对齐 |
| --- | --- | --- |
| 聊天、角色和图片 | 本地与云端文字、会话历史、停止和重新生成、角色预设与指定模型、云端图片请求与大图预览 | 行内 Markdown、思考内容独立展示、角色专属服务商配置、视觉模型实服验证 |
| 身份与朋友圈 | 身份照片和自述、身份恢复和数据隔离、最多三张照片、点赞和手动评论、角色 AI 发帖和评论 | 自定义动态提示词、目标角色、角色点赞和自动生成流程、云端生成实服验证 |
| 陪伴功能 | 世界观管理和角色换组、悄悄话生成与删除、离线三张牌占卜 | Android 备份兼容、更多真机与视觉回归 |
| 模型与下载 | GGUF 与 LiteRT-LM 导入推理、Android Gemma 目录、下载源切换、暂停续传与校验 | Gemma GPU 版、E4B 和本地图像输入的真机验证 |
| 离线通话 | 内置同款中文模型、英语 Vosk 模型导入、实时本地转写和回复、语音通话界面与系统播报 | 真机麦克风与播报闭环 |
| 数据与外观 | iOS 本地持久化、钥匙串、Android v2 朋友圈 ZIP 导入导出、原生标签与外观设置 | 统一玻璃材质及交互动效 |
