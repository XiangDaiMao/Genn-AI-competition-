package com.luma.local.ui.chat

import com.luma.local.data.db.MessageEntity
import com.luma.local.data.db.MessageEntity.Companion.ROLE_ASSISTANT
import com.luma.local.data.db.MessageEntity.Companion.ROLE_USER
import com.luma.local.inference.splitThinkingAndAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class VisibleAnswerCacheTest {
    private fun message(
        id: Long,
        content: String,
        role: String = ROLE_ASSISTANT,
        thinking: String = "",
        isError: Boolean = false,
    ) = MessageEntity(
        id = id,
        conversationId = 1L,
        role = role,
        content = content,
        createdAt = id,
        isError = isError,
        thinking = thinking,
    )

    @Test
    fun plainAssistantMessageKeepsIdentity() {
        val cache = VisibleAnswerCache()
        val plain = message(1L, "普通回答，没有任何思考标签。")
        assertSame(plain, cache.visible(plain))
        assertSame(plain, plain.withVisibleAnswer())
    }

    @Test
    fun taggedMessageIsSplitAndCachedUntilContentChanges() {
        val cache = VisibleAnswerCache()
        val tagged = message(2L, "<think>先分析题目</think>最终答案是 42。")
        val first = cache.visible(tagged)
        assertEquals("最终答案是 42。", first.content)
        assertEquals("先分析题目", first.thinking)
        assertSame(first, cache.visible(tagged))

        val edited = tagged.copy(content = "<think>换一种思路</think>最终答案是 43。")
        val second = cache.visible(edited)
        assertEquals("最终答案是 43。", second.content)
        assertEquals("换一种思路", second.thinking)
        assertNotSame(first, second)
    }

    @Test
    fun nonAssistantAndErrorMessagesAreUntouched() {
        val cache = VisibleAnswerCache()
        val user = message(3L, "<think>用户输入</think>你好", role = ROLE_USER)
        val error = message(4L, "<think>失败</think>", isError = true)
        assertSame(user, cache.visible(user))
        assertSame(error, cache.visible(error))
    }

    @Test
    fun cacheIsBounded() {
        val cache = VisibleAnswerCache(maxEntries = 2)
        val firstTagged = message(5L, "<think>a</think>a")
        val first = cache.visible(firstTagged)
        cache.visible(message(6L, "<think>b</think>b"))
        cache.visible(message(7L, "<think>c</think>c"))
        // 最早一条已被淘汰，重新拆分会产生新实例。
        assertNotSame(first, cache.visible(firstTagged))
    }

    /**
     * JVM 微基准：模拟 2 万条历史消息在一次 Room 发射中的整表转换。
     * 仅用于证明重复扫描/复制的量级，不代表设备端帧率。
     */
    @Test
    fun longChatMappingBenchmark() {
        val messages = (1L..20_000L).map { id ->
            message(id, "第 $id 条历史回答，".repeat(8) + "内容结束。")
        }
        // 预热，避免 JIT 首次编译主导结果。
        repeat(2) { messages.map(::legacyVisible) }

        val legacyNanos = measureNanos { repeat(5) { messages.map(::legacyVisible) } }
        val cache = VisibleAnswerCache()
        repeat(2) { messages.map(cache::visible) }
        val cachedNanos = measureNanos { repeat(5) { messages.map(cache::visible) } }

        println(
            "visible-answer 20k x5: legacy=${legacyNanos / 1_000_000}ms " +
                "cached=${cachedNanos / 1_000_000}ms",
        )
        assertEquals(messages.size, messages.map(cache::visible).size)
    }

    private fun legacyVisible(message: MessageEntity): MessageEntity {
        if (message.role != ROLE_ASSISTANT || message.isError) return message
        val (inlineThinking, cleanAnswer) = splitThinkingAndAnswer(message.content)
        val mergedThinking = message.thinking.ifBlank { inlineThinking }
        return message.copy(content = cleanAnswer.trimStart(), thinking = mergedThinking)
    }

    private inline fun measureNanos(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return System.nanoTime() - start
    }
}

