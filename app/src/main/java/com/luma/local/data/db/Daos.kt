package com.luma.local.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelDao {
    @Query("SELECT * FROM models ORDER BY lastUsedAt DESC, importedAt DESC")
    fun observeAll(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM models WHERE id = :id")
    suspend fun getById(id: Long): ModelEntity?

    @Query("SELECT * FROM models ORDER BY lastUsedAt DESC, importedAt DESC LIMIT 1")
    suspend fun getMostRecent(): ModelEntity?

    @Query("SELECT * FROM models WHERE relativePath = :relativePath LIMIT 1")
    suspend fun getByPath(relativePath: String): ModelEntity?

    @Insert
    suspend fun insert(model: ModelEntity): Long

    @Query("UPDATE models SET lastUsedAt = :time WHERE id = :id")
    suspend fun touch(id: Long, time: Long)

    @Delete
    suspend fun delete(model: ModelEntity)

    @Query("DELETE FROM models WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ModelSettingsDao {
    @Query("SELECT * FROM model_settings WHERE modelId = :modelId")
    fun observe(modelId: Long): Flow<ModelSettingsEntity?>

    @Query("SELECT * FROM model_settings WHERE modelId = :modelId")
    suspend fun get(modelId: Long): ModelSettingsEntity?

    @Query("SELECT * FROM model_settings")
    suspend fun getAll(): List<ModelSettingsEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(settings: ModelSettingsEntity)

    @Query("DELETE FROM model_settings WHERE modelId = :modelId")
    suspend fun deleteById(modelId: Long)

    @Query("DELETE FROM model_settings")
    suspend fun deleteAll()
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM conversations WHERE identityId = :identityId ORDER BY isPinned DESC, updatedAt DESC")
    fun observeConversations(identityId: Long = 1L): Flow<List<ConversationEntity>>

    @Query(
        """
        SELECT c.id AS id,
               c.title AS title,
               c.updatedAt AS updatedAt,
               c.roleId AS roleId,
               c.isPinned AS isPinned,
               c.isUnread AS isUnread,
               (SELECT m.content FROM messages m
                 WHERE m.conversationId = c.id AND m.content != ''
                 ORDER BY m.createdAt DESC, m.id DESC LIMIT 1) AS preview,
               (SELECT m.role FROM messages m
                 WHERE m.conversationId = c.id AND m.content != ''
                 ORDER BY m.createdAt DESC, m.id DESC LIMIT 1) AS previewRole,
               (SELECT COUNT(*) FROM messages m WHERE m.conversationId = c.id) AS messageCount
        FROM conversations c
        WHERE c.identityId = :identityId
        ORDER BY c.isPinned DESC, c.updatedAt DESC
        """,
    )
    fun observeConversationSummaries(identityId: Long = 1L): Flow<List<ConversationSummary>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeConversation(id: Long): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getConversation(id: Long): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE identityId = :identityId ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getMostRecentConversation(identityId: Long = 1L): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE roleId = :roleId AND identityId = :identityId ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getMostRecentConversationForRole(roleId: Long, identityId: Long = 1L): ConversationEntity?

    /** 定时消息幂等校验：同一任务在同一会话内只允许落库一次。 */
    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId AND scheduledMessageId = :scheduledMessageId")
    suspend fun countScheduledMessages(conversationId: Long, scheduledMessageId: Long): Int

    @Query("SELECT COUNT(*) FROM conversations WHERE roleId = :roleId")
    suspend fun countConversationsForRole(roleId: Long): Int

    @Insert
    suspend fun insertConversation(conversation: ConversationEntity): Long

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun renameConversation(id: Long, title: String, updatedAt: Long)

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touchConversation(id: Long, updatedAt: Long)

    @Query("UPDATE conversations SET isPinned = :pinned WHERE id = :id")
    suspend fun setConversationPinned(id: Long, pinned: Boolean)

    @Query("UPDATE conversations SET isUnread = :unread WHERE id = :id")
    suspend fun setConversationUnread(id: Long, unread: Boolean)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversation(id: Long)

    @Query("DELETE FROM conversations WHERE identityId = :identityId")
    suspend fun deleteAllConversations(identityId: Long = 1L)

    @Query("UPDATE conversations SET roleId = 0 WHERE roleId = :roleId")
    suspend fun detachRole(roleId: Long)

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    suspend fun getMessages(conversationId: Long): List<MessageEntity>

    /** 只取最近 limit 条原始消息（新→旧），供生成语境等有界场景，避免长会话全量加载。 */
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun getRecentMessages(conversationId: Long, limit: Int): List<MessageEntity>

    @Insert
    suspend fun insertMessage(message: MessageEntity): Long

    @Update
    suspend fun updateMessage(message: MessageEntity)

    @Query("UPDATE messages SET content = :content, isComplete = :complete, isError = :isError WHERE id = :id")
    suspend fun updateMessageContent(id: Long, content: String, complete: Boolean, isError: Boolean)

    @Query("UPDATE messages SET content = :content, thinking = :thinking, thinkingProvider = :thinkingProvider, isComplete = :complete, isError = :isError WHERE id = :id")
    suspend fun updateMessageWithThinking(
        id: Long,
        content: String,
        thinking: String,
        thinkingProvider: String,
        complete: Boolean,
        isError: Boolean,
    )

    @Query("UPDATE messages SET content = :content WHERE id = :id")
    suspend fun editMessageText(id: Long, content: String)

    @Query("UPDATE messages SET reaction = :reaction WHERE id = :id")
    suspend fun updateMessageReaction(id: Long, reaction: String)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessage(id: Long)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun clearMessages(conversationId: Long)

    @Query("DELETE FROM messages")
    suspend fun deleteAllMessages()
}

@Dao
interface RoleDao {
    @Query("SELECT * FROM roles ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<RoleEntity>>

    @Query("SELECT * FROM roles ORDER BY updatedAt DESC")
    suspend fun getAll(): List<RoleEntity>

    @Query("SELECT * FROM roles WHERE id = :id")
    suspend fun getById(id: Long): RoleEntity?

    @Insert
    suspend fun insert(role: RoleEntity): Long

    @Update
    suspend fun update(role: RoleEntity)

    @Query("DELETE FROM roles WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM roles")
    suspend fun deleteAll()
}

@Dao
interface MomentDao {
    @Query("SELECT * FROM moments WHERE identityId = :identityId ORDER BY createdAt DESC, id DESC")
    fun observeMoments(identityId: Long = 1L): Flow<List<MomentEntity>>

    @Query("SELECT * FROM moment_comments WHERE momentId IN (SELECT id FROM moments WHERE identityId = :identityId) ORDER BY createdAt ASC, id ASC")
    fun observeComments(identityId: Long = 1L): Flow<List<MomentCommentEntity>>

    @Query("SELECT * FROM moment_comments WHERE momentId = :momentId ORDER BY createdAt ASC, id ASC")
    suspend fun getComments(momentId: Long): List<MomentCommentEntity>

    @Query("SELECT * FROM moment_likes WHERE momentId IN (SELECT id FROM moments WHERE identityId = :identityId) ORDER BY createdAt ASC")
    fun observeLikes(identityId: Long = 1L): Flow<List<MomentLikeEntity>>

    @Insert
    suspend fun insertMoment(moment: MomentEntity): Long

    @Query("SELECT * FROM moments WHERE id = :id")
    suspend fun getMoment(id: Long): MomentEntity?

    @Query("DELETE FROM moments WHERE id = :id")
    suspend fun deleteMoment(id: Long)

    @Query("DELETE FROM moments WHERE identityId = :identityId")
    suspend fun deleteAllMoments(identityId: Long = 1L)

    @Insert
    suspend fun insertComment(comment: MomentCommentEntity): Long

    @Query("SELECT * FROM moment_comments WHERE id = :id")
    suspend fun getComment(id: Long): MomentCommentEntity?

    @Query("DELETE FROM moment_comments WHERE id = :id")
    suspend fun deleteComment(id: Long)

    @Query("SELECT * FROM moment_likes WHERE momentId = :momentId AND actorType = :actorType AND roleId = :roleId LIMIT 1")
    suspend fun findLike(momentId: Long, actorType: String, roleId: Long): MomentLikeEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLike(like: MomentLikeEntity): Long

    @Query("DELETE FROM moment_likes WHERE momentId = :momentId AND actorType = :actorType AND roleId = :roleId")
    suspend fun deleteLike(momentId: Long, actorType: String, roleId: Long)

    @androidx.room.Transaction
    suspend fun replaceIdentity(identityId: Long, moments: List<MomentEntity>, comments: List<MomentCommentEntity>, likes: List<MomentLikeEntity>) {
        deleteAllMoments(identityId)
        val ids = moments.associate { it.id to insertMoment(it.copy(id = 0L, identityId = identityId)) }
        comments.forEach { c -> ids[c.momentId]?.let { insertComment(c.copy(id = 0L, momentId = it)) } }
        likes.forEach { l -> ids[l.momentId]?.let { insertLike(l.copy(id = 0L, momentId = it)) } }
    }

    // ---- 数据导出 / 导入 / 清除 ----

    @Query("SELECT * FROM moments WHERE identityId = :identityId ORDER BY id ASC")
    suspend fun getAllMoments(identityId: Long = 1L): List<MomentEntity>

    @Query("SELECT * FROM moment_comments WHERE momentId IN (SELECT id FROM moments WHERE identityId = :identityId) ORDER BY id ASC")
    suspend fun getAllComments(identityId: Long = 1L): List<MomentCommentEntity>

    @Query("SELECT * FROM moment_likes WHERE momentId IN (SELECT id FROM moments WHERE identityId = :identityId) ORDER BY id ASC")
    suspend fun getAllLikes(identityId: Long = 1L): List<MomentLikeEntity>

    /** 导入用：保留原 id，便于评论与点赞的外键关系还原。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMomentWithId(moment: MomentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCommentWithId(comment: MomentCommentEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLikeWithId(like: MomentLikeEntity): Long

    @Query("DELETE FROM moment_comments")
    suspend fun deleteAllComments()

    @Query("DELETE FROM moment_likes")
    suspend fun deleteAllLikes()
}

@Dao
interface PromptPresetDao {
    @Query("SELECT * FROM prompt_presets ORDER BY isBuiltin DESC, updatedAt DESC, id ASC")
    fun observeAll(): Flow<List<PromptPresetEntity>>

    @Query("SELECT * FROM prompt_presets ORDER BY isBuiltin DESC, updatedAt DESC, id ASC")
    suspend fun getAll(): List<PromptPresetEntity>

    @Query("SELECT * FROM prompt_presets WHERE id = :id")
    suspend fun getById(id: Long): PromptPresetEntity?

    @Insert
    suspend fun insert(preset: PromptPresetEntity): Long

    @Update
    suspend fun update(preset: PromptPresetEntity)

    @Query("DELETE FROM prompt_presets WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM prompt_presets")
    suspend fun deleteAll()
}

@Dao
interface VoiceConfigDao {
    @Query("SELECT * FROM voice_configs WHERE roleId = :roleId")
    fun observe(roleId: Long): Flow<VoiceConfigEntity?>

    @Query("SELECT * FROM voice_configs WHERE roleId = :roleId")
    suspend fun get(roleId: Long): VoiceConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: VoiceConfigEntity)
}

@Dao
interface IdentityDao {
    @Query("SELECT * FROM user_identities ORDER BY id")
    fun observeAll(): Flow<List<UserIdentityEntity>>
    @Query("SELECT * FROM user_identities WHERE id = :id")
    suspend fun get(id: Long): UserIdentityEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(identity: UserIdentityEntity): Long
    @Update
    suspend fun update(identity: UserIdentityEntity)
}
@Dao
interface ModelCheckDao {
    @Query("SELECT * FROM model_checks")
    fun observeAll(): Flow<List<ModelCheckEntity>>
    @Query("SELECT * FROM model_checks WHERE modelId = :modelId")
    suspend fun get(modelId: Long): ModelCheckEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(check: ModelCheckEntity)
}

@Dao
interface GroupChatDao {
    @Query("SELECT * FROM group_conversations WHERE identityId = :identityId ORDER BY isPinned DESC, updatedAt DESC")
    fun observeConversations(identityId: Long = 1L): Flow<List<GroupConversationEntity>>

    @Query("SELECT * FROM group_conversations WHERE identityId = :identityId ORDER BY isPinned DESC, updatedAt DESC")
    suspend fun getConversations(identityId: Long = 1L): List<GroupConversationEntity>

    @Query("SELECT * FROM group_conversations WHERE id = :id")
    suspend fun getConversation(id: Long): GroupConversationEntity?

    @Query("SELECT * FROM group_conversations WHERE id = :id")
    fun observeConversation(id: Long): Flow<GroupConversationEntity?>

    @Insert
    suspend fun insertConversation(conversation: GroupConversationEntity): Long

    @Query("UPDATE group_conversations SET title = :title, memberIds = :memberIds, replyMode = :replyMode, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateConversationMeta(id: Long, title: String, memberIds: String, replyMode: String, updatedAt: Long)

    @Query("UPDATE group_conversations SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touchConversation(id: Long, updatedAt: Long)

    @Query("UPDATE group_conversations SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("DELETE FROM group_conversations WHERE id = :id")
    suspend fun deleteConversation(id: Long)

    @Query("SELECT * FROM group_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    fun observeMessages(conversationId: Long): Flow<List<GroupMessageEntity>>

    @Query("SELECT * FROM group_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    suspend fun getMessages(conversationId: Long): List<GroupMessageEntity>

    @Insert
    suspend fun insertMessage(message: GroupMessageEntity): Long

    @Update
    suspend fun updateMessage(message: GroupMessageEntity)

    @Query("UPDATE group_messages SET text = :text, isComplete = :complete, isError = :isError, thinking = :thinking, thinkingProvider = :thinkingProvider WHERE id = :id")
    suspend fun updateMessageContent(id: Long, text: String, complete: Boolean, isError: Boolean, thinking: String, thinkingProvider: String)

    @Query("DELETE FROM group_messages WHERE id = :id")
    suspend fun deleteMessage(id: Long)

    @Query("DELETE FROM group_messages WHERE conversationId = :conversationId")
    suspend fun clearMessages(conversationId: Long)

    @Transaction
    suspend fun replaceIdentity(identityId: Long, conversations: List<GroupConversationEntity>, messages: List<GroupMessageEntity>) {
        getConversations(identityId).forEach { deleteConversation(it.id) }
        val idMap = conversations.associate { conv ->
            conv.id to insertConversation(conv.copy(id = 0L, identityId = identityId))
        }
        messages.forEach { msg ->
            idMap[msg.conversationId]?.let { insertMessage(msg.copy(id = 0L, conversationId = it)) }
        }
    }

    // ---- 全量备份导出 / 导入 ----
    @Query("SELECT * FROM group_conversations WHERE identityId = :identityId ORDER BY id ASC")
    suspend fun getAllConversations(identityId: Long = 1L): List<GroupConversationEntity>

    @Query("SELECT * FROM group_messages WHERE conversationId IN (SELECT id FROM group_conversations WHERE identityId = :identityId) ORDER BY id ASC")
    suspend fun getAllMessages(identityId: Long = 1L): List<GroupMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversationWithId(conversation: GroupConversationEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessageWithId(message: GroupMessageEntity): Long

    @Query("DELETE FROM group_messages")
    suspend fun deleteAllMessages()

    @Query("DELETE FROM group_conversations")
    suspend fun deleteAllConversations()
}

@Dao
interface IncomingCallDao {
    @Query("SELECT * FROM incoming_call_plans ORDER BY scheduledAtMillis DESC")
    fun observeAll(): Flow<List<IncomingCallPlanEntity>>

    @Query("SELECT * FROM incoming_call_plans ORDER BY scheduledAtMillis DESC")
    suspend fun getAll(): List<IncomingCallPlanEntity>

    @Query("SELECT * FROM incoming_call_plans WHERE planId = :planId LIMIT 1")
    suspend fun getById(planId: String): IncomingCallPlanEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(plan: IncomingCallPlanEntity)

    @Query("UPDATE incoming_call_plans SET status = :status, updatedAtMillis = :updatedAt, lastFiredAtMillis = :lastFiredAt WHERE planId = :planId")
    suspend fun updateStatus(planId: String, status: String, updatedAt: Long, lastFiredAt: Long)

    @Query("DELETE FROM incoming_call_plans WHERE planId = :planId")
    suspend fun delete(planId: String)

    @Query("DELETE FROM incoming_call_plans WHERE status IN ('answered', 'rejected', 'missed', 'cancelled', 'expired')")
    suspend fun clearTerminal()
}

@Dao
interface ScheduledMessageDao {
    @Query("SELECT * FROM scheduled_messages WHERE identityId = :identityId ORDER BY scheduledAtMillis DESC")
    fun observeAll(identityId: Long): Flow<List<ScheduledMessageEntity>>

    /** 到期任务：pending 直接执行；sending 超过退避时间后可重试。 */
    @Query(
        "SELECT * FROM scheduled_messages WHERE scheduledAtMillis <= :now " +
            "AND status IN ('pending', 'sending') AND nextAttemptAtMillis <= :now " +
            "ORDER BY scheduledAtMillis ASC",
    )
    suspend fun getDue(now: Long): List<ScheduledMessageEntity>

    @Query("SELECT COUNT(*) FROM scheduled_messages WHERE identityId = :identityId AND status = 'pending'")
    suspend fun countPending(identityId: Long): Int

    @Insert
    suspend fun insert(item: ScheduledMessageEntity): Long

    @Query(
        "UPDATE scheduled_messages SET status = :status, sentConversationId = :conversationId, " +
            "errorMessage = :error, lastAttemptAtMillis = :attemptAt, " +
            "nextAttemptAtMillis = :nextAttemptAt, retryCount = :retryCount WHERE id = :id",
    )
    suspend fun updateState(
        id: Long,
        status: String,
        conversationId: Long?,
        error: String,
        attemptAt: Long,
        nextAttemptAt: Long,
        retryCount: Int,
    )

    @Query("UPDATE scheduled_messages SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String)

    @Query("UPDATE scheduled_messages SET status = 'pending', errorMessage = '', nextAttemptAtMillis = :now WHERE id = :id AND status = 'failed'")
    suspend fun requeueFailed(id: Long, now: Long)
}
