package com.luma.local.domain

import org.json.JSONObject

/**
 * 竞赛版核心能力开关：端云协同路由、隐私策略、智能体、实验指标、本地推理优化。
 *
 * - `enabled = false`（原版默认）时聊天链路完全不经过这些模块，行为与改造前一致；
 * - 竞赛版默认开启，并采用「本地优先」隐私策略：检出敏感信息且本地模型可用时不出网。
 * 任一能力都可以在设置中手动切换，失败回退默认开启。
 */
data class EdgeCloudSettings(
    val enabled: Boolean = Edition.competition,
    val mode: RouteMode = RouteMode.AUTO,
    val privacy: PrivacyPolicy = if (Edition.competition) PrivacyPolicy.LOCAL_FIRST else PrivacyPolicy.REDACT,
    val fallbackEnabled: Boolean = true,
    /** 智能体模式：云端走原生 function calling，可调用计算器 / 时间 / 会话检索等工具。 */
    val agentMode: Boolean = false,
    /** 多智能体协作：专业智能体起草 → 审核 → 修订。 */
    val multiAgent: Boolean = false,
    /** 记录每次生成的指标（首 Token 延迟、速度、内存等），用于实验与 CSV 导出。 */
    val metricsEnabled: Boolean = Edition.competition,
    /** 本地模型闲置卸载：应用退到后台且空闲时释放原生内存。 */
    val idleUnload: Boolean = true,
    /** 模型加载保护：加载前做内存预检，记录未正常结束的加载。 */
    val loadGuard: Boolean = true,
) {
    fun encode(): String = JSONObject()
        .put("enabled", enabled)
        .put("mode", mode.name)
        .put("privacy", privacy.name)
        .put("fallback", fallbackEnabled)
        .put("agent", agentMode)
        .put("crew", multiAgent)
        .put("metrics", metricsEnabled)
        .put("idleUnload", idleUnload)
        .put("loadGuard", loadGuard)
        .toString()

    companion object {
        fun decode(raw: String?): EdgeCloudSettings {
            val defaults = EdgeCloudSettings()
            if (raw.isNullOrBlank()) return defaults
            val json = try {
                JSONObject(raw)
            } catch (_: org.json.JSONException) {
                return defaults
            }
            return EdgeCloudSettings(
                enabled = json.optBoolean("enabled", defaults.enabled),
                mode = enumOr(json, "mode", defaults.mode),
                privacy = enumOr(json, "privacy", defaults.privacy),
                fallbackEnabled = json.optBoolean("fallback", defaults.fallbackEnabled),
                agentMode = json.optBoolean("agent", defaults.agentMode),
                multiAgent = json.optBoolean("crew", defaults.multiAgent),
                metricsEnabled = json.optBoolean("metrics", defaults.metricsEnabled),
                idleUnload = json.optBoolean("idleUnload", defaults.idleUnload),
                loadGuard = json.optBoolean("loadGuard", defaults.loadGuard),
            )
        }
    }
}

/** 读取枚举字段；未知名称回落到默认值（旧版本或被改动的数据不会导致崩溃）。 */
private inline fun <reified T : Enum<T>> enumOr(json: JSONObject, key: String, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == json.optString(key) } ?: fallback
