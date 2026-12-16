package com.luma.local.domain

/**
 * 国产模型目录：云端 API 与可本地部署的开放权重分开登记。
 *
 * 纪律：只收录在厂商官方文档 / 官方模型卡上核对过的信息；没核对到的字段一律留空（null），
 * 不凭印象补全。`toolCalling` / `thinking` 为 null 表示官方页面未明确说明，界面按「未确认」展示。
 * 各条目的出处见 [ChineseModelVendor.docs]，核对日期见 [ChineseModelCatalog.VERIFIED_ON]。
 */
data class CloudModelPreset(
    /** 官方 API 模型 ID（直接用于请求体的 model 字段）。 */
    val id: String,
    /** 定位说明（中文）。 */
    val positioning: String,
    /** 上下文长度（token），未核实为 null。 */
    val contextWindow: Int? = null,
    /** 最大输出长度（token），未核实为 null。 */
    val maxOutput: Int? = null,
    /** 是否支持原生工具调用（Function Calling），未核实为 null。 */
    val toolCalling: Boolean? = null,
    /** 是否支持思考模式，未核实为 null。 */
    val thinking: Boolean? = null,
)

/** 开放权重模型条目。 */
data class OpenWeightModel(
    val name: String,
    /** 参数规模描述，例如 "0.8B"、"744B-A40B"。 */
    val params: String,
    /** 许可名称（以官方模型卡为准）。 */
    val license: String,
    /** 官方发布的权重量级描述。 */
    val weights: String,
    /** 是否适合在手机端本地部署（按权重量级判断，不表示已在本应用验证）。 */
    val onDevice: Boolean,
    /** 说明：可部署 / 不可部署的原因。 */
    val note: String,
)

data class ChineseModelVendor(
    val name: String,
    /** 对应的云端预设；仅提供开放权重、无公有云 API 适配的厂商为 null。 */
    val provider: CloudProviderKind?,
    /** 官方 OpenAI 兼容 Base URL（含版本段）。 */
    val apiBaseUrl: String,
    /** 协议说明。 */
    val protocol: String,
    /** 鉴权说明。 */
    val auth: String,
    /** 官方文档地址。 */
    val docs: String,
    val cloud: List<CloudModelPreset>,
    val openWeights: List<OpenWeightModel>,
)

object ChineseModelCatalog {

    /** 信息核对日期（北京时间）。 */
    const val VERIFIED_ON = "2026-11-26"

    private val deepseek = ChineseModelVendor(
        name = "DeepSeek",
        provider = CloudProviderKind.DEEPSEEK,
        apiBaseUrl = "https://api.deepseek.com/v1",
        protocol = "OpenAI 兼容（/chat/completions、/beta 格式的 FIM）；另提供 Anthropic 兼容端点 https://api.deepseek.com/anthropic",
        auth = "Authorization: Bearer <API Key>",
        docs = "https://api-docs.deepseek.com",
        cloud = listOf(
            CloudModelPreset("deepseek-flash", "默认模型，指向 DeepSeek-V4.1-Flash", toolCalling = true),
            CloudModelPreset("deepseek-v4-pro", "旗舰模型 DeepSeek-V4-Pro", toolCalling = true),
        ),
        openWeights = listOf(
            OpenWeightModel("DeepSeek-V4-Pro", "1.6T 总参 / 49B 激活（MoE）", "MIT", "FP8 权重（数百 GB 级）", false, "体量远超手机内存，仅适合服务器 / 工作站"),
            OpenWeightModel("DeepSeek-V4-Flash", "284B", "MIT", "FP8 权重（数百 GB 级）", false, "4bit GGUF 约 97–104GB，手机端不可部署"),
        ),
    )

