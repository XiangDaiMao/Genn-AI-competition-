package com.luma.local.data.repo

import com.luma.local.data.db.RoleDao
import com.luma.local.data.db.RoleEntity
import com.luma.local.domain.Role
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * 角色档案仓库。角色只保存在本机 Room 数据库，导入/导出使用 JSON 文本。
 */
class RoleRepository(
    private val roleDao: RoleDao,
) {

    fun observeRoles(): Flow<List<Role>> = roleDao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun getAll(): List<Role> = roleDao.getAll().map { it.toDomain() }

    suspend fun get(id: Long): Role? = roleDao.getById(id)?.toDomain()

    private val writes = Mutex()

    suspend fun save(role: Role): Long = writes.withLock { saveUnlocked(role) }

    /** Save draft fields while preserving the most recently persisted model binding. */
    suspend fun saveDetails(role: Role): Long = writes.withLock {
        val stored = roleDao.getById(role.id)
        saveUnlocked(if (stored == null) role else role.copy(
            defaultModelId = stored.defaultModelId,
            modelSource = stored.modelSource,
            cloudProviderId = stored.cloudProviderId,
            cloudModel = stored.cloudModel,
        ))
    }

    /** Persist only the binding; unsaved role text must remain a draft. */
    suspend fun saveModelBinding(
        roleId: Long,
        modelSource: String,
        defaultModelId: Long,
        cloudProviderId: String,
        cloudModel: String,
    ) = writes.withLock {
        val stored = checkNotNull(roleDao.getById(roleId)) { "Role no longer exists" }
        roleDao.update(stored.copy(
            modelSource = modelSource,
            defaultModelId = defaultModelId,
            cloudProviderId = cloudProviderId,
            cloudModel = cloudModel,
            updatedAt = System.currentTimeMillis(),
        ))
    }

    private suspend fun saveUnlocked(role: Role): Long {
        val now = System.currentTimeMillis()
        val normalized = role.copy(
            name = role.name.trim().ifBlank { com.luma.local.util.AppLanguage.tr("未命名角色", "Untitled role") }.take(48),
            updatedAt = now,
        )
        return if (normalized.id > 0L) {
            roleDao.update(
                normalized.toEntity(createdAt = if (normalized.createdAt > 0L) normalized.createdAt else now),
            )
            normalized.id
        } else {
            roleDao.insert(normalized.toEntity(createdAt = now))
        }
    }

    /** 复制角色配置（不含聊天记录）。 */
    suspend fun duplicate(id: Long): Long {
        val source = roleDao.getById(id) ?: return -1L
        val now = System.currentTimeMillis()
        return roleDao.insert(
            source.copy(
                id = 0L,
                name = com.luma.local.util.AppLanguage.tr("${source.name} 副本", "${source.name} Copy").take(48),
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    /**
     * 删除角色。会话保留原 `roleId` 与全部聊天记录，由 UI 通过「角色不存在」识别为
     * 已删除角色并进入只读状态；不再把会话悄悄改成普通对话，避免用另一个身份继续生成。
     * 之后若重新导入同 id 角色，会话会自动恢复为可发送状态。
     */
    suspend fun delete(id: Long) {
        roleDao.deleteById(id)
    }

    suspend fun exportJson(ids: Collection<Long>): String {
        val source = roleDao.getAll().filter { ids.isEmpty() || it.id in ids }
        val array = JSONArray()
        source.forEach { array.put(it.toJson()) }
        return JSONObject()
            .put("schema", SCHEMA)
            .put("version", 1)
            .put("roles", array)
            .toString(2)
    }

    /** 导入角色，返回成功导入的数量。 */
    suspend fun importJson(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        val list = runCatching {
            if (trimmed.startsWith("[")) {
                val array = JSONArray(trimmed)
                (0 until array.length()).map { array.getJSONObject(it) }
            } else {
                val root = JSONObject(trimmed)
                val array = root.optJSONArray("roles")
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
            val name = json.optString("name").trim()
            if (name.isEmpty()) return@forEach
            roleDao.insert(
                RoleEntity(
                    name = name.take(48),
                    avatarUri = json.optString("avatarUri"),
                    bio = json.optString("bio"),
                    background = json.optString("background"),
                    personality = json.optString("personality"),
                    languageStyle = json.optString("languageStyle"),
                    relationships = json.optString("relationships"),
                    worldview = json.optString("worldview"),
                    systemPrompt = json.optString("systemPrompt"),
                    memory = json.optString("memory"),
                    greeting = json.optString("greeting"),
                    defaultModelId = 0L,
                    modelSource = "global",
                    cloudProviderId = "",
                    cloudModel = "",
                    promptPresetId = 0L,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            imported++
        }
        return imported
    }

    private fun RoleEntity.toDomain(): Role = Role(
        id = id,
        name = name,
        avatarUri = avatarUri,
        bio = bio,
        background = background,
        personality = personality,
        languageStyle = languageStyle,
        relationships = relationships,
        worldview = worldview,
        systemPrompt = systemPrompt,
        memory = memory,
        greeting = greeting,
        defaultModelId = defaultModelId,
        modelSource = modelSource,
        cloudProviderId = cloudProviderId,
        cloudModel = cloudModel,
        promptPresetId = promptPresetId,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun Role.toEntity(createdAt: Long): RoleEntity = RoleEntity(
        id = id,
        name = name,
        avatarUri = avatarUri,
        bio = bio,
        background = background,
        personality = personality,
        languageStyle = languageStyle,
        relationships = relationships,
        worldview = worldview,
        systemPrompt = systemPrompt,
        memory = memory,
        greeting = greeting,
        defaultModelId = defaultModelId,
        modelSource = modelSource,
        cloudProviderId = cloudProviderId,
        cloudModel = cloudModel,
        promptPresetId = promptPresetId,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun RoleEntity.toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("avatarUri", avatarUri)
        .put("bio", bio)
        .put("background", background)
        .put("personality", personality)
        .put("languageStyle", languageStyle)
        .put("relationships", relationships)
        .put("worldview", worldview)
        .put("systemPrompt", systemPrompt)
        .put("memory", memory)
        .put("greeting", greeting)

    private companion object {
        const val SCHEMA = "luma.roles"
    }
}
