package com.luma.local.inference

import com.luma.local.data.db.ModelEntity

/**
 * 应用支持的本地模型文件格式。
 *
 * .litertlm 走 LiteRT-LM 引擎（Google 官方 Android 运行时）；
 * .gguf 走 llama.cpp 引擎（Ollama / LM Studio / Hugging Face 通用格式）。
 */
enum class ModelFormat(
    val extension: String,
    val engineName: String,
) {
    LITERTLM(".litertlm", "LiteRT-LM"),
    GGUF(".gguf", "llama.cpp"),
    ;

    companion object {
        /** 导入时允许选择的扩展名（含 MIME 兜底）。 */
        val supportedExtensions: List<String> = entries.map { it.extension }

        fun of(fileName: String): ModelFormat? {
            val lower = fileName.lowercase()
            return entries.firstOrNull { lower.endsWith(it.extension) }
        }

        fun labelOf(fileName: String): String =
            of(fileName)?.extension ?: com.luma.local.util.AppLanguage.tr("未知格式", "Unknown format")
    }
}

/** 模型的运行格式，按文件名后缀推断，避免数据库迁移。 */
val ModelEntity.format: ModelFormat?
    get() = ModelFormat.of(fileName)