    private val qwen = ChineseModelVendor(
        name = "通义千问 Qwen（阿里云百炼）",
        provider = CloudProviderKind.QWEN,
        apiBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        protocol = "OpenAI 兼容（/compatible-mode/v1）；思考模式通过请求体扩展参数 enable_thinking 开关，推理内容在 reasoning_content 中返回",
        auth = "Authorization: Bearer <百炼 API Key>",
        docs = "https://help.aliyun.com/zh/model-studio/compatibility-of-openai-with-dashscope",
        cloud = listOf(
            CloudModelPreset("qwen4-max", "旗舰模型"),
            CloudModelPreset("qwen3.8-max", "上一代旗舰"),
            CloudModelPreset("qwen3.7-plus", "均衡型"),
            CloudModelPreset("qwen-plus", "长生命周期主流模型"),
            CloudModelPreset("qwen3.8-flash", "轻量快速"),
            CloudModelPreset("qwen-flash", "长生命周期轻量模型"),
        ),
        openWeights = listOf(
            OpenWeightModel("Qwen3.5-0.8B", "0.8B", "Apache 2.0", "Q4_K_M GGUF 约 508MiB", true, "端侧首选；本应用已收录并校验该 GGUF（见本地模型目录）"),
            OpenWeightModel("Qwen3.5-2B", "2B", "Apache 2.0", "BF16 约 4GB（按参数量估算）", true, "官方定位为端侧设备型号；本应用未收录权重，需自行导入"),
            OpenWeightModel("Qwen3.5-4B", "4B", "Apache 2.0", "BF16 约 8GB（按参数量估算）", true, "官方定位为轻量 Agent；INT4 约 3GB，仅建议大内存设备"),
            OpenWeightModel("Qwen3.5-9B", "9B", "Apache 2.0", "BF16 约 18GB（按参数量估算）", false, "INT4 约 6GB，超出多数手机可用内存"),
            OpenWeightModel("Qwen3.8-27B", "27B", "Apache 2.0", "BF16 约 54GB（按参数量估算）", false, "手机端不可部署"),
            OpenWeightModel("Qwen3.8-Flash-Next", "MoE", "Qwen Community License", "—", false, "MoE 大模型，手机端不可部署"),
            OpenWeightModel("Qwen3.8-Max", "MoE", "Qwen Max License", "—", false, "MoE 大模型，手机端不可部署"),
        ),
    )

    private val zhipu = ChineseModelVendor(
        name = "智谱 GLM",
        provider = CloudProviderKind.ZHIPU,
        apiBaseUrl = "https://open.bigmodel.cn/api/paas/v4",
        protocol = "OpenAI 兼容（/api/paas/v4/chat/completions）",
        auth = "Authorization: Bearer <API Key>",
        docs = "https://docs.bigmodel.cn/cn/guide/start/model-overview",
        cloud = listOf(
            CloudModelPreset("glm-5.3", "编程与智能体能力对标一线模型，默认使用", 1_000_000, 128_000),
            CloudModelPreset("glm-5.3-flash", "原生多模态普惠模型", 1_000_000, 128_000),
            CloudModelPreset("glm-5.2", "长程任务稳定执行", 1_000_000, 128_000),
        ),
        openWeights = listOf(
            OpenWeightModel("GLM-5.3", "744B-A40B（MoE）", "MIT（个别型号许可以模型卡为准）", "FP8 权重合计约 755.6GB", false, "官方 FP8 权重 755GB 级，手机端不可部署"),
        ),
    )

    private val kimi = ChineseModelVendor(
        name = "Kimi（月之暗面）",
        provider = CloudProviderKind.MOONSHOT,
        apiBaseUrl = "https://api.moonshot.cn/v1",
        protocol = "OpenAI 兼容（/v1/chat/completions）",
        auth = "Authorization: Bearer <API Key>",
        docs = "https://platform.moonshot.cn/docs",
        cloud = listOf(
            CloudModelPreset("kimi-k3", "旗舰模型，1M 上下文"),
            CloudModelPreset("kimi-k2.6", "上一代主力"),
            CloudModelPreset("kimi-k2.7-code-highspeed", "代码高速版"),
        ),
        openWeights = listOf(
            OpenWeightModel("Kimi K2", "1T（MoE）", "Modified MIT", "—", false, "1T 级 MoE，手机端不可部署"),
            OpenWeightModel("Kimi K2.5", "—（未核实）", "Apache 2.0", "—", false, "体量超出手机内存，手机端不可部署"),
            OpenWeightModel("Kimi-Linear-48B-A3B", "48B-A3B（线性注意力）", "MIT", "—", false, "48B 总参，手机端不可部署"),
        ),
    )

