package com.luma.local.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/**
 * 全量备份专用 DAO：集中提供各表的整表读取与按原 id 写回，供 FullBackupRepository 使用。
 * 不参与日常业务，仅在导出/导入时调用。
 */
@Dao
interface BackupDao {
    @Query("SELECT * FROM user_identities ORDER BY id") suspend fun identities(): List<UserIdentityEntity>
    @Query("SELECT * FROM roles ORDER BY id") suspend fun roles(): List<RoleEntity>
    @Query("SELECT * FROM conversations ORDER BY id") suspend fun conversations(): List<ConversationEntity>
    @Query("SELECT * FROM messages ORDER BY id") suspend fun messages(): List<MessageEntity>
    @Query("SELECT * FROM story_worlds ORDER BY id") suspend fun worlds(): List<StoryWorldEntity>
    @Query("SELECT * FROM story_world_members ORDER BY identityId, roleId") suspend fun worldMembers(): List<StoryWorldMemberEntity>
    @Query("SELECT * FROM private_whispers ORDER BY id") suspend fun whispers(): List<WhisperEntity>
    @Query("SELECT * FROM memory_entries ORDER BY id") suspend fun memories(): List<MemoryEntryEntity>
    @Query("SELECT * FROM prompt_presets ORDER BY id") suspend fun presets(): List<PromptPresetEntity>
    @Query("SELECT * FROM group_conversations ORDER BY id") suspend fun groupConversations(): List<GroupConversationEntity>
    @Query("SELECT * FROM group_messages ORDER BY id") suspend fun groupMessages(): List<GroupMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertIdentities(items: List<UserIdentityEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertRoles(items: List<RoleEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertConversations(items: List<ConversationEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertMessages(items: List<MessageEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertWorlds(items: List<StoryWorldEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertWorldMembers(items: List<StoryWorldMemberEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertWhispers(items: List<WhisperEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertMemories(items: List<MemoryEntryEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertPresets(items: List<PromptPresetEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertGroupConversations(items: List<GroupConversationEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertGroupMessages(items: List<GroupMessageEntity>)

    // 仅取 id 的轻量查询：合并导入判断 id 冲突时使用，避免把整表内容读进内存。
    @Query("SELECT id FROM user_identities") suspend fun identityIds(): List<Long>
    @Query("SELECT id FROM roles") suspend fun roleIds(): List<Long>
    @Query("SELECT id FROM conversations") suspend fun conversationIds(): List<Long>
    @Query("SELECT id FROM story_worlds") suspend fun worldIds(): List<Long>
    @Query("SELECT id FROM group_conversations") suspend fun groupConversationIds(): List<Long>
    @Query("SELECT id FROM prompt_presets") suspend fun presetIds(): List<Long>

    // 各表当前最大 id：合并导入用来分配不冲突的新 id（避免整表读入内存）。
    @Query("SELECT COALESCE(MAX(id), 0) FROM user_identities") suspend fun maxIdentityId(): Long
    @Query("SELECT COALESCE(MAX(id), 0) FROM roles") suspend fun maxRoleId(): Long
    @Query("SELECT COALESCE(MAX(id), 0) FROM conversations") suspend fun maxConversationId(): Long
    @Query("SELECT COALESCE(MAX(id), 0) FROM messages") suspend fun maxMessageId(): Long
    @Query("SELECT COALESCE(MAX(id), 0) FROM story_worlds") suspend fun maxWorldId(): Long
    @Query("SELECT COALESCE(MAX(id), 0) FROM private_whispers") suspend fun maxWhisperId(): Long
    @Query("SELECT COALESCE(MAX(id), 0) FROM memory_entries") suspend fun maxMemoryId(): Long
    @Query("SELECT COALESCE(MAX(id), 0) FROM prompt_presets") suspend fun maxPresetId(): Long
    @Query("SELECT COALESCE(MAX(id), 0) FROM group_conversations") suspend fun maxGroupConversationId(): Long
    @Query("SELECT COALESCE(MAX(id), 0) FROM group_messages") suspend fun maxGroupMessageId(): Long

    @Query("DELETE FROM roles") suspend fun clearRoles()
    @Query("DELETE FROM user_identities") suspend fun clearIdentities()

    /** 合并导入：只按（已映射过的）id 插入，不删除本地任何数据。 */
    @Transaction
    suspend fun mergeCore(
        identities: List<UserIdentityEntity>, roles: List<RoleEntity>,
        conversations: List<ConversationEntity>, messages: List<MessageEntity>,
        worlds: List<StoryWorldEntity>, worldMembers: List<StoryWorldMemberEntity>,
        whispers: List<WhisperEntity>, memories: List<MemoryEntryEntity>, presets: List<PromptPresetEntity>,
        groupConversations: List<GroupConversationEntity>, groupMessages: List<GroupMessageEntity>,
    ) {
        insertIdentities(identities)
        insertRoles(roles)
        insertWorlds(worlds)
        insertWorldMembers(worldMembers)
        insertConversations(conversations)
        insertMessages(messages)
        insertWhispers(whispers)
        insertMemories(memories)
        insertPresets(presets)
        insertGroupConversations(groupConversations)
        insertGroupMessages(groupMessages)
    }

    /** 完整替换：仅在用户显式选择「替换」时调用，整库核心业务表先清后写（同一事务内）。 */
    @Transaction
    suspend fun replaceCore(
        identities: List<UserIdentityEntity>, roles: List<RoleEntity>,
        conversations: List<ConversationEntity>, messages: List<MessageEntity>,
        worlds: List<StoryWorldEntity>, worldMembers: List<StoryWorldMemberEntity>,
        whispers: List<WhisperEntity>, memories: List<MemoryEntryEntity>, presets: List<PromptPresetEntity>,
        groupConversations: List<GroupConversationEntity>, groupMessages: List<GroupMessageEntity>,
    ) {
        clearMessages(); clearConversations(); clearGroupMessages(); clearGroupConversations()
        clearMemories(); clearWhispers(); clearWorldMembers(); clearWorlds()
        clearRoles(); clearIdentities()
        insertIdentities(identities)
        insertRoles(roles)
        insertWorlds(worlds)
        insertWorldMembers(worldMembers)
        insertConversations(conversations)
        insertMessages(messages)
        insertWhispers(whispers)
        insertMemories(memories)
        insertPresets(presets)
        insertGroupConversations(groupConversations)
        insertGroupMessages(groupMessages)
    }

    @Query("DELETE FROM messages") suspend fun clearMessages()
    @Query("DELETE FROM conversations") suspend fun clearConversations()
    @Query("DELETE FROM group_messages") suspend fun clearGroupMessages()
    @Query("DELETE FROM group_conversations") suspend fun clearGroupConversations()
    @Query("DELETE FROM memory_entries") suspend fun clearMemories()
    @Query("DELETE FROM private_whispers") suspend fun clearWhispers()
    @Query("DELETE FROM story_world_members") suspend fun clearWorldMembers()
    @Query("DELETE FROM story_worlds") suspend fun clearWorlds()

}
