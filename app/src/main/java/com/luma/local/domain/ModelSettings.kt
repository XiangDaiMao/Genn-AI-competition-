package com.luma.local.domain

/**
 * 单个模型专属的推理配置。
 *
 * 每个模型一套，互不覆盖；不存在的记录使用 [defaultsFor] 生成的默认值。
 */
data class ModelSettings(
    val modelId: Long = -1L,
    val temperature: Float = 0.8f,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val maxTokens: Int = 1024,
    val contextTokens: Int = 4096,
    val backend: BackendPreference = BackendPreference.AUTO,
    val enableThinking: Boolean = false,
    val systemPrompt: String = LumaSettings.DEFAULT_SYSTEM_PROMPT,
    val updatedAt: Long = 0L,
) {
    fun sanitized(): ModelSettings = copy(
        temperature = temperature.coerceIn(0f, 2f),
        topP = topP.coerceIn(0.05f, 1f),
        topK = topK.coerceIn(1, 100),
        maxTokens = maxTokens.coerceIn(64, 8192),
        contextTokens = contextTokens.coerceIn(1024, 32768),
        systemPrompt = systemPrompt.ifBlank { LumaSettings.DEFAULT_SYSTEM_PROMPT },
    )

    /** 叠加到全局通用配置上，构成推理引擎实际使用的快照。 */
    fun applyTo(base: LumaSettings): LumaSettings = base.copy(
        temperature = temperature,
        topP = topP,
        topK = topK,
        maxTokens = maxTokens,
        contextTokens = contextTokens,
        backend = backend,
        systemPrompt = systemPrompt,
    )

    companion object {
        fun defaultsFor(modelId: Long, modelName: String): ModelSettings {
            // 按需求示例：E4B 使用更保守的温度，其余模型使用默认值。
            val temperature = if (modelName.contains("e4b", ignoreCase = true)) 0.65f else 0.8f
            return ModelSettings(modelId = modelId, temperature = temperature)
        }
    }
}
