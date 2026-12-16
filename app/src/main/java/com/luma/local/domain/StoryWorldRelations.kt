package com.luma.local.domain

import com.luma.local.util.AppLanguage
import java.util.UUID

/**
 * 世界观内角色关系与群组模型及校验策略（1:1 对齐 iOS `StoryWorldRelations.swift`）。
 */

enum class WorldRelationshipKind(val id: String, val rawLabel: String, private val enLabel: String) {
    COMRADE("comrade", "战友", "Comrade"),
    FRIEND("friend", "朋友", "Friend"),
    FAMILY("family", "亲属", "Family"),
    LOVER("lover", "恋人", "Lover"),
    SUPERIOR_SUBORDINATE("superiorSubordinate", "上下级", "Superior / Subordinate"),
    RIVAL("rival", "敌对", "Rival"),
    CUSTOM("custom", "自定义", "Custom"),
    ;

    val title: String get() = if (this == CUSTOM) "自定义关系" else rawLabel
    val localizedLabel: String get() = AppLanguage.tr(rawLabel, enLabel)
    val localizedTitle: String get() = if (this == CUSTOM) AppLanguage.tr("自定义关系", "Custom") else localizedLabel

    companion object {
        fun fromId(raw: String?): WorldRelationshipKind =
            entries.firstOrNull {
                it.id.equals(raw, ignoreCase = true) ||
                    it.rawLabel == raw ||
                    it.name.equals(raw, ignoreCase = true)
            } ?: FRIEND
    }
}

data class WorldRelationship(
    val id: String = UUID.randomUUID().toString(),
    val sourceRoleId: Long,
    val targetRoleId: Long,
    val kind: WorldRelationshipKind,
    val customLabel: String? = null,
    val isBidirectional: Boolean = true,
    val note: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val displayLabel: String
        get() = if (kind == WorldRelationshipKind.CUSTOM) {
            customLabel?.trim()?.takeIf { it.isNotEmpty() } ?: WorldRelationshipKind.CUSTOM.title
        } else {
            kind.title
        }

    val localizedLabel: String
        get() = if (kind == WorldRelationshipKind.CUSTOM) {
            customLabel?.trim()?.takeIf { it.isNotEmpty() } ?: WorldRelationshipKind.CUSTOM.localizedTitle
        } else {
            kind.localizedTitle
        }

    fun perspectiveLabel(viewerId: Long): String {
        if (kind != WorldRelationshipKind.SUPERIOR_SUBORDINATE) return displayLabel
        return if (viewerId == sourceRoleId) "上级（相对对方）" else "下级（对方为上级）"
    }
}

data class WorldGroupMember(
    val roleId: Long,
    val roleInGroup: String? = null,
)

data class WorldGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val summary: String = "",
    val members: List<WorldGroupMember> = emptyList(),
    val internalDynamics: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

object StoryWorldPolicy {
    fun validateRelationship(
        candidate: WorldRelationship,
        memberRoleIds: Set<Long>,
        existingRelationships: List<WorldRelationship>,
    ): String? {
        if (candidate.sourceRoleId == candidate.targetRoleId) return AppLanguage.tr("不能将角色与自己建立关系。", "A character cannot have a relationship with themselves.")
        if (candidate.sourceRoleId !in memberRoleIds || candidate.targetRoleId !in memberRoleIds) {
            return AppLanguage.tr("关系双方必须先加入当前世界观。", "Both characters must belong to this story world.")
        }
        if (candidate.kind == WorldRelationshipKind.CUSTOM && candidate.customLabel.isNullOrBlank()) {
            return AppLanguage.tr("选择自定义关系时，请填写关系名称。", "Please enter a name for the custom relationship.")
        }
        for (existing in existingRelationships) {
            if (existing.id == candidate.id) continue
            val sameDir = existing.sourceRoleId == candidate.sourceRoleId && existing.targetRoleId == candidate.targetRoleId
            val revDir = existing.sourceRoleId == candidate.targetRoleId && existing.targetRoleId == candidate.sourceRoleId
            if (sameDir) return AppLanguage.tr(
                "已存在相同方向的关系（${existing.localizedLabel}），请直接编辑原关系。",
                "A relationship in the same direction (${existing.localizedLabel}) already exists.",
            )
            if (revDir && (existing.isBidirectional || candidate.isBidirectional)) {
                return AppLanguage.tr(
                    "双方已存在「${existing.localizedLabel}」关系，新增双向关系存在冲突，请先编辑或删除原关系。",
                    "Conflicts with existing \"${existing.localizedLabel}\" relationship. Edit or remove it first.",
                )
            }
        }
        return null
    }

