package com.luma.local.domain

import com.luma.local.data.db.ConversationSummary
import com.luma.local.data.db.GroupConversationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationListGroupingTest {
    private fun conversation(
        id: Long,
        updatedAt: Long,
        pinned: Boolean = false,
        title: String = "会话$id",
    ) = ConversationSummary(
        id = id,
        title = title,
        updatedAt = updatedAt,
        preview = "",
        messageCount = 1,
        isPinned = pinned,
    )

    private fun group(
        id: Long,
        updatedAt: Long,
        pinned: Boolean = false,
        title: String = "群聊$id",
        memberIds: String = "1,2",
    ) = GroupConversationEntity(
        id = id,
        title = title,
        memberIds = memberIds,
        isPinned = pinned,
        createdAt = updatedAt - 1,
        updatedAt = updatedAt,
    )

    @Test
    fun pinnedConversationsComeFirstAndAreOrderedByUpdatedAt() {
        val sections = ConversationListGrouping.sections(
            conversations = listOf(
                conversation(id = 1, updatedAt = 100),
                conversation(id = 2, updatedAt = 80, pinned = true),
                conversation(id = 3, updatedAt = 300),
                conversation(id = 4, updatedAt = 200, pinned = true),
            ),
            groups = emptyList(),
        )

        assertEquals(listOf(4L, 2L), sections.pinnedConversations.map { it.id })
        assertEquals(listOf(3L, 1L), sections.regularConversations.map { it.id })
        assertTrue(sections.pinnedGroups.isEmpty())
        assertTrue(sections.regularGroups.isEmpty())
        assertFalse(sections.isEmpty)
    }

    @Test
    fun groupsAreSplitIntoPinnedAndRegularSections() {
        val sections = ConversationListGrouping.sections(
            conversations = emptyList(),
            groups = listOf(
                group(id = 11, updatedAt = 100),
                group(id = 12, updatedAt = 50, pinned = true),
                group(id = 13, updatedAt = 200),
            ),
        )

        assertEquals(listOf(12L), sections.pinnedGroups.map { it.id })
        assertEquals(listOf(13L, 11L), sections.regularGroups.map { it.id })
        assertTrue(sections.pinnedConversations.isEmpty())
        assertTrue(sections.regularConversations.isEmpty())
        assertFalse(sections.isEmpty)
    }

    @Test
    fun groupFilterMatchesMemberRoleAndSearchCoversTitleAndMemberNames() {
        val groups = listOf(
            group(id = 21, updatedAt = 100, title = "周末计划", memberIds = "1,2"),
            group(id = 22, updatedAt = 90, title = "读书会", memberIds = "3,4"),
        )
        val names = mapOf(1L to "小夏", 2L to "阿澈", 3L to "林深", 4L to "晚舟")

        assertEquals(listOf(21L), ConversationListGrouping.filterGroups(groups, names, roleFilter = 1L, query = "").map { it.id })
        assertEquals(listOf(22L), ConversationListGrouping.filterGroups(groups, names, roleFilter = 3L, query = "").map { it.id })
        assertEquals(listOf(21L), ConversationListGrouping.filterGroups(groups, names, roleFilter = 0L, query = "周末").map { it.id })
        assertEquals(listOf(22L), ConversationListGrouping.filterGroups(groups, names, roleFilter = 0L, query = "林深").map { it.id })
        assertEquals(listOf(21L, 22L), ConversationListGrouping.filterGroups(groups, names, roleFilter = 0L, query = "  ").map { it.id })
    }

    @Test
    fun missingMembersAndUnknownRoleFilterExcludeGroup() {
        val groups = listOf(group(id = 31, updatedAt = 100, memberIds = "1,2"))
        val names = mapOf(1L to "小夏")

        assertTrue(ConversationListGrouping.filterGroups(groups, names, roleFilter = 9L, query = "").isEmpty())
        assertEquals(listOf(31L), ConversationListGrouping.filterGroups(groups, names, roleFilter = 1L, query = "").map { it.id })
        assertEquals(listOf(31L), ConversationListGrouping.filterGroups(groups, names, roleFilter = 2L, query = "").map { it.id })
        assertTrue(ConversationListGrouping.filterGroups(groups, names, roleFilter = 0L, query = "阿澈").isEmpty())
    }
}
