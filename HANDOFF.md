# LumaLocal 交接与当前进度

2026-11-08 · 交给 Mac 上的新会话

## 从这里继续

你接手的是 Android 应用 **LumaLocal**。先解压配套源码 ZIP，打开里面的 LumaLocal 工程。当前基线是 **v0.11.3 / versionCode 30**，包名 **com.luma.local**。优先完成末尾的「在线下载页」改版。Windows 模拟器已经安装 0.11.3，下一项只有需求和参考图，源码还没有为它改动。

| 文件 | 内容 |
| --- | --- |
| LumaLocal-0.11.3-Mac-source.zip | 当前源码、单元和 Android 测试、llama.cpp 与两种 ABI 的 JNI 库、内置普通话模型和 Sherpa-ONNX AAR |
| LumaLocal-0.11.3-optimized.apk | 已验收的 Android 安装包，优化构建并用本机开发签名签名 |
| reference/download-header-target.jpg | 用户最新指定的 iOS 顶栏参考 |
| reference/download-header-v0.11.3.png | 目前被用户要求重做的在线下载页实拍 |

Windows 工程在 D:\新建文件夹 (5)\LumaLocal，成品在 D:\新建文件夹 (5)\成品。两个路径只用于旧电脑溯源。Mac 上以解压后的工程为准。

## 已完成的功能

- **聊天与角色**。本地和云端双模式聊天、角色人设和预设、多会话、消息历史、图片附件与预览、停止和重新生成。深度思考内容与最终回复分开处理。图像附件可保存和查看，本地模型是否能理解图片仍要按具体模型和输入链路验证。
- **本地模型**。GGUF 走 llama.cpp JNI，LiteRT-LM 模型走对应 Android 运行时。提供本地文件导入、在线目录、下载源切换、下载校验、暂停和恢复。模型管理、在线下载和 API 接入有独立入口。聊天模型权重由用户选取或下载。
- **云端聊天**。多配置、保存、连通测试、流式输出和云端/本地选择。PRO 用于多 API 配置权益，当前采用本机测试开通机制。真实服务商的覆盖程度取决于配置和密钥，别把协议或模拟测试当成全厂商实测。
- **身份与社交**。「我的」可浏览角色、切换自己的对话身份，聊天与朋友圈按身份隔离；模型与 API 配置共用。朋友圈有发布、图片、点赞、评论和独立 AI 生成页；世界观、悄悄话、占卜也有各自界面。悄悄话入口在聊天加号菜单里。
- **离线通话**。普通话 X-ASR Zipformer INT8 已随 APK 内置，通过 Sherpa-ONNX 做端上流式转写。中文无需单独下载。英语可选 Vosk 模型下载或 ZIP 导入。角色回复走所选本地聊天模型，播报使用系统离线 TTS。断网模拟器用普通话 PCM 验证过转写，真机的麦克风、角色回复与播报闭环待验。
- **数据**。Room 当前数据库 v10；DataStore 管理应用设置。提供应用内数据导入导出。保留现有身份、聊天和朋友圈的迁移路径，换机时按需使用应用内导出。
- **全应用材质**。0.11.3 把同一套玻璃渲染接到了共享页面壳、卡片、输入框、弹窗、菜单和底部弹层。首页 Dock 的轨道和选中胶囊分别采样正文，保留按住鼓起、拖尾、双向拖动和释放吸附。Android 13+ 使用 AGSL 真折射，较早系统使用兼容材质。下载页视觉仍需按新参考重做。

## 验收和待验

- v0.11.3 的优化 APK 已构建，Windows 模拟器 emulator-5556 覆盖安装和启动成功。最新 APK 为 321,970,952 字节。
- 64 项 JVM 单元测试通过。41 项 Android 模拟器回归通过，覆盖 Dock 动态、真实背景取样、色散、浅深弹窗对比度、首页导航和聊天入口。
- v0.11.2 的内置普通话模型曾在模拟器断网转写出「你好，今天我们一起去公园散步」，语音专项 2 项通过。0.11.3 沿用同一语音资产。
- 仍待实机验证的事项包括滑动帧率与功耗、低版本材质表现、完整通话链路，以及按所用服务商逐个验收真实 API。
- 历史的 0.4.x 交接只作回溯。此包里的 0.11.3 源码是开发基线。

## Mac 上构建

