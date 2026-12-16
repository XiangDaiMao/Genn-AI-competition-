package com.luma.local.data.repo

import com.luma.local.data.db.ModelSettingsDao
import com.luma.local.data.db.ModelSettingsEntity
import com.luma.local.domain.BackendPreference
import com.luma.local.domain.ModelSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 模型独立配置仓库：按 modelId 读写，缺失时返回该模型的默认配置。
 */
class ModelSettingsRepository(private val dao: ModelSettingsDao) {

    fun observe(modelId: Long, modelName: String): Flow<ModelSettings> =
        dao.observe(modelId).map { entity ->
            entity?.toDomain() ?: ModelSettings.defaultsFor(modelId, modelName)
        }

    suspend fun get(modelId: Long, modelName: String = ""): ModelSettings =
        dao.get(modelId)?.toDomain() ?: ModelSettings.defaultsFor(modelId, modelName)

    suspend fun save(settings: ModelSettings) {
        val sanitized = settings.sanitized()
        dao.upsert(
            ModelSettingsEntity(
                modelId = sanitized.modelId,
                temperature = sanitized.temperature,
                topP = sanitized.topP,
                topK = sanitized.topK,
                maxTokens = sanitized.maxTokens,
                contextTokens = sanitized.contextTokens,
                backend = sanitized.backend.name,
                enableThinking = sanitized.enableThinking,
                systemPrompt = sanitized.systemPrompt,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun reset(modelId: Long, modelName: String): ModelSettings {
        val defaults = ModelSettings.defaultsFor(modelId, modelName)
        save(defaults)
        return defaults
    }

    suspend fun deleteFor(modelId: Long) = dao.deleteById(modelId)

    suspend fun deleteAll() = dao.deleteAll()

    private fun ModelSettingsEntity.toDomain(): ModelSettings = ModelSettings(
        modelId = modelId,
        temperature = temperature,
        topP = topP,
        topK = topK,
        maxTokens = maxTokens,
        contextTokens = contextTokens,
        backend = runCatching { BackendPreference.valueOf(backend) }
            .getOrElse { BackendPreference.AUTO },
        enableThinking = enableThinking,
        systemPrompt = systemPrompt,
        updatedAt = updatedAt,
    )
}
