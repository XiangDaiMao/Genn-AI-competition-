package com.luma.local.domain

import com.luma.local.util.AppLanguage

// 套餐端点识别正则：编译一次复用（appUsageIssue 可能被 UI 多次读取）。
private val SLASH_RUN = Regex("/+")
private val PLAN_PATH = Regex("(^|/)api/(plan|coding)(/|$)")

/** Provider presets for Chat Completions and native Anthropic Messages. */
enum class CloudProviderKind(
    val id: String,
    private val displayNameZh: String,
    private val displayNameEn: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    private val hintZh: String = "",
    private val hintEn: String = "",
    val quickModels: List<String> = listOf(defaultModel).filter { it.isNotBlank() },
    val appUsageAllowed: Boolean = true,
) {
    OPENAI(
        "openai", "OpenAI", "OpenAI",
        "https://api.openai.com/v1", "gpt-6-luna",
        quickModels = listOf("gpt-6-luna"),
    ),
    ANTHROPIC(
        "anthropic", "Anthropic (Claude)", "Anthropic (Claude)",
        "https://api.anthropic.com/v1", "claude-haiku-5-5",
        hintZh = "使用原生 Messages 协议（anthropic-version 2026-10-21），不发送采样参数。",
        hintEn = "Uses native Messages with anthropic-version 2026-10-21; sampling controls are not sent.",
        quickModels = listOf("claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"),
    ),
    DEEPSEEK(
        "deepseek", "DeepSeek", "DeepSeek",
        "https://api.deepseek.com/v1", "deepseek-flash",
        quickModels = listOf("deepseek-flash", "deepseek-v4-pro"),
    ),
    // 国产模型预设：默认模型 ID 与 Base URL 依据各厂商官方文档核对（2026-11-26，详见 ChineseModelCatalog）。
    ZHIPU(
        "zhipu", "智谱 GLM", "Zhipu GLM",
        "https://open.bigmodel.cn/api/paas/v4", "glm-5.3",
        hintZh = "glm-4-flash 等旧型号已不在官方模型列表；GLM-5.4 标准 API 尚未开放，请从下方模型中选择。",
        hintEn = "Legacy IDs such as glm-4-flash are no longer listed officially; the GLM-5.4 standard API is not open yet. Pick from the models below.",
        quickModels = listOf("glm-5.3", "glm-5.3-flash", "glm-5.2"),
    ),
    MOONSHOT(
        "moonshot", "Kimi (月之暗面)", "Kimi (Moonshot)",
        "https://api.moonshot.cn/v1", "kimi-k3",
        hintZh = "moonshot-v1 系列为旧型号，请从下方模型中选择。",
        hintEn = "moonshot-v1 IDs are legacy. Pick from the models below.",
        quickModels = listOf("kimi-k3", "kimi-k2.6", "kimi-k2.7-code-highspeed"),
    ),
    QWEN(
        "qwen", "通义千问", "Qwen (DashScope)",
        "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus",
        hintZh = "百炼 OpenAI 兼容接口；思考模式需在请求体中开启 enable_thinking。",
        hintEn = "Bailian OpenAI-compatible endpoint; thinking mode is enabled with the enable_thinking request flag.",
        quickModels = listOf("qwen4-max", "qwen3.8-max", "qwen3.7-plus", "qwen-plus", "qwen3.8-flash", "qwen-flash"),
    ),
    HUNYUAN(
        "hunyuan", "腾讯混元", "Tencent Hunyuan",
        "https://api.hunyuan.cloud.tencent.com/v1", "hunyuan-a13b",
        hintZh = "混元 OpenAI 兼容接口；鉴权方式以腾讯云文档为准。",
        hintEn = "Hunyuan OpenAI-compatible endpoint; see Tencent Cloud docs for authentication.",
        quickModels = listOf("hunyuan-a13b", "hunyuan-turbo"),
    ),
    MINIMAX(
        "minimax", "MiniMax", "MiniMax",
        "https://api.minimax.cn/v1", "MiniMax-M3",
        hintZh = "MiniMax OpenAI 兼容接口；模型 ID 区分大小写，请从下方模型中选择。",
        hintEn = "MiniMax OpenAI-compatible endpoint; model IDs are case-sensitive. Pick from the models below.",
        quickModels = listOf("MiniMax-M3", "MiniMax-M2.7", "MiniMax-M2.7-highspeed", "MiniMax-M2.5"),
    ),
    DOUBAO(
        "doubao", "豆包 (火山方舟)", "Doubao (Volcengine Ark)",
        "https://ark.cn-beijing.volces.com/api/v3", "doubao-seed-2-1-pro-260915",
        hintZh = "仅适用于普通方舟 API。请选择下方模型，也支持填写 ep- 接入点；请勿在此填入订阅套餐密钥。",
        hintEn = "Ordinary Ark API only. Choose the verified API model below; optional ep- endpoints remain supported. Never use a subscription-plan key here.",
        quickModels = listOf("doubao-seed-2-1-pro-260915"),
    ),
    ARK_AGENT_PLAN(
        "ark_agent_plan", "火山方舟 Agent Plan", "Ark Agent Plan",
        "https://ark.cn-beijing.volces.com/api/plan/v3", "doubao-seed-2.1-pro",
        hintZh = "兼容配置不代表套餐授权，请仅在服务商允许的工具和用途下使用。",
        hintEn = "Compatible configuration does not grant plan authorization. Use only the tools and purposes permitted by your provider.",
        quickModels = listOf("doubao-seed-2.1-pro", "doubao-seed-2.1-lite", "doubao-seed-2.0-mini",
            "doubao-seed-evolving", "deepseek-v4.1-flash", "deepseek-v4-pro", "glm-5.3", "kimi-k3.1-pro", "ark-code-latest"),
        appUsageAllowed = true,
    ),
    ARK_CODING_PLAN(
        "ark_coding_plan", "火山方舟 Coding Plan", "Ark Coding Plan",
        "https://ark.cn-beijing.volces.com/api/coding/v3", "ark-code-latest",
        hintZh = "兼容配置不代表套餐授权，请仅在服务商允许的工具和用途下使用。",
        hintEn = "Compatible configuration does not grant plan authorization. Use only the tools and purposes permitted by your provider.",
        quickModels = listOf("doubao-seed-2.1-pro", "doubao-seed-2.1-lite", "doubao-seed-2.0-mini",
            "doubao-seed-evolving", "deepseek-v4.1-flash", "deepseek-v4-pro", "glm-5.3", "kimi-k3.1-pro", "ark-code-latest"),
        appUsageAllowed = true,
    ),
    ERNIE(
        "ernie", "文心一言 (千帆 v2)", "ERNIE (Qianfan v2)",
        "https://qianfan.baidubce.com/v2", "ernie-4.0-8k-latest",
    ),
    SPARK(
        "spark", "讯飞星火", "iFlytek Spark",
        "https://spark-api-open.xf-yun.com/v1", "generalv3.5",
        hintZh = "密钥按「APIKey:APISecret」格式拼接填写。",
        hintEn = "Format the API key as \"APIKey:APISecret\".",
    ),
    CUSTOM(
        "custom", "自定义 OpenAI 兼容", "Custom OpenAI-Compatible",
        "", "",
        hintZh = "填写服务地址（含 /v1）与模型名；本地部署（如 Ollama、llama.cpp server）也可用。",
        hintEn = "Enter base URL (with /v1) and model name. Works with local servers like Ollama or llama.cpp.",
    ),
    ;

    val displayName: String get() = AppLanguage.tr(displayNameZh, displayNameEn)
    val hint: String get() = AppLanguage.tr(hintZh, hintEn)

    companion object {
        fun fromId(id: String?): CloudProviderKind =
            entries.firstOrNull { it.id == id } ?: OPENAI
    }
}

