package com.luma.local.inference

import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.ModelType
import com.google.ai.edge.litertlm.Modality

/** 模型能力信息，由对应格式的元数据解析得到。 */
data class ModelInsight(
    val maxContextTokens: Int,
    val isDynamicContext: Boolean,
    val supportsGpu: Boolean,
    val supportsCpu: Boolean,
    val supportsVision: Boolean,
    val supportsAudio: Boolean,
    val minRuntimeVersion: String?,
    val format: ModelFormat = ModelFormat.LITERTLM,
    val architecture: String? = null,
    val quantization: String? = null,
)

/**
 * 使用 LiteRT-LM 官方的 ModelInfo API 在加载引擎之前校验模型文件。
 * 这样可以在不占用大量内存的情况下确认格式是否兼容、上下文上限是多少。
 */
object ModelInspector {

    /** 按文件扩展名选择校验方式：.gguf 走自研 GGUF 解析，其它走官方 LiteRT-LM 元数据。 */
    fun inspect(absolutePath: String): ModelInsight {
        val file = java.io.File(absolutePath)
        val format = ModelFormat.of(file.name)
            ?: throw IllegalArgumentException(
                com.luma.local.util.AppLanguage.tr(
                    "不支持的文件格式，请选择 .litertlm 或 .gguf 模型文件",
                    "Unsupported file format. Please choose a .litertlm or .gguf model file.",
                ),
            )
        return when (format) {
            ModelFormat.GGUF -> inspectGguf(file)
            ModelFormat.LITERTLM -> inspectLiteRt(absolutePath)
        }
    }

    fun inspectGguf(file: java.io.File): ModelInsight {
        val info = com.luma.local.inference.GgufInspector.inspect(file)
        val declared = info.contextLength
        return ModelInsight(
            maxContextTokens = if (declared > 0) declared else 4_096,
            isDynamicContext = true,
            supportsGpu = false,
            supportsCpu = true,
            supportsVision = false,
            supportsAudio = false,
            minRuntimeVersion = null,
            format = ModelFormat.GGUF,
            architecture = info.architecture,
            quantization = info.quantization,
        )
    }

    fun inspectLiteRt(absolutePath: String): ModelInsight {
        ModelInfo.from(absolutePath).use { info ->
            check(info.modelType == ModelType.LLM) {
                com.luma.local.util.AppLanguage.tr(
                    "该文件不是可对话的语言模型（类型：${info.modelType}）",
                    "This file is not a chat language model (type: ${info.modelType})",
                )
            }
            val llm = info as ModelInfo.Llm
            val textBackends = info.supportedBackends(Modality.TEXT)
            val modalities = info.inputModalities()
            return ModelInsight(
                maxContextTokens = info.maxContextTokens().coerceAtLeast(0),
                isDynamicContext = llm.isDynamicContext(),
                supportsGpu = textBackends.contains(BackendType.GPU),
                supportsCpu = textBackends.isEmpty() || textBackends.contains(BackendType.CPU),
                supportsVision = modalities.vision,
                supportsAudio = modalities.audio,
                minRuntimeVersion = info.minRuntimeVersion(),
            )
        }
    }
}
