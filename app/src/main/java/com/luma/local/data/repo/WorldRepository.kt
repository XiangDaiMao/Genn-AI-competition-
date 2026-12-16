package com.luma.local.data.repo

import androidx.room.withTransaction
import com.luma.local.data.db.AppDatabase
import com.luma.local.data.db.StoryWorldEntity
import com.luma.local.data.db.StoryWorldMemberEntity
import com.luma.local.domain.StoryWorldPolicy
import com.luma.local.domain.WorldGroup
import com.luma.local.domain.WorldRelationship
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

data class StoryWorld(
    val setting: StoryWorldEntity,
    val roleIds: Set<Long>,
    val relationships: List<WorldRelationship> = emptyList(),
    val groups: List<WorldGroup> = emptyList(),
)

class WorldRepository(private val db: AppDatabase, private val identities: IdentityRepository) {
    private val dao = db.companionDao()
    private val roleDao = db.roleDao()

    fun observe(identityId: Long) = combine(
        dao.observeWorlds(identityId),
        dao.observeWorldMembers(identityId),
    ) { worlds, members ->
        val byWorld = members.groupBy { it.worldId }
        worlds.map { world ->
            StoryWorld(
                setting = world,
                roleIds = byWorld[world.id].orEmpty().map { it.roleId }.toSet(),
                relationships = StoryWorldPolicy.decodeRelationships(world.relationsJson),
                groups = StoryWorldPolicy.decodeGroups(world.groupsJson),
            )
        }
    }

    suspend fun save(
        identityId: Long,
        worldId: Long,
        title: String,
        description: String,
        roleIds: Set<Long>,
        relationships: List<WorldRelationship>? = null,
        groups: List<WorldGroup>? = null,
    ) {
        val cleanTitle = title.trim()
        val cleanDescription = description.trim()
        require(cleanTitle.isNotEmpty()) { com.luma.local.util.AppLanguage.tr("请输入世界观名称。", "Please enter a world name.") }
        require(cleanTitle.length <= MAX_TITLE_LENGTH) {
            com.luma.local.util.AppLanguage.tr("世界观名称最多 $MAX_TITLE_LENGTH 字。", "World name can be up to $MAX_TITLE_LENGTH characters.")
        }
        require(cleanDescription.length <= MAX_DESCRIPTION_LENGTH) {
            com.luma.local.util.AppLanguage.tr("世界设定最多 $MAX_DESCRIPTION_LENGTH 字。", "World description can be up to $MAX_DESCRIPTION_LENGTH characters.")
        }
        check(identities.currentId() == identityId) { com.luma.local.util.AppLanguage.tr("当前身份已切换。", "Active identity has changed.") }
        db.withTransaction {
            val existing = if (worldId != 0L) {
                dao.getWorld(worldId, identityId) ?: error(com.luma.local.util.AppLanguage.tr("世界观已删除。", "World has been deleted."))
            } else {
                null
            }
            val rawRels = relationships ?: StoryWorldPolicy.decodeRelationships(existing?.relationsJson)
            val rawGroups = groups ?: StoryWorldPolicy.decodeGroups(existing?.groupsJson)
            val (cleanRels, cleanGroups) = StoryWorldPolicy.sanitizeForMembers(roleIds, rawRels, rawGroups)
            val world = StoryWorldEntity(
                id = worldId,
                identityId = identityId,
                title = cleanTitle,
                description = cleanDescription,
                relationsJson = StoryWorldPolicy.encodeRelationships(cleanRels),
                groupsJson = StoryWorldPolicy.encodeGroups(cleanGroups),
            )
            val id = if (worldId == 0L) {
                dao.insertWorld(world)
            } else {
                dao.updateWorld(world)
                worldId
            }
            dao.clearWorldMembers(id, identityId)
            dao.putWorldMembers(roleIds.map { roleId -> StoryWorldMemberEntity(identityId, roleId, id) })
        }
    }

    suspend fun delete(identityId: Long, worldId: Long) {
        check(identities.currentId() == identityId) { com.luma.local.util.AppLanguage.tr("当前身份已切换。", "Active identity has changed.") }
        dao.deleteWorld(worldId, identityId)
    }

    suspend fun promptFor(identityId: Long, roleId: Long): String {
        val world = dao.getWorldForRole(identityId, roleId) ?: return ""
        val memberIds = dao.observeWorldMembers(identityId).first()
            .filter { it.worldId == world.id }.map { it.roleId }.toSet()
        val rels = StoryWorldPolicy.decodeRelationships(world.relationsJson)
        val groups = StoryWorldPolicy.decodeGroups(world.groupsJson)
        val roleNames = if (rels.isNotEmpty() || groups.isNotEmpty()) {
            roleDao.getAll().associate { it.id to it.name }
        } else {
            emptyMap()
        }
        val extraSections = StoryWorldPolicy.promptSections(
            memberRoleIds = memberIds,
            relationships = rels,
            groups = groups,
            forRoleId = roleId,
            roleNames = roleNames,
        )
        val extraBlock = if (extraSections.isNotEmpty()) "\n" + extraSections.joinToString("\n") else ""
        return "\n\n# 所属世界观\n${world.title}\n${world.description}$extraBlock\n把以上内容当作虚构剧情的共同背景。回答设定核对题时，以已给出的角色与世界观为准。地名、人名、数字和方位按原文回答；有正式写法时使用原文写法。没有依据就说明不确定。"
    }

    /** 角色所属世界观及其成员角色 id（供虚拟手机短信资格校验）。 */
    suspend fun worldForRole(identityId: Long, roleId: Long): StoryWorld? {
        val world = dao.getWorldForRole(identityId, roleId) ?: return null
        val memberIds = dao.observeWorldMembers(identityId).first()
            .filter { it.worldId == world.id }.map { it.roleId }.toSet()
        return StoryWorld(
            setting = world,
            roleIds = memberIds,
            relationships = StoryWorldPolicy.decodeRelationships(world.relationsJson),
            groups = StoryWorldPolicy.decodeGroups(world.groupsJson),
        )
    }

    companion object {
        const val MAX_TITLE_LENGTH = 80
        const val MAX_DESCRIPTION_LENGTH = 12_000
    }
}