/** 云端模型配置快照，随 [LumaSettings] 一起保存在 DataStore。 */
data class CloudSettings(
    val accessIssue: String? = null,
    val enabled: Boolean = false,
    val provider: CloudProviderKind = CloudProviderKind.OPENAI,
    /** OpenAI 兼容根地址，例如 https://api.deepseek.com/v1 。 */
    val baseUrl: String = "",
    val apiKey: String = "",
    /** 模型名或接入点 ID。 */
    val model: String = "",
) {
    /** 有效地址：用户没填则回落到厂商默认值。 */
    val effectiveBaseUrl: String
        get() = baseUrl.ifBlank { provider.defaultBaseUrl }

    /** 有效模型名：用户没填则回落到厂商默认值。 */
    val effectiveModel: String
        get() = model.ifBlank { provider.defaultModel }

    /** Known QA echo endpoint, never a conversational model. */
    val isTestService: Boolean
        get() = runCatching {
            val u=java.net.URI(effectiveBaseUrl)
            u.host in setOf("10.0.2.2","127.0.0.1","localhost") && u.port==8099 && effectiveModel.startsWith("mock-")
        }.getOrDefault(false)

    /** Usage advisory only; compatibility does not grant provider authorization. */
    val appUsageIssue: String?
        get() {
            if (provider == CloudProviderKind.ARK_AGENT_PLAN || provider == CloudProviderKind.ARK_CODING_PLAN) return provider.hint
            val isPlanEndpoint = runCatching {
                val uri = java.net.URI(effectiveBaseUrl.trim())
                val host = uri.host.orEmpty().lowercase(java.util.Locale.ROOT).trimEnd('.')
                val officialArk = (host.startsWith("ark.") && host.endsWith(".volces.com")) || host == "ark.volcengine.com"
                val collapsedPath = uri.path.orEmpty().replace(SLASH_RUN, "/")
                val path = java.net.URI(null, null, collapsedPath, null).normalize().path.orEmpty()
                    .lowercase(java.util.Locale.ROOT)
                officialArk && PLAN_PATH.containsMatchIn(path)
            }.getOrDefault(false)
            return if (isPlanEndpoint) {
                AppLanguage.tr(
                    "兼容配置不代表套餐授权，请按服务商允许的工具与用途使用；套餐与普通 API 的密钥、地址分别保存。",
                    "Compatible configuration does not grant plan authorization. Plan and ordinary API keys/URLs are saved separately.",
                )
            } else null
        }

    val configurationIssue: String?
        get() {
            accessIssue?.let { return it }
            // Subscription usage guidance is advisory, not a protocol validation failure.
            val validUrl = runCatching {
                val uri = java.net.URI(effectiveBaseUrl.trim())
                uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() &&
                    uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
            }.getOrDefault(false)
            // Transport guardrail: public hosts must be HTTPS; private LAN HTTP remains usable.
            val transportIssue = if (validUrl) CloudTransportPolicy.issue(effectiveBaseUrl) else null
            return when {
                !validUrl -> AppLanguage.tr("请填写有效的 http / https 服务地址", "Enter a valid http / https base URL")
                transportIssue != null -> transportIssue
                effectiveModel.isBlank() -> AppLanguage.tr("请填写模型名或接入点", "Enter a model name or endpoint")
                provider != CloudProviderKind.CUSTOM && apiKey.isBlank() -> AppLanguage.tr("请填写该服务商的 API 密钥", "Enter the API key for this provider")
                else -> null
            }
        }
    val supportsThinkingSwitch: Boolean
        get() = when (provider) {
            CloudProviderKind.DEEPSEEK -> effectiveModel in setOf("deepseek-flash", "deepseek-v4-pro")
            CloudProviderKind.DOUBAO -> effectiveModel.startsWith("doubao-seed")
            CloudProviderKind.ARK_AGENT_PLAN, CloudProviderKind.ARK_CODING_PLAN ->
                effectiveModel.startsWith("doubao-seed") || effectiveModel.startsWith("deepseek-")
            else -> false
        }
    val isConfigured: Boolean get() = configurationIssue==null
    val statusLabel: String
        get() = when {
            !enabled -> AppLanguage.tr("云端未启用", "Cloud disabled")
            isTestService -> AppLanguage.tr("测试服务 · 非真实云端模型", "Test stub · not a real cloud model")
            !isConfigured -> AppLanguage.tr("云端待配置", "Cloud setup needed")
            else -> AppLanguage.tr("云端 · $effectiveModel", "Cloud · $effectiveModel")
        }
}