    fun sanitizedRelationship(rel: WorldRelationship, now: Long = System.currentTimeMillis()): WorldRelationship =
        rel.copy(
            customLabel = rel.customLabel?.trim()?.take(24)?.takeIf { it.isNotEmpty() },
            note = rel.note?.trim()?.take(300)?.takeIf { it.isNotEmpty() },
            updatedAt = now,
        )

    fun validateGroup(
        candidate: WorldGroup,
        memberRoleIds: Set<Long>,
        existingGroups: List<WorldGroup>,
    ): String? {
        val trimmed = candidate.name.trim()
        if (trimmed.isEmpty()) return AppLanguage.tr("群组名称不能为空。", "Group name cannot be empty.")
        if (existingGroups.any { it.id != candidate.id && it.name.trim().equals(trimmed, ignoreCase = true) }) {
            return AppLanguage.tr("当前世界观下已存在同名群组。", "A group with this name already exists in this world.")
        }
        if (candidate.members.any { it.roleId !in memberRoleIds }) {
            return AppLanguage.tr("群组成员必须先加入当前世界观。", "All group members must belong to this story world.")
        }
        return null
    }

    fun sanitizedGroup(group: WorldGroup, now: Long = System.currentTimeMillis()): WorldGroup {
        val seen = HashSet<Long>()
        val cleanMembers = group.members.mapNotNull { member ->
            if (!seen.add(member.roleId)) return@mapNotNull null
            WorldGroupMember(
                roleId = member.roleId,
                roleInGroup = member.roleInGroup?.trim()?.take(32)?.takeIf { it.isNotEmpty() },
            )
        }
        return group.copy(
            name = group.name.trim().take(40),
            summary = group.summary.trim().take(600),
            internalDynamics = group.internalDynamics?.trim()?.take(600)?.takeIf { it.isNotEmpty() },
            members = cleanMembers,
            updatedAt = now,
        )
    }

    /** 清理被移出世界观的角色引用，防止悬空关系或成员残留。 */
    fun sanitizeForMembers(
        memberRoleIds: Set<Long>,
        relationships: List<WorldRelationship>,
        groups: List<WorldGroup>,
    ): Pair<List<WorldRelationship>, List<WorldGroup>> {
        val validRels = mutableListOf<WorldRelationship>()
        for (rel in relationships) {
            val cleaned = sanitizedRelationship(rel, rel.updatedAt)
            if (validateRelationship(cleaned, memberRoleIds, validRels) == null) {
                validRels += cleaned
            }
        }
        val validGroups = mutableListOf<WorldGroup>()
        for (group in groups) {
            val cleaned = sanitizedGroup(
                group.copy(members = group.members.filter { it.roleId in memberRoleIds }),
                group.updatedAt,
            )
            if (cleaned.name.isNotEmpty() && validateGroup(cleaned, memberRoleIds, validGroups) == null) {
                validGroups += cleaned
            }
        }
        return validRels to validGroups
    }

    fun visibleRelationships(
        memberRoleIds: Set<Long>,
        relationships: List<WorldRelationship>,
        forRoleId: Long,
    ): List<WorldRelationship> = relationships.filter { rel ->
        rel.sourceRoleId in memberRoleIds && rel.targetRoleId in memberRoleIds &&
            (rel.sourceRoleId == forRoleId || (rel.isBidirectional && rel.targetRoleId == forRoleId))
    }

    fun visibleGroups(
        memberRoleIds: Set<Long>,
        groups: List<WorldGroup>,
        containingRoleId: Long,
    ): List<WorldGroup> = groups.filter { group ->
        group.members.any { it.roleId == containingRoleId && it.roleId in memberRoleIds }
    }