    private val hunyuan = ChineseModelVendor(
        name = "腾讯混元",
        provider = CloudProviderKind.HUNYUAN,
        apiBaseUrl = "https://api.hunyuan.cloud.tencent.com/v1",
        protocol = "OpenAI 兼容（/v1/chat/completions）",
        auth = "Authorization: Bearer <API Key>",
        docs = "https://cloud.tencent.com/document/product/1729",
        cloud = listOf(
            CloudModelPreset("hunyuan-a13b", "MoE 主力模型"),
            CloudModelPreset("hunyuan-turbo", "均衡型"),
        ),
        openWeights = listOf(
            OpenWeightModel(
                "Hunyuan-A13B", "80B 总参 / 13B 激活（MoE）", "Tencent Hunyuan Community License",
                "BF16 权重（按参数量估算为百 GB 级）", false,
                "80B 总参，手机端不可部署；许可禁止在欧盟 / 英国 / 韩国使用，月活超 1 亿需单独授权",
            ),
        ),
    )

    private val minimax = ChineseModelVendor(
        name = "MiniMax",
        provider = CloudProviderKind.MINIMAX,
        apiBaseUrl = "https://api.minimax.cn/v1",
        protocol = "OpenAI 兼容（/v1/chat/completions）",
        auth = "Authorization: Bearer <API Key>",
        docs = "https://platform.minimaxi.com/document",
        cloud = listOf(
            CloudModelPreset("MiniMax-M3", "旗舰模型"),
            CloudModelPreset("MiniMax-M2.7", "上一代旗舰"),
            CloudModelPreset("MiniMax-M2.7-highspeed", "高速版"),
            CloudModelPreset("MiniMax-M2.5", "长生命周期版本"),
        ),
        openWeights = listOf(
            OpenWeightModel("MiniMax-M3", "MoE（参数规模未核实）", "MiniMax Community License", "—", false, "百 B 级 MoE，手机端不可部署"),
            OpenWeightModel("MiniMax-M2 / M2.1 / M2.5", "230B（MoE）", "Modified MIT", "BF16 权重（数百 GB 级）", false, "手机端不可部署"),
            OpenWeightModel("MiniMax-M2.7", "230B（MoE）", "非商用许可", "—", false, "手机端不可部署"),
        ),
    )

    /** 面壁 MiniCPM：仅开放权重（无本应用适配的公有云预设），单列以便与六家云端厂商区分。 */
    private val minicpm = ChineseModelVendor(
        name = "面壁 MiniCPM",
        provider = null,
        apiBaseUrl = "",
        protocol = "无（开放权重，由应用内置推理引擎在本地运行）",
        auth = "无需鉴权",
        docs = "https://modelscope.cn/models/OpenBMB/MiniCPM5-1B-GGUF",
        cloud = emptyList(),
        openWeights = listOf(
            OpenWeightModel("MiniCPM5-1B", "1B", "Apache 2.0", "Q4_K_M GGUF 约 656MiB", true, "端侧 Agent 模型；本应用已收录并校验该 GGUF（见本地模型目录）"),
        ),
    )

    val vendors: List<ChineseModelVendor> = listOf(deepseek, qwen, zhipu, kimi, hunyuan, minimax, minicpm)

    /** 任务书要求的六家云端厂商。 */
    val cloudVendors: List<ChineseModelVendor> get() = vendors.filter { it.provider != null }

    /** 可在手机端本地部署的国产开放权重。 */
    fun onDeviceOpenWeights(): List<Pair<ChineseModelVendor, OpenWeightModel>> =
        vendors.flatMap { v -> v.openWeights.filter { it.onDevice }.map { v to it } }

    /** 某个云端预设下的官方模型列表；非国产预设返回空。 */
    fun presetsFor(provider: CloudProviderKind?): List<CloudModelPreset> =
        cloudVendors.firstOrNull { it.provider == provider }?.cloud ?: emptyList()

    fun vendorOf(provider: CloudProviderKind?): ChineseModelVendor? =
        cloudVendors.firstOrNull { it.provider == provider }
}
