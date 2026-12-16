package com.luma.local.data.repo

import com.luma.local.data.db.ChatDao
import com.luma.local.data.db.ConversationEntity
import com.luma.local.data.db.ConversationSummary
import com.luma.local.data.db.MessageEntity
import kotlinx.coroutines.flow.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatRepository(private val dao: ChatDao, private val identities: IdentityRepository) {

    fun observeConversations(): Flow<List<ConversationEntity>> = identities.activeId.flatMapLatest { dao.observeConversations(it) }

    fun observeSummaries(): Flow<List<ConversationSummary>> = identities.activeId.flatMapLatest { dao.observeConversationSummaries(it) }

    fun observeConversation(id: Long): Flow<ConversationEntity?> = dao.observeConversation(id)

    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> =
        dao.observeMessages(conversationId)

    suspend fun getConversation(id: Long): ConversationEntity? = dao.getConversation(id)

    suspend fun getMessages(conversationId: Long): List<MessageEntity> =
        dao.getMessages(conversationId)

    /** 最近 limit 条消息（按时间正序返回）；虚拟手机生成语境最多用最近 8 条，取 64 条冗余足够。 */
    suspend fun getRecentMessages(conversationId: Long, limit: Int): List<MessageEntity> =
        dao.getRecentMessages(conversationId, limit).reversed()

    suspend fun mostRecentConversation(): ConversationEntity? = dao.getMostRecentConversation(identities.currentId())

    suspend fun mostRecentConversationForRole(roleId: Long): ConversationEntity? =
        dao.getMostRecentConversationForRole(roleId, identities.currentId())

    suspend fun countConversationsForRole(roleId: Long): Int = dao.countConversationsForRole(roleId)

    suspend fun createConversation(
        title: String,
        roleId: Long = 0L,
        now: Long = System.currentTimeMillis(),
        identityId: Long? = null,
    ): Long {
        val normalized = title.replace('\n', ' ').trim().take(40).ifBlank { "新对话" }
        return dao.insertConversation(
            ConversationEntity(
                title = normalized,
                createdAt = now,
                updatedAt = now,
                roleId = roleId,
                identityId = identityId ?: identities.currentId(),
            ),
        )
    }

    suspend fun addMessage(
        conversationId: Long,
        role: String,
        content: String,
        isComplete: Boolean = true,
        isError: Boolean = false,
        createdAt: Long = System.currentTimeMillis(),
        attachmentUri: String = "",
        attachmentUris: String = attachmentUri,
        localOnly: Boolean = false,
        scheduledMessageId: Long = 0L,
    ): Long = dao.insertMessage(
        MessageEntity(
            conversationId = conversationId,
            role = role,
            content = content,
            createdAt = createdAt,
            isComplete = isComplete,
            isError = isError,
            attachmentUri = attachmentUri,
            attachmentUris = attachmentUris,
            localOnly = localOnly,
            scheduledMessageId = scheduledMessageId,
        ),
    )

    /** 定时消息是否已经投递过（重试 / 崩溃恢复时避免重复落库）。 */
    suspend fun hasScheduledMessage(conversationId: Long, scheduledMessageId: Long): Boolean =
        dao.countScheduledMessages(conversationId, scheduledMessageId) > 0

    suspend fun updateMessage(
        id: Long,
        content: String,
        isComplete: Boolean,
        isError: Boolean = false,
        thinking: String = "",
        thinkingProvider: String = "",
    ) = if (thinking.isEmpty() && thinkingProvider.isEmpty()) {
        dao.updateMessageContent(id, content, isComplete, isError)
    } else {
        dao.updateMessageWithThinking(id, content, thinking, thinkingProvider, isComplete, isError)
    }

    suspend fun editMessageText(id: Long, content: String) = dao.editMessageText(id, content)

    suspend fun setMessageReaction(id: Long, reaction: String) = dao.updateMessageReaction(id, reaction)

    suspend fun setConversationPinned(id: Long, pinned: Boolean) = dao.setConversationPinned(id, pinned)

    suspend fun setConversationUnread(id: Long, unread: Boolean) = dao.setConversationUnread(id, unread)

    suspend fun deleteMessage(id: Long) = dao.deleteMessage(id)

    suspend fun touchConversation(id: Long, time: Long = System.currentTimeMillis()) =
        dao.touchConversation(id, time)

    suspend fun renameConversation(id: Long, title: String) =
        dao.renameConversation(id, title.trim().take(40).ifBlank { "新对话" }, System.currentTimeMillis())

    suspend fun clearConversation(id: Long) {
        dao.clearMessages(id)
        dao.touchConversation(id, System.currentTimeMillis())
    }

    suspend fun deleteConversation(id: Long) = dao.deleteConversation(id)

    suspend fun deleteAll() {
        dao.deleteAllConversations(identities.currentId())
    }

    /** 角色被删除后，把它的会话转为普通对话，聊天记录不做删除。 */
    suspend fun detachRole(roleId: Long) = dao.detachRole(roleId)
}
