# LumaLocal 构建与测试指南

> 命令均来自真实使用过的构建/验收记录。**未在本机验证过的步骤已明确标注。**
> 当前构建机实测环境（2026-11-08 记录）：macOS 27.2（arm64）、完整 Xcode 27.2（Build 27B52）、Swift 6.4.2、iOS Simulator Runtime 27.2、磁盘可用约 168 GiB。

## 0. 环境要求

| 组件 | Android 端 | iOS 端 |
| --- | --- | --- |
| JDK 21 / Gradle 8.14.3（无 Wrapper）/ Android SDK API 36 | ✅ 需要 | 不需要 |
| Xcode + iOS Simulator Runtime | 不需要 | ✅ 需要（27.2 实测） |
| CMake | 仅改 JNI 时需要 | ✅ 编译 llama 需要 |
| Git LFS | ✅ | ✅（本机装在 `~/.local/bin`，PATH 不含时先 `export PATH="$HOME/.local/bin:$PATH"`） |

## 1. 从 GitHub 恢复仓库

```sh
git lfs install
git clone https://github.com/XiangDaiMao/Genn-AI-competition-.git
cd Genn-AI-competition-
git lfs pull   # 拉取 LFS 大文件：普通话 X-ASR 编码器等
```

**校验 LFS 是否真的展开了**（指针文本 ≠ 模型文件）：

```sh
ls -lh app/src/main/assets/speech/x-asr-480ms/encoder.int8.onnx
# 应为约 148 MiB；若显示几 KB 的文本，说明 LFS 未展开，重跑 git lfs pull
```

## 2. Android 构建（验证过的命令）

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export ANDROID_HOME="$HOME/Library/Android/sdk"
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties   # SDK 在别处则改路径

gradle :app:assembleDebug :app:testDebugUnitTest   # Debug 包 + 64 项 JVM 单测
gradle :app:assembleOptimized                      # 优化包（基线验收用）
```

产物：`app/build/outputs/apk/debug/app-debug.apk`、`app/build/outputs/apk/optimized/app-optimized.apk`。

安装与启动：

```sh
adb devices -l
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.luma.local/.MainActivity
```

- 常规构建直接打包 arm64-v8a 与 x86_64 预编译 so；**只有改 JNI 才需要 NDK + CMake**（源码在 `app/src/main/cpp/`）。
- 首次构建需访问 Google Maven / Maven Central / Gradle Plugin Portal。
- v0.11.3 验收基线：64 项 JVM 单测 + 41 项模拟器回归通过（历史记录，见根目录 HANDOFF.md）。

## 3. iOS 构建（验证过的命令）

### 3.1 依赖准备（幂等脚本，产物不入库）

当前 Mac 的框架已备齐；新机器或 Frameworks 缺失时执行：

```sh
git lfs pull
sh ios/scripts/build-llama.sh          # CMake 交叉编译 llama.cpp → Frameworks/llama.xcframework
sh ios/scripts/prepare-offline-speech.sh   # sherpa-onnx + onnxruntime（X-ASR 用）
sh ios/scripts/prepare-litert.sh       # 下载 pinned v0.18.1 CLiteRTLM（含 sha256 校验）
sh ios/scripts/prepare-vosk.sh         # libvosk v0.3.50 重打包为 VoskC.xcframework
sh ios/scripts/prepare-gguf-test.sh <QA-模拟器-UDID>   # 测试夹具 SmolLM2-135M（sha256 校验，仅测试用）
```

这些脚本都有存在性检查，重复执行安全。CMake 不在 PATH 时可用 `CMAKE=/path/to/cmake` 指定。

### 3.2 构建与测试

```sh
# 逻辑测试（macOS 纯 Swift，142 项，不依赖 iOS SDK）
sh ios/scripts/verify.sh

# 模拟器全量回归（QA 模拟器：iPhone 18 Pro / iOS 27.2，UDID D5596FC0-F4DA-441A-AA5C-293AE579AC68）
xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocal \
  -destination 'platform=iOS Simulator,id=D5596FC0-F4DA-441A-AA5C-293AE579AC68' \
  -parallel-testing-enabled NO CODE_SIGN_IDENTITY=- test

# 模拟器/真机构建（不签名）
xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocal \
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build

# 竞赛版（target / scheme LumaLocalCompetition，共用同一批源码）
xcodebuild -project ios/LumaLocal.xcodeproj -scheme LumaLocalCompetition \
  -destination 'generic/platform=iOS Simulator' ARCHS=arm64 CODE_SIGNING_ALLOWED=NO build
