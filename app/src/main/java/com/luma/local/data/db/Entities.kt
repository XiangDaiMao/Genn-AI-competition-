package com.luma.local.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.luma.local.domain.GroupReplyMode

@Entity(tableName = "models")
data class ModelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val displayName: String,
    val fileName: String,
    /** 相对于 filesDir 的路径，例如 models/gemma-4-E4B-it.litertlm */
    val relativePath: String,
    val sizeBytes: Long,
    val importedAt: Long,
    val lastUsedAt: Long = 0L,
    val maxContextTokens: Int = 0,
    val isDynamicContext: Boolean = false,
    val supportsGpu: Boolean = true,
    val supportsVision: Boolean = false,
    val supportsAudio: Boolean = false,
    val minRuntimeVersion: String? = null,
)

/** 每个模型独立的推理配置，与 models 表一对一（以 modelId 为主键）。 */
@Entity(tableName = "model_settings")
data class ModelSettingsEntity(
    @PrimaryKey val modelId: Long,
    val temperature: Float,
    val topP: Float,
    val topK: Int,
    val maxTokens: Int,
    val contextTokens: Int,
    val backend: String,
    val enableThinking: Boolean,
    val systemPrompt: String,
    val updatedAt: Long,
)

@Entity(
    tableName = "conversations",
    indices = [Index("updatedAt"), Index("roleId")],
)
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** 归属的本地角色 id；0 表示未绑定角色的普通对话。 */
    val roleId: Long = 0L,
    @androidx.room.ColumnInfo(defaultValue = "1") val identityId: Long = 1L,
    @androidx.room.ColumnInfo(defaultValue = "0") val isPinned: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "0") val isUnread: Boolean = false,
)

/** 首页聊天列表使用的会话摘要（不映射成表，仅承载查询结果）。 */
data class ConversationSummary(
    val id: Long,
    val title: String,
    val updatedAt: Long,
    val preview: String?,
    val messageCount: Int,
    val roleId: Long = 0L,
    val previewRole: String? = null,
    val isPinned: Boolean = false,
    val isUnread: Boolean = false,
)

/**
 * 本地角色档案。与模型配置分开保存：模型负责生成能力，角色决定人物身份。
 */
@Entity(tableName = "roles")
data class RoleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    /** 本地图片 Uri，空串表示使用默认字母头像。 */
    val avatarUri: String = "",
    /** 一句话简介：角色列表与详情页展示，不进入推理提示词。 */
    val bio: String = "",
    val background: String = "",
    val personality: String = "",
    val languageStyle: String = "",
    val relationships: String = "",
    val worldview: String = "",
    /** 该角色自己的 System Prompt（角色设定）。 */
    val systemPrompt: String = "",
    /** 角色记忆：长期设定/经历，会进入每次推理的系统提示。 */
    val memory: String = "",
    /** 第一句话：进入没有消息的新对话时，角色主动发出的开场白；空表示不发。 */
    val greeting: String = "",
    /** 默认使用的模型 id；0 表示跟随全局选择。 */
    val defaultModelId: Long = 0L,
    @androidx.room.ColumnInfo(defaultValue = "'global'") val modelSource: String = "global",
    @androidx.room.ColumnInfo(defaultValue = "''") val cloudProviderId: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val cloudModel: String = "",
    /** 绑定的提示词预设 id；0 表示不绑定。 */
    val promptPresetId: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/** 可复用的提示词预设。 */
