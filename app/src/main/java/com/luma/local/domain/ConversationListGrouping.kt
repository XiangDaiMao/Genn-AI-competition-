package com.luma.local.domain

import com.luma.local.data.db.ConversationSummary
import com.luma.local.data.db.GroupConversationEntity

/**
 * 会话列表分区策略：对齐 iOS `ConversationListScreen`。
 *
 * 顺序只依赖已有字段，不新增数据库状态：
 * - 置顶会话（置顶群聊在前，置顶单聊在后）
 * - 多角色群聊（未置顶）
 * - 普通会话（未置顶）
 *
 * 同一分区内统一按 `updatedAt` 倒序；若数据源顺序已正确，该排序不会改变结果。
 */
object ConversationListGrouping {
    data class Sections(
        val pinnedGroups: List<GroupConversationEntity>,
        val pinnedConversations: List<ConversationSummary>,
        val regularGroups: List<GroupConversationEntity>,
        val regularConversations: List<ConversationSummary>,
    ) {
        val isEmpty: Boolean
            get() = pinnedGroups.isEmpty() &&
                pinnedConversations.isEmpty() &&
                regularGroups.isEmpty() &&
                regularConversations.isEmpty()
    }

    fun sections(
        conversations: List<ConversationSummary>,
        groups: List<GroupConversationEntity>,
    ): Sections {
        val sortedConversations = conversations.sortedWith(
            compareByDescending<ConversationSummary> { it.isPinned }
                .thenByDescending { it.updatedAt }
                .thenByDescending { it.id },
        )
        val sortedGroups = groups.sortedWith(
            compareByDescending<GroupConversationEntity> { it.isPinned }
                .thenByDescending { it.updatedAt }
                .thenByDescending { it.id },
        )
        return Sections(
            pinnedGroups = sortedGroups.filter { it.isPinned },
            pinnedConversations = sortedConversations.filter { it.isPinned },
            regularGroups = sortedGroups.filter { !it.isPinned },
            regularConversations = sortedConversations.filter { !it.isPinned },
        )
    }

    /** 角色筛选：群聊只要包含该角色即可；搜索覆盖群标题与成员名。 */
    fun filterGroups(
        groups: List<GroupConversationEntity>,
        memberNames: Map<Long, String>,
        roleFilter: Long,
        query: String,
    ): List<GroupConversationEntity> {
        val keyword = query.trim()
        return groups.filter { group ->
            val memberIds = group.memberIds.split(',')
                .mapNotNull { it.trim().toLongOrNull() }
            val names = memberIds.mapNotNull { memberNames[it] }.joinToString(" ")
            (roleFilter <= 0L || memberIds.contains(roleFilter)) &&
                (keyword.isEmpty() || group.title.contains(keyword, true) || names.contains(keyword, true))
        }
    }
}
