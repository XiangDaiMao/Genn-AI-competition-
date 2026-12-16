package com.luma.local.data.repo

import com.luma.local.data.db.AppDatabase
import com.luma.local.data.db.MemoryEntryEntity
import com.luma.local.domain.Role
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

/**
 * 独立记忆仓库：按身份隔离，支持全局 / 角色专属 / 世界观作用域，
 * 规则与 iOS `MemoryScope` / `WorldMemoryTransfer` 对齐（不因切换世界观静默拓宽旧记忆范围）。
 */
class MemoryRepository(
    private val db: AppDatabase,
    private val identities: IdentityRepository,
) {
    private val dao = db.companionDao()

    fun observe(identityId: Long): Flow<List<MemoryEntryEntity>> = dao.observeMemories(identityId)

    suspend fun getAll(identityId: Long): List<MemoryEntryEntity> = dao.getMemories(identityId)

    /**
     * 按「当前角色 / 当前世界观」作用域取记忆（SQLite 侧过滤，语义同 [matchingMemories]），
     * 顺序与 [getAll] 一致（updatedAt DESC, id DESC）。调用方若要「最近 N 条」请用 [limit]。
     */
    suspend fun getScopedMemories(
        identityId: Long,
        roleId: Long?,
        worldId: Long?,
        excludeLocalOnly: Boolean,
        limit: Int = -1,
    ): List<MemoryEntryEntity> = dao.getScopedMemories(
        identityId = identityId,
        roleId = roleId?.takeIf { it > 0L } ?: 0L,
        worldId = worldId ?: 0L,
        excludeLocalOnly = if (excludeLocalOnly) 1 else 0,
        limit = limit,
    )

    suspend fun save(
        identityId: Long,
        memoryId: Long = 0L,
        title: String = "",
        content: String,
        roleId: Long? = null,
        worldId: Long? = null,
        source: String = MemoryEntryEntity.SOURCE_MANUAL,
        /** null 表示沿用已有条目的标记（新建条目则为 false）。 */
        localOnly: Boolean? = null,
    ): Long {
        val cleanContent = content.trim()
        require(cleanContent.isNotEmpty()) { com.luma.local.util.AppLanguage.tr("请输入记忆内容。", "Please enter memory content.") }
        require(cleanContent.length <= MAX_CONTENT_LENGTH) {
            com.luma.local.util.AppLanguage.tr("单条记忆最多 $MAX_CONTENT_LENGTH 字。", "Each memory can be up to $MAX_CONTENT_LENGTH characters.")
        }
        val cleanTitle = title.trim().take(MAX_TITLE_LENGTH)
        check(identities.currentId() == identityId) { com.luma.local.util.AppLanguage.tr("当前身份已切换。", "Active identity has changed.") }
        val now = System.currentTimeMillis()
        val normalizedRoleId = roleId?.takeIf { it > 0L }
        val normalizedWorldId = worldId?.takeIf { it > 0L }
        return if (memoryId <= 0L) {
            dao.insertMemory(
                MemoryEntryEntity(
                    identityId = identityId,
                    worldId = normalizedWorldId,
                    roleId = normalizedRoleId,
                    title = cleanTitle,
                    content = cleanContent,
                    source = source,
                    localOnly = localOnly ?: false,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        } else {
            val existing = dao.getMemories(identityId).firstOrNull { it.id == memoryId }
            val createdAt = existing?.createdAt ?: now
            dao.updateMemory(
                MemoryEntryEntity(
                    id = memoryId,
                    identityId = identityId,
                    worldId = normalizedWorldId,
                    roleId = normalizedRoleId,
                    title = cleanTitle,
                    content = cleanContent,
                    source = existing?.source ?: source,
                    localOnly = localOnly ?: existing?.localOnly ?: false,
                    createdAt = createdAt,
                    updatedAt = now,
                ),
            )
            memoryId
        }
    }

    suspend fun delete(identityId: Long, memoryId: Long) {
        check(identities.currentId() == identityId) { com.luma.local.util.AppLanguage.tr("当前身份已切换。", "Active identity has changed.") }
        dao.deleteMemory(memoryId, identityId)
    }

    /** 自动总结记忆写入：同身份 + 作用域下按内容去重，避免重复刷屏（对齐 iOS MemoryPolicy.dedupeKey）。 */
    suspend fun saveAutoIfUnique(
        identityId: Long,
        title: String,
        content: String,
        roleId: Long? = null,
        worldId: Long? = null,
    ): Boolean {
        val cleanContent = content.trim()
        if (cleanContent.isEmpty() || cleanContent.length > MAX_CONTENT_LENGTH) return false
        if (identities.currentId() != identityId) return false
        val normRole = roleId?.takeIf { it > 0L }
        val normWorld = worldId?.takeIf { it > 0L }
        val key = dedupeKey(normRole, normWorld, cleanContent)
        val existing = dao.getMemories(identityId).any { dedupeKey(it.roleId, it.worldId, it.content) == key }
        if (existing) return false
        val now = System.currentTimeMillis()
        dao.insertMemory(
            MemoryEntryEntity(
                identityId = identityId,
                worldId = normWorld,
                roleId = normRole,
                title = title.trim().take(MAX_TITLE_LENGTH),
                content = cleanContent,
                source = MemoryEntryEntity.SOURCE_AUTO,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return true
    }

    /**
     * 对齐 iOS `MemoryScope.matching`：
     * - 仅匹配当前身份；
     * - 若记忆绑定了 roleId，必须匹配当前角色；
     * - 若记忆绑定了 worldId，必须匹配角色当前所属世界观（避免归档世界观的记忆串戏）。
     */
    /**
     * 组装给模型的记忆块。
     *
     * [cloud] 为 true 时剔除标记了 localOnly 的记忆（对齐 iOS：本地专属记忆永不上云）。
     * 过滤在使用前完成，调用方无需再各自处理。
     */
    suspend fun promptFor(identityId: Long, roleId: Long, cloud: Boolean = false): String {
        // 作用域过滤下推到 SQLite，并按注入上限截断：只读真正会用到的那部分记忆。
        val currentWorldId = if (roleId > 0L) dao.getWorldForRole(identityId, roleId)?.id else null
        val entries = dao.getScopedMemories(
            identityId = identityId,
            roleId = if (roleId > 0L) roleId else 0L,
            worldId = currentWorldId ?: 0L,
            excludeLocalOnly = if (cloud) 1 else 0,
            limit = MAX_INJECTED_MEMORIES,
        )
        if (entries.isEmpty()) return ""
        val matched = matchingMemories(entries, roleId.takeIf { it > 0L }, currentWorldId)
        if (matched.isEmpty()) return ""
        val body = matched.take(MAX_INJECTED_MEMORIES).joinToString("\n") { entry ->
            if (entry.title.isNotBlank()) "- ${entry.title}：${entry.content}" else "- ${entry.content}"
        }
        return "\n\n# 记忆\n$body"
    }

    /** 导出当前身份的记忆 JSON（与 iOS `MemoryExport` / `WorldMemoryTransfer` 字段兼容）。 */
    suspend fun exportJson(
        identityId: Long,
        roles: List<Role>,
        worlds: List<StoryWorld>,
    ): String {
        val entries = dao.getMemories(identityId)
        val roleNames = roles.associate { it.id to it.name }
        val worldTitles = worlds.associate { it.setting.id to it.setting.title }
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("title", e.title)
                    put("content", e.content)
                    put("text", e.content)
                    put("source", e.source)
                    put("createdAt", e.createdAt)
                    put("updatedAt", e.updatedAt)
                    e.roleId?.let { rid ->
                        put("roleId", rid)
                        roleNames[rid]?.let { put("roleName", it) }
                    }
                    e.worldId?.let { wid ->
                        put("worldId", wid)
                        worldTitles[wid]?.let { put("worldTitle", it) }
                    }
                },
            )
        }
        return JSONObject().apply {
            put("schemaVersion", 1)
            put("kind", "luma_memories")
            put("exportedAt", System.currentTimeMillis())
            put("memories", arr)
        }.toString(2)
    }

    /** 导入 Android 或 iOS 导出的记忆 JSON（幂等去重，按名称自动关联本机角色与世界观）。 */
    suspend fun importJson(
        identityId: Long,
        rawJson: String,
        roles: List<Role>,
        worlds: List<StoryWorld>,
    ): Int {
        check(identities.currentId() == identityId) { com.luma.local.util.AppLanguage.tr("当前身份已切换。", "Active identity has changed.") }
        val root = JSONObject(rawJson)
        val array = root.optJSONArray("memories") ?: root.optJSONArray("entries") ?: return 0
        val existingKeys = dao.getMemories(identityId).map { dedupeKey(it.roleId, it.worldId, it.content) }.toMutableSet()
        val roleByName = roles.associate { it.name.trim().lowercase() to it.id }
        val roleById = roles.associate { it.id to it.id }
        val worldByTitle = worlds.associate { it.setting.title.trim().lowercase() to it.setting.id }
        val worldById = worlds.associate { it.setting.id to it.setting.id }

        var imported = 0
        val now = System.currentTimeMillis()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val content = (obj.optString("content").ifBlank { obj.optString("text") }).trim()
            if (content.isBlank() || content.length > MAX_CONTENT_LENGTH) continue
            val title = obj.optString("title").trim().take(MAX_TITLE_LENGTH)
            val roleName = obj.optString("roleName").ifBlank { obj.optString("personaName") }.trim().lowercase()
            val rawRoleId = obj.optLong("roleId", -1L).takeIf { it > 0L }
            val resolvedRoleId = roleByName[roleName] ?: rawRoleId?.let { roleById[it] }
            val worldTitle = obj.optString("worldTitle").trim().lowercase()
            val rawWorldId = obj.optLong("worldId", -1L).takeIf { it > 0L }
            val resolvedWorldId = worldByTitle[worldTitle] ?: rawWorldId?.let { worldById[it] }
            val key = dedupeKey(resolvedRoleId, resolvedWorldId, content)
            if (!existingKeys.add(key)) continue
            val source = when (obj.optString("source")) {
                "auto", "autoSummary" -> MemoryEntryEntity.SOURCE_AUTO
                else -> MemoryEntryEntity.SOURCE_MANUAL
            }
            dao.insertMemory(
                MemoryEntryEntity(
                    identityId = identityId,
                    worldId = resolvedWorldId,
                    roleId = resolvedRoleId,
                    title = title,
                    content = content,
                    source = source,
                    createdAt = obj.optLong("createdAt", now).takeIf { it > 0L } ?: now,
                    updatedAt = obj.optLong("updatedAt", now).takeIf { it > 0L } ?: now,
                ),
            )
            imported++
        }
        return imported
    }

    companion object {
        const val MAX_TITLE_LENGTH = 80
        const val MAX_CONTENT_LENGTH = 4000
        private const val MAX_INJECTED_MEMORIES = 24
        private val WHITESPACE = Regex("\\s+")

        internal fun dedupeKey(roleId: Long?, worldId: Long?, content: String): String {
            val norm = content.trim().lowercase().replace(WHITESPACE, " ")
            return "${roleId ?: 0L}|${worldId ?: 0L}|$norm"
        }

        internal fun matchingMemories(
            entries: List<MemoryEntryEntity>,
            roleId: Long?,
            currentWorldId: Long?,
        ): List<MemoryEntryEntity> = entries.filter { entry ->
            val roleMatches = entry.roleId == null || (roleId != null && entry.roleId == roleId)
            val worldMatches = entry.worldId == null || (currentWorldId != null && entry.worldId == currentWorldId)
            roleMatches && worldMatches
        }
    }
}