@Entity(tableName = "prompt_presets")
data class PromptPresetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val content: String,
    /** 内置预设以此标记，支持一键恢复默认内容。 */
    val isBuiltin: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Entity(
    tableName = "moments",
    // 朋友圈列表固定按 identityId 过滤、createdAt DESC, id DESC 排序；
    // 单列 createdAt 索引会导致跨身份扫描 + 临时排序，改为复合索引。
    indices = [Index(value = ["identityId", "createdAt", "id"]), Index("roleId")],
)
data class MomentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /** "user" 表示用户本人真实发布，"ai" 表示本地角色虚构生成。 */
    val authorType: String,
    /** authorType 为 ai 时对应的角色 id。 */
    val roleId: Long = 0L,
    val content: String,
    /** 本地图片 Uri，多张以换行分隔。 */
    val imageUris: String = "",
    val createdAt: Long = 0L,
    @androidx.room.ColumnInfo(defaultValue = "1") val identityId: Long = 1L,
    @androidx.room.ColumnInfo(defaultValue = "0") val targetRoleId: Long = 0L,
    /** 动态位置（仅本机保存，不读取 GPS，对齐 iOS 所在位置）。 */
    @androidx.room.ColumnInfo(defaultValue = "''") val locationName: String = "",
    /** 谁可以看：everyone / only_me / selected。 */
    @androidx.room.ColumnInfo(defaultValue = "'everyone'") val visibility: String = VISIBILITY_EVERYONE,
    /** visibility = selected 时可见的角色 id，逗号分隔。 */
    @androidx.room.ColumnInfo(defaultValue = "''") val visibleRoleIds: String = "",
    /** 提醒谁看：发布时 @ 的角色 id，逗号分隔。 */
    @androidx.room.ColumnInfo(defaultValue = "''") val mentionedRoleIds: String = "",
) {
    companion object {
        const val AUTHOR_USER = "user"
        const val AUTHOR_AI = "ai"

        const val VISIBILITY_EVERYONE = "everyone"
        const val VISIBILITY_ONLY_ME = "only_me"
        const val VISIBILITY_SELECTED = "selected"
    }
}

@Entity(
    tableName = "moment_likes",
    foreignKeys = [
        ForeignKey(
            entity = MomentEntity::class,
            parentColumns = ["id"],
            childColumns = ["momentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["momentId", "actorType", "roleId"], unique = true),
        Index("momentId"),
    ],
)
data class MomentLikeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val momentId: Long,
    val actorType: String,
    val roleId: Long = 0L,
    val createdAt: Long = 0L,
)

@Entity(
    tableName = "moment_comments",
    foreignKeys = [
        ForeignKey(
            entity = MomentEntity::class,
            parentColumns = ["id"],
            childColumns = ["momentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("momentId"), Index("createdAt")],
)
data class MomentCommentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val momentId: Long,
    val authorType: String,
    val roleId: Long = 0L,
    val content: String,
    val createdAt: Long = 0L,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversationId"), Index(value = ["conversationId", "createdAt"])],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val conversationId: Long,
    /** "user" 或 "assistant" */
    val role: String,
    val content: String,
    val createdAt: Long,
    val isComplete: Boolean = true,
    val isError: Boolean = false,
    /** 图片附件：应用私有目录内的绝对路径；空串表示没有附件。 */
    val attachmentUri: String = "",
    @androidx.room.ColumnInfo(defaultValue = "0") val localOnly: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "''") val thinking: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val thinkingProvider: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val reaction: String = "",
    /** 由定时消息投递产生的消息记录对应的定时任务 id；0 表示普通消息。用于幂等去重。 */
    @androidx.room.ColumnInfo(defaultValue = "0") val scheduledMessageId: Long = 0L,
    /** 多图附件路径（换行分隔）；空串时回退到 `attachmentUri`，兼容 v18 及旧备份。 */
    @androidx.room.ColumnInfo(defaultValue = "''") val attachmentUris: String = "",
) {
    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
    }
}

/**
 * 语音对话配置：每个角色一套声线（TTS 音色 / 语速 / 音调），roleId = 0 表示全局默认。
 * 离线语音（系统端上 STT + 系统 TTS）不引入任何联网服务。
 */
@Entity(tableName = "voice_configs")
data class VoiceConfigEntity(
    @PrimaryKey val roleId: Long,
    /** 系统 TTS 的 voice name；空字符串表示使用引擎默认音色。 */
    val ttsVoiceName: String = "",
    val speechRate: Float = 1.0f,
    val pitch: Float = 1.0f,
    /** 语音对话中收到回复后是否自动播报。 */
    val autoSpeak: Boolean = true,
    val sttLanguage: String = "zh-CN",
    val updatedAt: Long = 0L,
)

@Entity(tableName = "user_identities")
data class UserIdentityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val avatarUri: String = "",
    val bio: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    companion object {
        const val NOTICE = "并非实际更换 AI 的操作账号，仅更换与 AI 对话的身份账号"
        val DEFAULT = UserIdentityEntity(id = 1L, name = "我")
    }
}