推荐在 Mac 用简短的 ASCII 路径解压，例如 ~/Projects/LumaLocal。所用 Gradle 为 **8.14.3**，JDK 为 **21**，工程用 **AGP 8.13.2、Kotlin 2.3.21、KSP 2.3.12**。Android SDK 需要 API 36。minSdk 26、targetSdk 36。工程当前没有 Gradle Wrapper。Mac 上用 Android Studio 打开工程，或先准备本地 JDK、Gradle 和 SDK 再运行下面的命令。

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export ANDROID_HOME="$HOME/Library/Android/sdk"
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
gradle --version
gradle :app:assembleDebug :app:testDebugUnitTest
gradle :app:assembleOptimized
```

若 SDK 装在其他位置，改 ANDROID_HOME。首次构建需要访问 Google Maven、Maven Central 和 Gradle Plugin Portal。ZIP 中的 gradle.properties 已把 Windows 的 GBK 编码临时配置换成 UTF-8。普通构建直接打包 arm64-v8a 与 x86_64 的预编译 .so。只有修改 JNI 本身才需要单独准备对应 Android NDK 和 CMake。Apple Silicon 模拟器可用 arm64 系统镜像，Intel Mac 可用 x86_64。

```sh
adb devices -l
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.luma.local/.MainActivity
```

优化包在 app/build/outputs/apk/optimized/app-optimized.apk。Mac 的开发签名通常与 Windows 不同，建议先用新的 Mac 模拟器。需要保留原设备应用数据时，先确认签名或按需走应用内备份导入。旧 Windows 模拟器使用的测试身份、PRO 状态、聊天历史、API 配置与设备数据都不在源码 ZIP。

## 先做在线下载页

上一轮把真实页面取样接进去了，但用户认为当前「在线下载」画面仍不像 iOS 液态玻璃。现状截图里的整条胶囊、偏重的圆钮和轮廓色带是需要处理的视觉问题。用户最新一句「抄下这个吧」指的是随包的 reference/download-header-target.jpg。

1. 从 app/src/main/java/com/luma/local/ui/models/ModelsScreen.kt 的 ModelsTopBar 开始。它现在用通用 LumaHeaderBar，标题、返回键和刷新键都被套在一个粗的大胶囊里。把下载页顶栏改成独立的圆形返回键、直接绘制的标题和副标题，以及独立的右侧动作玻璃。右侧沿用下载页已有动作，参考图的编辑和省略号只提供布局参考。
2. 保留 GlassPageContent 里的真实滚动正文，玻璃控件作为后绘制的兄弟节点。给标题区域做柔和的背景过渡，让列表字样从后方隐约透出来，标题始终清楚。返回键与动作胶囊各自取样干净正文，边缘用轻薄亮线和受控的暗线、色散。参考图没有整条连续的硬边，不要简单把所有区域套大胶囊。
3. 优先复用 ui/components/LiquidGlass.kt 的 GPU 捕获、SDF、RGB 分通道采样和预乘 alpha。避免让玻璃取样自己，避免在深色主题丢掉状态栏和文字对比度。卡片可用独立背景层，悬浮件可用滚动正文层。
4. 在浅色与深色实际滚动下载页，检查同一条列表文字经过玻璃边缘时的位置和清晰度变化。验收截图应包含内容穿过顶栏的状态。顺手测返回、刷新、切换下载源、下载确认弹窗，保持已有功能和交互。
5. 这项的视觉改动先限制在下载页，避免为了匹配一张参考图改动全站共用材质。编译、安装和截图通过后再报告完成。

## 关键源码位置

| 领域 | 路径 |
| --- | --- |
| 应用入口与路由 | app/src/main/java/com/luma/local/ui/LumaRoot.kt |
| 下载目录 | app/src/main/java/com/luma/local/data/download/ModelCatalog.kt |
| 共享玻璃与页面结构 | app/src/main/java/com/luma/local/ui/components/LiquidGlass.kt、LiquidDock.kt、LumaScaffold.kt、LumaCard.kt、LumaOverlays.kt |
| 会话与云端协议 | app/src/main/java/com/luma/local/ui/chat/、app/src/main/java/com/luma/local/inference/CloudChatClient.kt |
| 语音识别 | app/src/main/java/com/luma/local/voice/、app/src/main/assets/speech/x-asr-480ms/ |
| 原生推理 | app/src/main/cpp/ 与 app/src/main/jniLibs/ |
| 像素与交互测试 | app/src/androidTest/java/com/luma/local/ui/components/ 与 ui/home/ |

优化 APK SHA-256

```text
5c54b3c2625fc70a1b20cff971e0b474bcbe59541fe4f64b046b457d7dacf20e
```

