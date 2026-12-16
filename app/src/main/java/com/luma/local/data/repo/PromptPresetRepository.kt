package com.luma.local.data.repo

import com.luma.local.data.db.PromptPresetDao
import com.luma.local.data.db.PromptPresetEntity
import com.luma.local.domain.BuiltinPresets
import com.luma.local.domain.PromptPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/**
 * 提示词预设仓库：内置预设可在「恢复默认」时重建内容，自定义预设允许任意增删改。
 */
class PromptPresetRepository(private val dao: PromptPresetDao) {

    fun observePresets(): Flow<List<PromptPreset>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun get(id: Long): PromptPreset? =
        if (id <= 0L) null else dao.getById(id)?.toDomain()

    suspend fun save(preset: PromptPreset): Long {
        val now = System.currentTimeMillis()
        val normalized = preset.copy(
            title = preset.title.trim().ifBlank { com.luma.local.util.AppLanguage.tr("未命名预设", "Untitled preset") }.take(48),
            updatedAt = now,
        )
        return if (normalized.id > 0L) {
            dao.update(normalized.toEntity(createdAt = normalized.createdAt.takeIf { it > 0L } ?: now))
            normalized.id
        } else {
            dao.insert(normalized.toEntity(createdAt = now))
        }
    }

    suspend fun delete(id: Long) = dao.deleteById(id)

    /** 写入缺失的内置预设，并把已有内置预设的内容恢复为默认值。 */
    suspend fun ensureDefaults() {
        val now = System.currentTimeMillis()
        val existing = dao.getAll()
        BuiltinPresets.seeds.forEach { seed ->
            val row = existing.firstOrNull { it.isBuiltin && it.title == seed.title }
            if (row == null) {
                dao.insert(
                    PromptPresetEntity(
                        title = seed.title,
                        content = seed.content,
                        isBuiltin = true,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            } else if (row.content != seed.content) {
                dao.update(row.copy(content = seed.content, updatedAt = now))
            }
        }
    }

    suspend fun exportJson(ids: Collection<Long>): String {
        val source = dao.getAll().filter { ids.isEmpty() || it.id in ids }
        val array = JSONArray()
        source.forEach { array.put(it.toJson()) }
        return JSONObject()
            .put("schema", SCHEMA)
            .put("version", 1)
            .put("presets", array)
            .toString(2)
    }

    suspend fun importJson(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        val list = runCatching {
            if (trimmed.startsWith("[")) {
                val array = JSONArray(trimmed)
                (0 until array.length()).map { array.getJSONObject(it) }
            } else {
                val root = JSONObject(trimmed)
                val array = root.optJSONArray("presets")
                if (array != null) {
                    (0 until array.length()).map { array.getJSONObject(it) }
                } else {
                    listOf(root)
                }
            }
        }.getOrElse { return 0 }

        val now = System.currentTimeMillis()
        var imported = 0
        list.forEach { json ->
            val title = json.optString("title").trim()
            val content = json.optString("content")
            if (title.isEmpty() && content.isBlank()) return@forEach
            dao.insert(
                PromptPresetEntity(
                    title = title.ifBlank { com.luma.local.util.AppLanguage.tr("导入的预设", "Imported preset") }.take(48),
                    content = content,
                    isBuiltin = false,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            imported++
        }
        return imported
    }

    private fun PromptPresetEntity.toDomain(): PromptPreset = PromptPreset(
        id = id,
        title = title,
        content = content,
        isBuiltin = isBuiltin,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun PromptPreset.toEntity(createdAt: Long): PromptPresetEntity = PromptPresetEntity(
        id = id,
        title = title,
        content = content,
        isBuiltin = isBuiltin,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun PromptPresetEntity.toJson(): JSONObject = JSONObject()
        .put("title", title)
        .put("content", content)
        .put("isBuiltin", isBuiltin)

    private companion object {
        const val SCHEMA = "luma.prompt_presets"
    }
}
