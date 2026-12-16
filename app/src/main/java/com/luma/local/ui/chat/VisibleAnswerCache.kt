package com.luma.local.ui.chat

import com.luma.local.data.db.MessageEntity
import com.luma.local.data.db.MessageEntity.Companion.ROLE_ASSISTANT
import com.luma.local.inference.splitThinkingAndAnswer

/**
 * 历史消息的「可见回答」缓存。
 *
 * 聊天流在流式生成期间约每 1.2s 落盘一次，每次都会把整段会话重新发射给 UI。
 * 旧实现对每条助手消息都执行一次思考标签拆分并 copy()，长会话（2 万条）下
 * 每秒会重复扫描数 MB 文本并产生上万次临时对象分配。
 *
 * 这里做两层收敛：
 * 1. 不含思考标签的普通消息直接返回原实例（绝大多数历史消息走这条路径）；
 * 2. 含标签的消息按 id 缓存，内容/思考/错误态变化时才重新拆分。
 *
 * 缓存有上限，避免长时间使用后保留过多大消息。所有方法串行化，允许 Room
 * 查询线程与 UI 收集协程并发调用。
 */
internal class VisibleAnswerCache(private val maxEntries: Int = 256) {
    private data class Snapshot(
        val content: String,
        val thinking: String,
        val isError: Boolean,
    )

    private data class Entry(val snapshot: Snapshot, val visible: MessageEntity)

    private val entries = object : LinkedHashMap<Long, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Entry>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun visible(message: MessageEntity): MessageEntity {
        if (message.role != ROLE_ASSISTANT || message.isError) return message
        if (!mayContainThinkingTag(message.content)) return message

        val snapshot = Snapshot(message.content, message.thinking, message.isError)
        val cached = entries[message.id]
        if (cached != null && cached.snapshot == snapshot) return cached.visible

        val visible = message.withVisibleAnswer()
        entries[message.id] = Entry(snapshot, visible)
        return visible
    }

    @Synchronized
    fun clear() = entries.clear()

    internal companion object {
        private val TAGS = listOf("<think>", "<|channel>thought", "[THINK]")

        /** 与 [splitThinkingAndAnswer] 支持的标签保持一致；不含标签时无需拆分。 */
        fun mayContainThinkingTag(content: String): Boolean {
            // 绝大多数历史消息是纯文本：先做两次廉价字符探测，避免逐条扫三个标签。
            if (content.indexOf('<') < 0 && content.indexOf('[') < 0) return false
            return TAGS.any { content.contains(it, ignoreCase = true) }
        }
    }
}

/** 去掉助手消息里的内联思考标签，保留独立 thinking 字段。 */
internal fun MessageEntity.withVisibleAnswer(): MessageEntity {
    if (role != ROLE_ASSISTANT || isError) return this
    if (!VisibleAnswerCache.mayContainThinkingTag(content)) return this
    val (inlineThinking, cleanAnswer) = splitThinkingAndAnswer(content)
    if (inlineThinking.isBlank() && cleanAnswer == content) return this
    val mergedThinking = thinking.ifBlank { inlineThinking }
    return copy(content = cleanAnswer.trimStart(), thinking = mergedThinking)
}
