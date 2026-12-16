package com.luma.local.inference

import com.luma.local.domain.SamplerSettings

enum class BackendKind {
    CPU,
    GPU,
}

/** 模型运行状态，用于驱动 UI 顶部状态胶囊与管理页。 */
sealed interface ModelRuntimeState {
    data object NoModel : ModelRuntimeState

    data class Loading(
        val modelName: String,
        val backend: BackendKind?,
        val detail: String,
        /** Unique backend-load attempt; prevents stale watchdogs from overwriting newer state. */
        val attemptId: Long = 0L,
    ) : ModelRuntimeState

    data class Ready(
        val modelId: Long,
        val modelName: String,
        val backend: BackendKind,
        val maxContextTokens: Int,
        val isDynamicContext: Boolean,
        val fallbackFromGpu: Boolean,
        val loadMillis: Long,
        val contextTokens: Int,
        val engineName: String = "LiteRT-LM",
    ) : ModelRuntimeState

    data class Error(
        val modelName: String,
        val message: String,
    ) : ModelRuntimeState
}

/** 重建原生会话时使用的一条历史消息。 */
data class SeedMessage(
    val fromUser: Boolean,
    val text: String,
)

data class ConversationSeed(
    val conversationId: Long,
    val messages: List<SeedMessage>,
    val systemPrompt: String,
    val sampler: SamplerSettings,
    /** LiteRT-LM 的 Thinking 开关；不支持该能力的引擎会忽略此值。 */
    val enableThinking: Boolean = false,
)
