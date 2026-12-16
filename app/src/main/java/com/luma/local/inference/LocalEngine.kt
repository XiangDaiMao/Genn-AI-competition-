package com.luma.local.inference

import com.luma.local.data.db.ModelEntity
import com.luma.local.domain.LumaSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * 本地推理引擎的统一接口。
 *
 * 目前有两个实现：
 * - [LiteRtLmEngineManager]：.litertlm
 * - [LlamaCppEngineManager]：.gguf
 *
 * 上层（ViewModel）只依赖本接口，具体引擎由 [LocalEngineRouter] 按模型格式选择。
 */
interface LocalEngine {
    val state: StateFlow<ModelRuntimeState>

    suspend fun prepare(model: ModelEntity, settings: LumaSettings): ModelRuntimeState

    suspend fun ensureConversation(seed: ConversationSeed, maxContextTokens: Int)

    suspend fun generate(prompt: String, maxOutputTokens: Int): Flow<String>

    suspend fun stopGeneration()

    suspend fun invalidateConversation()

    suspend fun unload()

    /**
     * 登记某模型在生成阶段（而非加载阶段）的 GPU 失败。
     * 部分设备的 OpenCL 缺失只在首次生成时才暴露，加载阶段探测不到；
     * 登记后后续加载将跳过 GPU 尝试，直接回退 CPU。默认无操作（如 GGUF 引擎）。
     */
    fun noteGpuFailure(modelId: Long) {}
}
