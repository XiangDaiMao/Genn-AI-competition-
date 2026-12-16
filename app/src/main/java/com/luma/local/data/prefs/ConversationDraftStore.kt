package com.luma.local.data.prefs

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * 会话草稿的纯内存模型：按「身份 + 会话」隔离。
 *
 * 只保存文本，不保存附件。持久化由 [ConversationDraftStore] 负责；这里保持纯 Kotlin，
 * 便于用 JVM 测试覆盖切换、隔离、清除与进程重建（从 snapshot 重新构造）。
 */
internal class ConversationDrafts(initial: Map<String, String> = emptyMap()) {
    private val values = ConcurrentHashMap<String, String>()

    init {
        initial.forEach { (key, text) -> if (text.isNotEmpty()) values[key] = text }
    }

    fun get(identityId: Long, conversationId: Long): String =
        values[key(identityId, conversationId)].orEmpty()

    fun set(identityId: Long, conversationId: Long, text: String) {
        val key = key(identityId, conversationId)
        if (text.isEmpty()) values.remove(key) else values[key] = text
    }

    fun clear(identityId: Long, conversationId: Long) {
        values.remove(key(identityId, conversationId))
    }

    fun clearIdentity(identityId: Long) {
        val prefix = prefix(identityId)
        values.keys.removeIf { it.startsWith(prefix) }
    }

    /** 模拟进程重建 / 持久化落盘用的快照。 */
    fun snapshot(): Map<String, String> = values.toMap()

    companion object {
        internal fun key(identityId: Long, conversationId: Long): String =
            "${prefix(identityId)}$conversationId"

        private fun prefix(identityId: Long): String = "draft_${identityId}_"
    }
}

/**
 * 会话草稿落盘。键与 [ConversationDrafts] 完全一致，避免两套命名。
 *
 * 使用 SharedPreferences 而不是新增 Room 表：草稿是短文本、低频读写，
 * 且删除会话/身份时可以直接按前缀清理，不引入 schema 迁移。
 */
class ConversationDraftStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAll(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        prefs.all.forEach { (key, value) ->
            if (key.startsWith(KEY_PREFIX) && value is String && value.isNotEmpty()) {
                out[key] = value
            }
        }
        return out
    }

    fun put(identityId: Long, conversationId: Long, text: String) {
        val key = ConversationDrafts.key(identityId, conversationId)
        if (text.isEmpty()) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putString(key, text).apply()
        }
    }

    fun remove(identityId: Long, conversationId: Long) {
        prefs.edit().remove(ConversationDrafts.key(identityId, conversationId)).apply()
    }

    fun clearIdentity(identityId: Long) {
        val prefix = "${KEY_PREFIX}${identityId}_"
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach(editor::remove)
        editor.apply()
    }

    private companion object {
        const val PREFS_NAME = "luma_conversation_drafts"
        const val KEY_PREFIX = "draft_"
    }
}

