package com.luma.local.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ModelEntity::class,
        ModelSettingsEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        RoleEntity::class,
        PromptPresetEntity::class,
        MomentEntity::class,
        MomentLikeEntity::class,
        MomentCommentEntity::class,
        VoiceConfigEntity::class,
        UserIdentityEntity::class,
        ModelCheckEntity::class,
        StoryWorldEntity::class,
        StoryWorldMemberEntity::class,
        WhisperEntity::class,
        MemoryEntryEntity::class,
        GroupConversationEntity::class,
        GroupMessageEntity::class,
        IncomingCallPlanEntity::class,
        ScheduledMessageEntity::class,
    ],
    version = 19,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun modelSettingsDao(): ModelSettingsDao
    abstract fun chatDao(): ChatDao
    abstract fun roleDao(): RoleDao
    abstract fun promptPresetDao(): PromptPresetDao
    abstract fun momentDao(): MomentDao
    abstract fun voiceConfigDao(): VoiceConfigDao

    abstract fun identityDao(): IdentityDao
    abstract fun modelCheckDao(): ModelCheckDao
    abstract fun companionDao(): CompanionDao
    abstract fun groupChatDao(): GroupChatDao
    abstract fun backupDao(): BackupDao
    abstract fun incomingCallDao(): IncomingCallDao
    abstract fun scheduledMessageDao(): ScheduledMessageDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /** v1 → v2：新增模型独立配置表，现有会话与消息保持不变。 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `model_settings` (
                        `modelId` INTEGER NOT NULL,
                        `temperature` REAL NOT NULL,
                        `topP` REAL NOT NULL,
                        `topK` INTEGER NOT NULL,
                        `maxTokens` INTEGER NOT NULL,
                        `contextTokens` INTEGER NOT NULL,
                        `backend` TEXT NOT NULL,
                        `enableThinking` INTEGER NOT NULL,
                        `systemPrompt` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`modelId`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /** v2 → v3：新增角色档案与提示词预设，会话增加 roleId；既有聊天记录全部保留。 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `roles` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `avatarUri` TEXT NOT NULL,
                        `background` TEXT NOT NULL,
                        `personality` TEXT NOT NULL,
                        `languageStyle` TEXT NOT NULL,
                        `relationships` TEXT NOT NULL,
                        `worldview` TEXT NOT NULL,
                        `systemPrompt` TEXT NOT NULL,
                        `memory` TEXT NOT NULL,
                        `defaultModelId` INTEGER NOT NULL,
                        `promptPresetId` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `prompt_presets` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `isBuiltin` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `roleId` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversations_roleId` ON `conversations` (`roleId`)")
            }
        }

        /** v3 → v4：新增本地朋友圈（动态/点赞/评论），聊天与角色数据保持不变。 */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `moments` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `authorType` TEXT NOT NULL,
                        `roleId` INTEGER NOT NULL,
                        `content` TEXT NOT NULL,
                        `imageUris` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_moments_createdAt` ON `moments` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_moments_roleId` ON `moments` (`roleId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `moment_likes` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `momentId` INTEGER NOT NULL,
                        `actorType` TEXT NOT NULL,
                        `roleId` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        FOREIGN KEY(`momentId`) REFERENCES `moments`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_moment_likes_momentId_actorType_roleId` " +
                        "ON `moment_likes` (`momentId`, `actorType`, `roleId`)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_moment_likes_momentId` ON `moment_likes` (`momentId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `moment_comments` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `momentId` INTEGER NOT NULL,
                        `authorType` TEXT NOT NULL,
                        `roleId` INTEGER NOT NULL,
                        `content` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        FOREIGN KEY(`momentId`) REFERENCES `moments`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_moment_comments_momentId` ON `moment_comments` (`momentId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_moment_comments_createdAt` ON `moment_comments` (`createdAt`)")
            }
        }

        /** v4 → v5：新增语音配置表（每角色声线 + 全局默认），既有数据全部保留。 */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `voice_configs` (
                        `roleId` INTEGER NOT NULL,
                        `ttsVoiceName` TEXT NOT NULL,
                        `speechRate` REAL NOT NULL,
                        `pitch` REAL NOT NULL,
                        `autoSpeak` INTEGER NOT NULL,
                        `sttLanguage` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`roleId`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /** v5 → v6：消息表新增图片附件列，既有聊天记录全部保留。 */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `attachmentUri` TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v6 → v7：角色表新增「第一句话」列，既有角色数据全部保留。 */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `roles` ADD COLUMN `greeting` TEXT NOT NULL DEFAULT ''")
            }
        }

        internal val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `user_identities` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `avatarUri` TEXT NOT NULL, `bio` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)")
                db.execSQL("INSERT OR IGNORE INTO `user_identities` VALUES (1, '我', '', '', 0, 0)")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `identityId` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `moments` ADD COLUMN `identityId` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `moments` ADD COLUMN `targetRoleId` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE IF NOT EXISTS `model_checks` (`modelId` INTEGER NOT NULL, `status` TEXT NOT NULL, `detail` TEXT NOT NULL, `checkedAt` INTEGER NOT NULL, PRIMARY KEY(`modelId`))")
            }
        }

        internal val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `roles` ADD COLUMN `modelSource` TEXT NOT NULL DEFAULT 'global'")
                db.execSQL("ALTER TABLE `roles` ADD COLUMN `cloudProviderId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `roles` ADD COLUMN `cloudModel` TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE `roles` SET `modelSource` = 'local' WHERE `defaultModelId` > 0")
            }
        }

        internal val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN localOnly INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE IF NOT EXISTS story_worlds (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, identityId INTEGER NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, FOREIGN KEY(identityId) REFERENCES user_identities(id) ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_story_worlds_identityId ON story_worlds(identityId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS story_world_members (identityId INTEGER NOT NULL, roleId INTEGER NOT NULL, worldId INTEGER NOT NULL, PRIMARY KEY(identityId, roleId), FOREIGN KEY(worldId) REFERENCES story_worlds(id) ON DELETE CASCADE, FOREIGN KEY(roleId) REFERENCES roles(id) ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_story_world_members_worldId ON story_world_members(worldId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_story_world_members_roleId ON story_world_members(roleId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS private_whispers (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, identityId INTEGER NOT NULL, roleId INTEGER NOT NULL, content TEXT NOT NULL, createdAt INTEGER NOT NULL, FOREIGN KEY(identityId) REFERENCES user_identities(id) ON DELETE CASCADE, FOREIGN KEY(roleId) REFERENCES roles(id) ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_private_whispers_identityId_roleId ON private_whispers(identityId, roleId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_private_whispers_roleId ON private_whispers(roleId)")
            }
        }

        internal val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversations ADD COLUMN isUnread INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN thinking TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE messages ADD COLUMN thinkingProvider TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE messages ADD COLUMN reaction TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memory_entries` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `identityId` INTEGER NOT NULL,
                        `worldId` INTEGER,
                        `roleId` INTEGER,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        FOREIGN KEY(`identityId`) REFERENCES `user_identities`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_entries_identityId` ON `memory_entries` (`identityId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_entries_roleId` ON `memory_entries` (`roleId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_entries_worldId` ON `memory_entries` (`worldId`)")
            }
        }

        /** v11 → v12：新增多角色群聊会话与消息表，既有聊天/记忆/朋友圈数据全部保留。 */
        internal val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `group_conversations` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `memberIds` TEXT NOT NULL,
                        `replyMode` TEXT NOT NULL DEFAULT 'sequential',
                        `identityId` INTEGER NOT NULL DEFAULT 1,
                        `isPinned` INTEGER NOT NULL DEFAULT 0,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_conversations_identityId` ON `group_conversations` (`identityId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_conversations_updatedAt` ON `group_conversations` (`updatedAt`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `group_messages` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `conversationId` INTEGER NOT NULL,
                        `senderKind` TEXT NOT NULL,
                        `personaId` INTEGER,
                        `speakerName` TEXT NOT NULL DEFAULT '',
                        `text` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `isComplete` INTEGER NOT NULL DEFAULT 1,
                        `isError` INTEGER NOT NULL DEFAULT 0,
                        `localOnly` INTEGER NOT NULL DEFAULT 0,
                        `mentionedPersonaIds` TEXT NOT NULL DEFAULT '',
                        `thinking` TEXT NOT NULL DEFAULT '',
                        `thinkingProvider` TEXT NOT NULL DEFAULT '',
                        FOREIGN KEY(`conversationId`) REFERENCES `group_conversations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_messages_conversationId` ON `group_messages` (`conversationId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_messages_conversationId_createdAt` ON `group_messages` (`conversationId`, `createdAt`)")
            }
        }

        /** v12 → v13：新增 AI 主动来电计划表，并为世界观表补齐角色关系/群组 JSON 列。 */
        internal val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `incoming_call_plans` (
                        `planId` TEXT NOT NULL,
                        `roleId` INTEGER NOT NULL,
                        `conversationId` INTEGER,
                        `scheduledAtMillis` INTEGER NOT NULL,
                        `timezoneId` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `reason` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL,
                        `lastFiredAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`planId`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_incoming_call_plans_roleId` ON `incoming_call_plans` (`roleId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_incoming_call_plans_status` ON `incoming_call_plans` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_incoming_call_plans_scheduledAtMillis` ON `incoming_call_plans` (`scheduledAtMillis`)")
                db.execSQL("ALTER TABLE `story_worlds` ADD COLUMN `relationsJson` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `story_worlds` ADD COLUMN `groupsJson` TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v13 → v14：新增定时消息表，并为消息补充定时任务幂等列。 */
        internal val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `scheduled_messages` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `identityId` INTEGER NOT NULL,
                        `roleId` INTEGER NOT NULL,
                        `text` TEXT NOT NULL,
                        `scheduledAtMillis` INTEGER NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `sentConversationId` INTEGER,
                        `errorMessage` TEXT NOT NULL DEFAULT '',
                        `lastAttemptAtMillis` INTEGER NOT NULL DEFAULT 0,
                        `nextAttemptAtMillis` INTEGER NOT NULL DEFAULT 0,
                        `retryCount` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_scheduled_messages_identityId` ON `scheduled_messages` (`identityId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_scheduled_messages_roleId` ON `scheduled_messages` (`roleId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_scheduled_messages_status` ON `scheduled_messages` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_scheduled_messages_scheduledAtMillis` ON `scheduled_messages` (`scheduledAtMillis`)")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `scheduledMessageId` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v14 → v15：朋友圈补齐位置、可见范围与提醒谁看（对齐 iOS MomentComposer）。 */
        internal val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `moments` ADD COLUMN `locationName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `moments` ADD COLUMN `visibility` TEXT NOT NULL DEFAULT 'everyone'")
                db.execSQL("ALTER TABLE `moments` ADD COLUMN `visibleRoleIds` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `moments` ADD COLUMN `mentionedRoleIds` TEXT NOT NULL DEFAULT ''")
            }
        }

        /** v15 → v16：角色补齐「简介」，对齐 iOS PersonaEditor。 */
        /** v16 → v17：记忆新增 localOnly 标记（本地专属记忆永不出网），存量记忆默认不标记。 */
        internal val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE memory_entries ADD COLUMN localOnly INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v17 → v18：只补索引、不改表结构与数据，用于支撑高频列表读取：
         * - 记忆：identityId 过滤 + updatedAt DESC, id DESC；
         * - 朋友圈：identityId 过滤 + createdAt DESC, id DESC；
         * - 定时消息：status + scheduledAtMillis 范围 + nextAttemptAtMillis 校验。
         * 被复合索引前缀覆盖的单列索引一并移除，避免同一列重复维护写入成本。
         */
        internal val MEMORY_IDENTITY_UPDATED_INDEX =
            "index_memory_entries_identityId_updatedAt_id"
        internal val MOMENTS_IDENTITY_CREATED_INDEX =
            "index_moments_identityId_createdAt_id"
        internal val SCHEDULED_STATUS_TIME_INDEX =
            "index_scheduled_messages_status_scheduledAtMillis_nextAttemptAtMillis"

        /**
         * v17 → v18 的全部 SQL 语句。
         *
         * 抽成常量列表是为了让同一份语句既能在设备上执行，也能在 JVM 上用 sqlite-jdbc
         * 对着导出的 schemas/17.json 真跑一遍（见 Migration17To18Test），
         * 避免「迁移 SQL 只写在 Migration 里、只能等设备才能验证」。
         */
        internal val MIGRATION_17_18_STATEMENTS: List<String> = listOf(
            "CREATE INDEX IF NOT EXISTS `$MEMORY_IDENTITY_UPDATED_INDEX` " +
                "ON `memory_entries` (`identityId`, `updatedAt`, `id`)",
            "DROP INDEX IF EXISTS `index_memory_entries_identityId`",
            "CREATE INDEX IF NOT EXISTS `$MOMENTS_IDENTITY_CREATED_INDEX` " +
                "ON `moments` (`identityId`, `createdAt`, `id`)",
            "DROP INDEX IF EXISTS `index_moments_createdAt`",
            "CREATE INDEX IF NOT EXISTS `$SCHEDULED_STATUS_TIME_INDEX` " +
                "ON `scheduled_messages` (`status`, `scheduledAtMillis`, `nextAttemptAtMillis`)",
        )

        /** v18 → v19：单图附件扩展为多图路径；旧数据保留并由读取层回退到 attachmentUri。 */
        internal val MIGRATION_18_19_STATEMENTS: List<String> = listOf(
            "ALTER TABLE `messages` ADD COLUMN `attachmentUris` TEXT NOT NULL DEFAULT ''",
        )

        internal val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_18_19_STATEMENTS.forEach(db::execSQL)
            }
        }

        internal val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_17_18_STATEMENTS.forEach(db::execSQL)
            }
        }

        internal val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `roles` ADD COLUMN `bio` TEXT NOT NULL DEFAULT ''")
            }
        }

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "luma_local.db",
                )
                    .addMigrations(MIGRATION_18_19, MIGRATION_17_18, MIGRATION_16_17, MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16)
                    .build()
                    .also { instance = it }
            }
    }
}
