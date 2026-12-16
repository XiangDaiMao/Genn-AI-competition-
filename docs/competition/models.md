# 模型适配说明

核验日期：2026-11-26。本文只记录**已经核验过的事实**与核验方式；未核验的内容会明确标注。

## 一、云端厂商预设

`domain/CloudLlm.kt`（`CloudProviderKind`）与 `domain/ChineseModelCatalog.kt`。模型 ID 来自各厂商官方文档页，**没有用真实密钥调用过任何一个接口**。

| 厂商 | Base URL | 默认模型 | 备注 |
| --- | --- | --- | --- |
| 智谱 GLM | `https://open.bigmodel.cn/api/paas/v4` | `glm-5.3` | 官方模型概览写明「GLM-5.4 模型 API 将在完成安全评估后开放」，即标准 API 尚未开放，因此未收录为默认 |
| 通义千问（阿里云百炼） | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-plus` | 快捷列表：`qwen4-max`、`qwen3.8-max`、`qwen3.7-plus`、`qwen-plus`、`qwen3.8-flash`、`qwen-flash`；思考模式开关为 `enable_thinking` |
| Kimi（月之暗面） | `https://api.moonshot.cn/v1` | `kimi-k3` | 另有 `kimi-k2.6`、`kimi-k2.7-code-highspeed` |
| DeepSeek | `https://api.deepseek.com/v1` | `deepseek-flash` | 另有 `deepseek-v4-pro`；`deepseek-chat` / `deepseek-reasoner` 已弃用，不再出现在预设里 |
| 腾讯混元（新增） | `https://api.hunyuan.cloud.tencent.com/v1` | `hunyuan-a13b` | 另有 `hunyuan-turbo` |
| MiniMax（新增） | `https://api.minimax.cn/v1` | `MiniMax-M3` | 另有 M2.7 系列 |

单测 `ChineseModelCatalogTest` 断言：预设地址与模型 ID 与目录一致、旧 ID 不再出现、`glm-5.4` 不出现、旗舰模型不标为可本地部署。

## 二、可端侧部署的国产开放权重模型

六家的旗舰开放权重（GLM-5.3 为 744B-A40B、FP8 约 755.6 GB；DeepSeek V4 系列、Qwen3.8-27B、Kimi K2、Hunyuan-A13B、MiniMax-M2 系列等）体量都在数十到数百 GB，**手机不可部署**。目录里只有下面这些标为可端侧：

| 模型 | 许可 | 是否已收录到下载目录 |
| --- | --- | --- |
| Qwen3.5-0.8B | Apache 2.0 | 是（Q4_K_M GGUF） |
| Qwen3.5-2B / 4B | Apache 2.0 | 否，需自行导入 |
| Qwen3.5-9B | Apache 2.0 | 否；INT4 约 6 GB，超出多数手机可用内存 |
| MiniCPM5-1B（面壁） | Apache 2.0（ModelScope 元数据） | 是（Q4_K_M GGUF） |

### 已收录的两个 GGUF

核验方式：ModelScope 仓库文件接口返回的大小与 SHA256 → 读取 GGUF 文件头的 `general.architecture` → 在预编译的 `libluma_llama.so` 中确认存在同名架构。

| 条目 ID | 文件 | 大小（字节） | SHA256 | 架构 |
| --- | --- | --- | --- | --- |
| `qwen35-0.8b-q4km` | `unsloth/Qwen3.5-0.8B-GGUF` / `Qwen3.5-0.8B-Q4_K_M.gguf` | 532517120 | `bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517` | `qwen35` |
| `minicpm5-1b-q4km` | `OpenBMB/MiniCPM5-1B-GGUF` / `MiniCPM5-1B-Q4_K_M.gguf` | 688065920 | `81b64d05a23b17b34c475f42b3e72fbde62d4b92cc34541f7a8031d0752deafa` | `llama` |

- 两个条目只开放 `modelscope` 源：hf-mirror.com 对这两个文件返回 404，未能核验 Hugging Face 源。
- **未实际加载推理**。核验的是「文件完整性 + 架构名在推理库里存在」，不是「在这台手机上能跑」。

## 三、Gemma 4 E2B（本机测试模型）

本机原先没有现成的 Gemma 权重（Spotlight 与直接查找均未命中，只有 llama.cpp 源码词表和 SmolLM2-135M 测试夹具）。按 `data/download/ModelCatalog.kt` 中条目从 ModelScope 下载：

- 来源：`https://modelscope.cn/models/litert-community/gemma-4-E2B-it-litert-lm/resolve/master/gemma-4-E2B-it.litertlm`
- 本地路径：`/Users/mihowqu/Documents/luma competition/models/gemma-4-E2B-it.litertlm`
- 大小 2588147712 字节；`shasum -a 256` = `181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c`，与目录值及服务端 ETag 一致。
- GPU 版 `gemma-4-E2B-it-gpu.litertlm` 未下载。

## 四、既有问题（未改动，仅记录）

`ModelCatalog` 中 Gemma 4 E2B GPU 条目的记录值（2008432640 字节 / `a53a5900…`）与 ModelScope 当前文件（2232.4 MB / `d3cfec6ae2e027a9`）不一致，属于本次改动之前就存在的漂移。没有改它，因为无法判断哪一侧是对的；建议由模型负责人确认后更新目录。

## 五、官方文档地址

- `https://api-docs.deepseek.com`
- `https://docs.bigmodel.cn/cn/guide/start/model-overview`
- `https://platform.moonshot.cn/docs`
- `https://cloud.tencent.com/document/product/1729`
- `https://platform.minimaxi.com/document`
- `https://help.aliyun.com/zh/model-studio/compatibility-of-openai-with-dashscope`（仅作为目录里的文档链接，内容未逐条核对）
