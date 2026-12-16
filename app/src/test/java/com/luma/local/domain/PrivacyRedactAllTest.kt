package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyRedactAllTest {

    @Test
    fun `numbering continues across texts so one map restores the whole reply`() {
        val batch = PrivacyGuard.redactAll(
            listOf("我的手机号是13800001234。", "历史里没有敏感内容。", "另一个号码 13912345678，邮箱 a.b@example.com"),
        )
        assertEquals(3, batch.texts.size)
        assertEquals("历史里没有敏感内容。", batch.texts[1])
        assertEquals(3, batch.placeholders.size)
        assertTrue(batch.placeholders.keys.toString().contains("2"))
        // 占位符里不残留任何原文片段
        listOf("13800001234", "13912345678", "a.b@example.com").forEach {
            assertFalse(batch.texts.joinToString().contains(it))
        }
        val restored = PrivacyGuard.restore("回复：${batch.texts[2]}", batch.placeholders)
        assertEquals("回复：另一个号码 13912345678，邮箱 a.b@example.com", restored)
    }

    @Test
    fun `clean texts are returned untouched with an empty map`() {
        val batch = PrivacyGuard.redactAll(listOf("今天天气不错", "帮我写一首诗"))
        assertEquals(listOf("今天天气不错", "帮我写一首诗"), batch.texts)
        assertTrue(batch.placeholders.isEmpty())
    }
}
