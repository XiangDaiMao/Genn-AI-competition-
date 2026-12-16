package com.luma.local.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationDraftsTest {
    @Test
    fun `草稿按身份和会话隔离`() {
        val drafts = ConversationDrafts()
        drafts.set(1L, 10L, "会话十")
        drafts.set(1L, 11L, "会话十一")
        drafts.set(2L, 10L, "另一个身份")

        assertEquals("会话十", drafts.get(1L, 10L))
        assertEquals("会话十一", drafts.get(1L, 11L))
        assertEquals("另一个身份", drafts.get(2L, 10L))
        assertEquals("", drafts.get(1L, 99L))
    }

    @Test
    fun `空文本等同删除且不影响其他会话`() {
        val drafts = ConversationDrafts()
        drafts.set(1L, 10L, "保留")
        drafts.set(1L, 11L, "删除")
        drafts.set(1L, 11L, "")

        assertEquals("保留", drafts.get(1L, 10L))
        assertEquals("", drafts.get(1L, 11L))
    }

    @Test
    fun `从快照重建可恢复进程重建前的草稿`() {
        val before = ConversationDrafts()
        before.set(1L, 10L, "未发送 A")
        before.set(1L, 11L, "未发送 B")
        val snapshot = before.snapshot()

        val after = ConversationDrafts(snapshot)
        assertEquals("未发送 A", after.get(1L, 10L))
        assertEquals("未发送 B", after.get(1L, 11L))
        assertTrue(snapshot.keys.all { it.startsWith("draft_") })
    }

    @Test
    fun `清空身份只删除该身份草稿`() {
        val drafts = ConversationDrafts()
        drafts.set(1L, 10L, "A")
        drafts.set(1L, 11L, "B")
        drafts.set(2L, 10L, "C")

        drafts.clearIdentity(1L)
        assertEquals("", drafts.get(1L, 10L))
        assertEquals("", drafts.get(1L, 11L))
        assertEquals("C", drafts.get(2L, 10L))
        assertFalse(drafts.snapshot().keys.any { it.startsWith("draft_1_") })
    }

    @Test
    fun `连续快速切换恢复各自最新内容`() {
        val drafts = ConversationDrafts()
        drafts.set(1L, 10L, "十-第一版")
        drafts.set(1L, 11L, "十一")
        drafts.set(1L, 10L, "十-第二版")
        drafts.set(1L, 12L, "十二")

        assertEquals("十-第二版", drafts.get(1L, 10L))
        assertEquals("十一", drafts.get(1L, 11L))
        assertEquals("十二", drafts.get(1L, 12L))
    }
}