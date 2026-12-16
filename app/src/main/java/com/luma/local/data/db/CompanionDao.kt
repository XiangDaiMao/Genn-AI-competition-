package com.luma.local.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "story_worlds",
    foreignKeys = [ForeignKey(UserIdentityEntity::class, ["id"], ["identityId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("identityId")],
)
data class StoryWorldEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val identityId: Long,
    val title: String,
    val description: String,
    @androidx.room.ColumnInfo(defaultValue = "''") val relationsJson: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val groupsJson: String = "",
)

@Entity(
    tableName = "story_world_members",
    primaryKeys = ["identityId", "roleId"],
    foreignKeys = [
        ForeignKey(StoryWorldEntity::class, ["id"], ["worldId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(RoleEntity::class, ["id"], ["roleId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("worldId"), Index("roleId")],
)
data class StoryWorldMemberEntity(val identityId: Long, val roleId: Long, val worldId: Long)

@Entity(
    tableName = "private_whispers",
    foreignKeys = [
        ForeignKey(UserIdentityEntity::class, ["id"], ["identityId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(RoleEntity::class, ["id"], ["roleId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["identityId", "roleId"]), Index("roleId")],
)
data class WhisperEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val identityId: Long,
    val roleId: Long,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "memory_entries",
    foreignKeys = [
        ForeignKey(UserIdentityEntity::class, ["id"], ["identityId"], onDelete = ForeignKey.CASCADE),
    ],
    // 读取固定为 identityId 过滤 + updatedAt DESC, id DESC 排序；
    // 复合索引前缀已覆盖单列 identityId，不再保留冗余单列索引。
    indices = [
        Index(value = ["identityId", "updatedAt", "id"]),
        Index("roleId"),
        Index("worldId"),
    ],
)
data class MemoryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val identityId: Long,
    val worldId: Long? = null,
    val roleId: Long? = null,
    val title: String = "",
    val content: String,
    val source: String = SOURCE_MANUAL,
    /** 本地专属记忆：勾选后永远不进入云端请求（对齐 iOS MemoryEntry.localOnly）。 */
    @androidx.room.ColumnInfo(defaultValue = "0") val localOnly: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_AUTO = "auto"
    }
}

@Dao
interface CompanionDao {
    @Query("SELECT * FROM story_worlds WHERE identityId = :identityId ORDER BY id DESC")
    fun observeWorlds(identityId: Long): Flow<List<StoryWorldEntity>>

    @Query("SELECT * FROM story_world_members WHERE identityId = :identityId")
    fun observeWorldMembers(identityId: Long): Flow<List<StoryWorldMemberEntity>>

    @Query("SELECT * FROM story_worlds WHERE id = :id AND identityId = :identityId")
    suspend fun getWorld(id: Long, identityId: Long): StoryWorldEntity?

    @Query("SELECT w.* FROM story_worlds w JOIN story_world_members m ON w.id = m.worldId WHERE w.identityId = :identityId AND m.identityId = :identityId AND m.roleId = :roleId")
    suspend fun getWorldForRole(identityId: Long, roleId: Long): StoryWorldEntity?

    @Insert
    suspend fun insertWorld(world: StoryWorldEntity): Long

    @Update
    suspend fun updateWorld(world: StoryWorldEntity)

    @Query("DELETE FROM story_worlds WHERE id = :id AND identityId = :identityId")
    suspend fun deleteWorld(id: Long, identityId: Long)

    @Query("DELETE FROM story_world_members WHERE worldId = :worldId AND identityId = :identityId")
    suspend fun clearWorldMembers(worldId: Long, identityId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putWorldMembers(members: List<StoryWorldMemberEntity>)

    @Query("SELECT * FROM private_whispers WHERE identityId = :identityId AND roleId = :roleId ORDER BY id DESC")
    fun observeWhispers(identityId: Long, roleId: Long): Flow<List<WhisperEntity>>

    @Insert
    suspend fun insertWhisper(whisper: WhisperEntity): Long

    @Query("DELETE FROM private_whispers WHERE id = :id AND identityId = :identityId AND roleId = :roleId")
    suspend fun deleteWhisper(id: Long, identityId: Long, roleId: Long)

    @Query("SELECT * FROM memory_entries WHERE identityId = :identityId ORDER BY updatedAt DESC, id DESC")
    fun observeMemories(identityId: Long): Flow<List<MemoryEntryEntity>>

    @Query("SELECT * FROM memory_entries WHERE identityId = :identityId ORDER BY updatedAt DESC, id DESC")
    suspend fun getMemories(identityId: Long): List<MemoryEntryEntity>

    /**
     * 作用域下推的等价查询：语义与 [com.luma.local.data.repo.MemoryRepository.matchingMemories] 完全一致，
     * 把「roleId 为空或等于当前角色」「worldId 为空或等于当前世界观」交给 SQLite 过滤，
     * 避免每次生成都把该身份的全部记忆读进 JVM 再过滤（记忆量大时是主要开销）。
     * [limit] 传 -1 表示不限制（SQLite 的 LIMIT -1 即无上限）。
     */
    @Query(
        """
        SELECT * FROM memory_entries
        WHERE identityId = :identityId
          AND (roleId IS NULL OR (:roleId > 0 AND roleId = :roleId))
          AND (worldId IS NULL OR (:worldId > 0 AND worldId = :worldId))
          AND (:excludeLocalOnly = 0 OR localOnly = 0)
        ORDER BY updatedAt DESC, id DESC
        LIMIT :limit
        """,
    )
    suspend fun getScopedMemories(
        identityId: Long,
        roleId: Long,
        worldId: Long,
        excludeLocalOnly: Int,
        limit: Int,
    ): List<MemoryEntryEntity>

    @Insert
    suspend fun insertMemory(entry: MemoryEntryEntity): Long

    @Update
    suspend fun updateMemory(entry: MemoryEntryEntity)

    @Query("DELETE FROM memory_entries WHERE id = :id AND identityId = :identityId")
    suspend fun deleteMemory(id: Long, identityId: Long)
}