@Entity(tableName = "model_checks")
data class ModelCheckEntity(
    @PrimaryKey val modelId: Long,
    val status: String,
    val detail: String,
    val checkedAt: Long,
)

/** 多角色 AI 群聊会话（按身份隔离），对齐 iOS GroupConversation。 */
@Entity(
    tableName = "group_conversations",
    indices = [Index("identityId"), Index("updatedAt")],
)
data class GroupConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    /** 参与角色 id，用逗号分隔；归一化后 2..8 人。 */
    val memberIds: String,
    /** "sequential" 或 "targeted"。 */
    val replyMode: String = GroupReplyMode.SEQUENTIAL.id,
    @androidx.room.ColumnInfo(defaultValue = "1") val identityId: Long = 1L,
    @androidx.room.ColumnInfo(defaultValue = "0") val isPinned: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/** 群聊消息，外键级联到所属群会话。 */
@Entity(
    tableName = "group_messages",
    foreignKeys = [
        ForeignKey(
            entity = GroupConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversationId"), Index(value = ["conversationId", "createdAt"])],
)
data class GroupMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val conversationId: Long,
    /** "user" 或 "persona"。 */
    val senderKind: String,
    /** 角色发言时对应的角色 id；用户消息为 null。 */
    val personaId: Long? = null,
    val speakerName: String = "",
    val text: String,
    val createdAt: Long = 0L,
    val isComplete: Boolean = true,
    val isError: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "0") val localOnly: Boolean = false,
    /** @提及的角色 id，逗号分隔。 */
    val mentionedPersonaIds: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val thinking: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val thinkingProvider: String = "",
) {
    companion object {
        const val SENDER_USER = "user"
        const val SENDER_PERSONA = "persona"
    }
}

/**
 * 定时消息（对齐 iOS `ScheduledRoleMessage`）。
 *
 * 按身份隔离；`status` 取值 pending / sending / sent / cancelled / failed。
 * 到点后由 [com.luma.local.data.repo.ScheduledMessageRepository] 投递到角色会话，
 * 并写入 `messages.scheduledMessageId` 保证重试不重复落库。
 */
@Entity(
    tableName = "scheduled_messages",
    // 调度轮询固定按 status + scheduledAtMillis 范围过滤、再校验 nextAttemptAtMillis；
    // 复合索引把「扫全部 pending 再排序」降为窄范围扫描 + 少量排序。
    indices = [
        Index("identityId"),
        Index("roleId"),
        Index("status"),
        Index("scheduledAtMillis"),
        Index(value = ["status", "scheduledAtMillis", "nextAttemptAtMillis"]),
    ],
)
data class ScheduledMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val identityId: Long,
    val roleId: Long,
    val text: String,
    val scheduledAtMillis: Long,
    val createdAtMillis: Long,
    val status: String,
    val sentConversationId: Long? = null,
    val errorMessage: String = "",
    val lastAttemptAtMillis: Long = 0L,
    val nextAttemptAtMillis: Long = 0L,
    val retryCount: Int = 0,
) {
    companion object {
        const val STATUS_PENDING = "pending"
        const val STATUS_SENDING = "sending"
        const val STATUS_SENT = "sent"
        const val STATUS_CANCELLED = "cancelled"
        const val STATUS_FAILED = "failed"
    }
}

/** AI 主动来电计划表（对齐 iOS IncomingCallPlan）。 */
@Entity(
    tableName = "incoming_call_plans",
    indices = [Index("roleId"), Index("status"), Index("scheduledAtMillis")],
)
data class IncomingCallPlanEntity(
    @PrimaryKey val planId: String,
    val roleId: Long,
    val conversationId: Long? = null,
    val scheduledAtMillis: Long,
    val timezoneId: String,
    val status: String,
    val reason: String = "",
    val source: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val lastFiredAtMillis: Long = 0L,
)