```

`ios/Frameworks/*.xcframework` 只有 arm64 切片，`generic/platform=iOS Simulator` 默认同时构建 x86_64，链接阶段会失败；模拟器构建统一加 `ARCHS=arm64`。

查可用模拟器：`xcrun simctl list devices available`。

### 3.3 可选实测开关（环境变量）

| 变量 | 作用 | 前置条件 |
| --- | --- | --- |
| `TEST_RUNNER_LUMALOCAL_VERIFY_LITERT` | Gemma litertlm 文字/图片测试 | 文件放 QA App 容器 tmp，名 `gemma-4-E2B-it.litertlm` |
| `TEST_RUNNER_LUMALOCAL_VERIFY_VOSK` | 英语 Vosk ZIP 解码 | tmp 下 `vosk-model-small-en-us-0.15.zip` |
| `TEST_RUNNER_LUMALOCAL_VERIFY_LIVE_RESUME` | 真实下载续传最后 1MiB + 校验安装 | — |
| `TEST_RUNNER_LUMALOCAL_RUN_LIVE_DOWNLOADS` | Qwen 整包下载/取消/重下/回复（约 491 MB） | **未安装 Qwen 的干净模拟器** |

已校验的测试文件历史上在 `work/litertlm-ios`、`work/vosk-ios`、`work/resume-0100/gemma`（本机 work 目录，不在仓库内；新机器需按上述开关重新获取）。

## 4. 签名与打包

- 当前交付物为**未签名 IPA**（无签名身份时）：Release 构建 → 从 `Build/Products/Release-iphoneos/` 取 `.app` 打包 Payload。历史交付流程见 `ios/ANDROID-PARITY-HANDOFF.md` 第 10 条与 `work/ipa-finish/`。
- **未验证**：真机签名安装步骤（当前 Mac 钥匙串无代码签名身份）。建议真机验证时先用免费个人签名（7 天有效）。
- XcodeGen：改工程设置时编辑 `ios/project.yml` 后用 XcodeGen 重新生成；新增源文件走 `ios/scripts/add_sources.py`。

## 5. 常见编译失败与解决办法

| 现象 | 原因 | 解决 |
| --- | --- | --- |
| `git push` 报 "git-lfs was not found on your path" | pre-push 钩子要求 git-lfs | `export PATH="$HOME/.local/bin:$PATH"`（本机已装 v3.8.1） |
| LFS 文件是文本指针 | clone 后未拉取 | `git lfs pull` 后按第 1 节校验 |
| SwiftPM 报 `sandbox_apply: Operation not permitted` | 工具链沙箱问题，非代码缺陷 | 历史上用 `--disable-sandbox`/`OTHER_SWIFT_FLAGS='-disable-sandbox'` 绕过；新 Xcode 27.2 环境实测构建已不再出现 |
| 宏展开错误风暴（@Observable/@State） | 与上一条同源 | 同上；先确认 Xcode 版本与环境，勿改产品代码 |
| 模拟器测试找不到屏幕外按钮 | 长角色菜单裁切 | 用例内先滚动菜单到可见区域（已修复先例） |

更多已知问题与失败经验见 [KNOWN_ISSUES.md](KNOWN_ISSUES.md)。

## 6. 从全新 Mac 恢复开发环境（完整步骤）

1. 安装 Xcode（**必须**从 Mac App Store 或 Apple Developer 官网，禁止第三方 DMG/网盘镜像），并在 Xcode → Settings → Components 装 iOS Simulator Runtime。
2. 安装 JDK 21、Gradle 8.14.3、Android SDK（API 36）、CMake（任选 brew 或官网包）。
3. 安装 Git LFS（brew `git-lfs` 或 GitHub Releases 二进制；无 brew 时可下载 darwin-arm64 包解压到 `~/.local/bin` 并加入 PATH）。
4. 按第 1 节克隆并 `git lfs pull`，校验 LFS 展开。
5. Android：按第 2 节配置 `local.properties` 后构建。
6. iOS：按 3.1 准备框架 → 3.2 构建测试。**此恢复路径在当前 Mac 依赖框架已就位时验证过；全新 Mac 从零执行 prepare-*.sh 的完整链路未逐一验证过**（脚本有 sha256 校验与幂等设计，理论上可复现）。
7. 测试模型权重（Qwen/Gemma 完整包）不入库，按 3.3 开关在测试中重新下载。
