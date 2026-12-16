# 挑战杯 2027 竞赛版（Android）

**定位**：面向移动终端的隐私保护型端云协同多模型智能体平台。

竞赛版不是另起一个 App，而是同一仓库上的一个产品风味（`competition`）：独立包名、图标与应用名，隐藏恋爱 / 朋友圈 / 虚拟手机等与竞赛无关的入口（底层代码保留），在此之上增加四个能力模块。

| 模块 | 做了什么 | 代码入口 | 文档 |
| --- | --- | --- | --- |
| 基础改造 | 独立应用身份；按 `Edition` 开关隐藏入口；独立系统提示词 | `domain/Edition.kt`、`app/build.gradle.kts`、`app/src/competition/res/` | [架构](architecture.md#1-基础改造) |
| 国产模型适配 | 6 家云端厂商预设；可端侧部署的国产开放权重模型目录 | `domain/CloudLlm.kt`、`domain/ChineseModelCatalog.kt`、`data/download/ModelCatalog.kt` | [模型](models.md) |
| 端云协同 + 隐私保护 | 按隐私 / 网络 / 复杂度 / 偏好决定本地或云端；出云前脱敏；失败回退 | `domain/EdgeCloudRouter.kt`、`domain/PrivacyGuard.kt` | [架构](architecture.md#2-端云协同路由) |
| 智能体系统 | 云端原生工具调用（有界 ReAct）；起草 → 审核 → 修订的多智能体协作 | `agent/`、`inference/CloudChatClient.kt` | [架构](architecture.md#3-智能体系统) |
| 本地推理优化 | 加载前内存预检；加载中断标记；后台闲置卸载 | `inference/LocalLoadGuard.kt`、`ChatViewModel.loadModel` | [架构](architecture.md#4-本地推理优化) |
| 实验系统 | 生成指标（JSONL）、对照实验、统计与 CSV 导出 | `experiment/` | [实验](experiments.md) |

## 构建与安装

```bash
gradle :app:assembleCompetitionDebug          # 竞赛版 APK
gradle :app:assembleStandardDebug             # 原版 APK（应保持原有行为）
gradle :app:testCompetitionDebugUnitTest :app:testStandardDebugUnitTest
```

- 产物：`app/build/outputs/apk/competition/debug/app-competition-debug.apk`
- 包名 `com.luma.local.competition`，应用名「Genn AI 竞赛版」，versionName `0.11.3-challenge-cup`，可与原版共存。
- 原版通过 `BuildConfig.COMPETITION_EDITION=false` 编译，所有竞赛功能默认关闭，入口不显示。

## 当前状态

- 单元测试：竞赛版与原版全部通过（数量与命令见 [交接说明](handoff.md#验证记录)）。
- **未做真机 / 模拟器运行测试**，云端厂商接口未真实调用，端侧国产 GGUF 未实际加载推理。详见 [交接说明 · 边界与未验证项](handoff.md#边界与未验证项)。
- 实验系统已具备采集与导出能力，但**尚无任何实测数据**，报告中不得填写性能数字。

## 目录

- [architecture.md](architecture.md) — 各模块的设计、判定顺序与接入点
- [models.md](models.md) — 云端模型预设、端侧开放权重模型、核验方法与日期
- [experiments.md](experiments.md) — 指标定义、CSV 列、对照实验流程
- [handoff.md](handoff.md) — 提交记录、验证记录、已知边界、下一阶段建议
