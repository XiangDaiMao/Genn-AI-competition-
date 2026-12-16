package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 朋友圈多角色评论的可见范围策略：确保不跨身份、不越可见范围生成评论。 */
class MomentCommentPolicyTest {

    private val roles = listOf(
        Role(id = 1L, name = "安清"),
        Role(id = 2L, name = "黄天昊"),
        Role(id = 3L, name = "林擎"),
        Role(id = 4L, name = "白榆"),
    )

    @Test
    fun everyone_allowsAllExceptAuthor() {
        val result = MomentCommentPolicy.commentableRoles(
            roles = roles,
            authorRoleId = 1L,
            visibility = MomentCommentPolicy.VISIBILITY_EVERYONE,
            visibleRoleIdsCsv = "",
        )
        assertEquals(3, result.size)
        assertTrue(result.none { it.id == 1L })
    }

    @Test
    fun onlyMe_allowsNoAiComment() {
        val result = MomentCommentPolicy.commentableRoles(
            roles = roles,
            authorRoleId = 1L,
            visibility = MomentCommentPolicy.VISIBILITY_ONLY_ME,
            visibleRoleIdsCsv = "2,3",
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun selected_allowsOnlyVisibleAndMentionedRoles() {
        val result = MomentCommentPolicy.commentableRoles(
            roles = roles,
            authorRoleId = 1L,
            visibility = MomentCommentPolicy.VISIBILITY_SELECTED,
            visibleRoleIdsCsv = "2,3",
            targetRoleId = 4L,
        )
        // 仅 2 / 3 / 4 可评论；作者 1 永远排除。
        assertEquals(listOf(2L, 3L, 4L), result.map { it.id })
    }

    @Test
    fun selected_withMalformedCsv_isSafe() {
        val result = MomentCommentPolicy.commentableRoles(
            roles = roles,
            authorRoleId = 1L,
            visibility = MomentCommentPolicy.VISIBILITY_SELECTED,
            visibleRoleIdsCsv = " 2 , ,abc,3 ",
        )
        assertEquals(listOf(2L, 3L), result.map { it.id })
    }
}