    /** 构造注入系统提示词的角色关系与群组段落（与 iOS `StoryWorldPolicy.promptSections` 逐字对齐）。 */
    fun promptSections(
        memberRoleIds: Set<Long>,
        relationships: List<WorldRelationship>,
        groups: List<WorldGroup>,
        forRoleId: Long,
        roleNames: Map<Long, String>,
    ): List<String> {
        if (forRoleId !in memberRoleIds) return emptyList()
        val lines = mutableListOf<String>()

        val visibleRels = visibleRelationships(memberRoleIds, relationships, forRoleId)
        if (visibleRels.isNotEmpty()) {
            lines += "## 角色关系"
            for (rel in visibleRels) {
                val otherId = if (rel.sourceRoleId == forRoleId) rel.targetRoleId else rel.sourceRoleId
                val otherName = roleNames[otherId]?.trim().orEmpty()
                if (otherName.isEmpty()) continue
                val label = rel.perspectiveLabel(forRoleId)
                val direction = if (rel.isBidirectional) "双向" else "单向"
                val notePart = rel.note?.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
                lines += "- 与「$otherName」：$label（$direction）$notePart"
            }
        }

        val visibleGrps = visibleGroups(memberRoleIds, groups, forRoleId)
        if (visibleGrps.isNotEmpty()) {
            lines += "## 所属群组"
            for (group in visibleGrps) {
                val memberDescs = group.members.mapNotNull { member ->
                    if (member.roleId !in memberRoleIds) return@mapNotNull null
                    val name = roleNames[member.roleId]?.trim().orEmpty()
                    if (name.isEmpty()) return@mapNotNull null
                    val roleTag = member.roleInGroup?.takeIf { it.isNotBlank() }
                    if (roleTag != null) "$name（$roleTag）" else name
                }
                val sb = StringBuilder("- 群组「${group.name}」")
                if (memberDescs.isNotEmpty()) sb.append("：成员 ").append(memberDescs.joinToString("、"))
                if (group.summary.isNotBlank()) sb.append("；背景：").append(group.summary)
                if (!group.internalDynamics.isNullOrBlank()) sb.append("；群内关系：").append(group.internalDynamics)
                lines += sb.toString()
            }
        }

        return lines
    }

    fun encodeRelationships(list: List<WorldRelationship>): String {
        if (list.isEmpty()) return ""
        return LumaJson.encodeRawArray(
            list.map { rel ->
                LumaJson.encodeObject(
                    "id" to rel.id,
                    "sourceRoleId" to rel.sourceRoleId,
                    "targetRoleId" to rel.targetRoleId,
                    "kind" to rel.kind.id,
                    "customLabel" to rel.customLabel,
                    "isBidirectional" to rel.isBidirectional,
                    "note" to rel.note,
                    "updatedAt" to rel.updatedAt,
                )
            },
        )
    }

    fun decodeRelationships(raw: String?): List<WorldRelationship> {
        if (raw.isNullOrBlank()) return emptyList()
        return LumaJson.decodeArray(raw).mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val src = LumaJson.long(m["sourceRoleId"], 0L)
            val dst = LumaJson.long(m["targetRoleId"], 0L)
            if (src <= 0L || dst <= 0L) return@mapNotNull null
            WorldRelationship(
                id = LumaJson.string(m["id"]).ifBlank { UUID.randomUUID().toString() },
                sourceRoleId = src,
                targetRoleId = dst,
                kind = WorldRelationshipKind.fromId(LumaJson.string(m["kind"])),
                customLabel = LumaJson.string(m["customLabel"]).takeIf { it.isNotBlank() },
                isBidirectional = (m["isBidirectional"] as? Boolean) ?: true,
                note = LumaJson.string(m["note"]).takeIf { it.isNotBlank() },
                updatedAt = LumaJson.long(m["updatedAt"], 0L),
            )
        }
    }

    fun encodeGroups(list: List<WorldGroup>): String {
        if (list.isEmpty()) return ""
        return LumaJson.encodeRawArray(
            list.map { g ->
                LumaJson.encodeObject(
                    "id" to g.id,
                    "name" to g.name,
                    "summary" to g.summary,
                    "members" to g.members.map { m -> mapOf("roleId" to m.roleId, "roleInGroup" to m.roleInGroup) },
                    "internalDynamics" to g.internalDynamics,
                    "updatedAt" to g.updatedAt,
                )
            },
        )
    }

    fun decodeGroups(raw: String?): List<WorldGroup> {
        if (raw.isNullOrBlank()) return emptyList()
        return LumaJson.decodeArray(raw).mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val name = LumaJson.string(m["name"]).trim()
            if (name.isEmpty()) return@mapNotNull null
            val members = (m["members"] as? List<*>).orEmpty().mapNotNull { entry ->
                val mm = entry as? Map<*, *> ?: return@mapNotNull null
                val rid = LumaJson.long(mm["roleId"], 0L)
                if (rid <= 0L) return@mapNotNull null
                WorldGroupMember(rid, LumaJson.string(mm["roleInGroup"]).takeIf { it.isNotBlank() })
            }
            WorldGroup(
                id = LumaJson.string(m["id"]).ifBlank { UUID.randomUUID().toString() },
                name = name,
                summary = LumaJson.string(m["summary"]),
                members = members,
                internalDynamics = LumaJson.string(m["internalDynamics"]).takeIf { it.isNotBlank() },
                updatedAt = LumaJson.long(m["updatedAt"], 0L),
            )
        }
    }
}
