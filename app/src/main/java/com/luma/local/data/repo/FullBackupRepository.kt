package com.luma.local.data.repo

import android.content.Context
import android.net.Uri
import com.luma.local.data.backup.BackupFormat
import com.luma.local.data.backup.BackupImportPlanner
import com.luma.local.data.backup.BoundedZipReader
import com.luma.local.data.db.BackupDao
import com.luma.local.data.db.ConversationEntity
import com.luma.local.data.db.GroupConversationEntity
import com.luma.local.data.db.GroupMessageEntity
import com.luma.local.data.db.MemoryEntryEntity
import com.luma.local.data.db.MessageEntity
import com.luma.local.data.db.PromptPresetEntity
import com.luma.local.data.db.RoleEntity
import com.luma.local.data.db.StoryWorldEntity
import com.luma.local.data.db.StoryWorldMemberEntity
import com.luma.local.data.db.UserIdentityEntity
import com.luma.local.data.db.WhisperEntity
import com.luma.local.domain.LumaJson
import com.luma.local.domain.VirtualAgentRecord
import com.luma.local.domain.VirtualAgentTool
import com.luma.local.domain.VirtualDiaryEntry
import com.luma.local.domain.VirtualHeartSample
import com.luma.local.domain.VirtualListing
import com.luma.local.domain.VirtualMemo
import com.luma.local.domain.VirtualMemoCategory
import com.luma.local.domain.VirtualPhoneAIExchange
import com.luma.local.domain.VirtualPhoneBox
import com.luma.local.domain.VirtualPhoneSettings
import com.luma.local.domain.VirtualSmsMessage
import com.luma.local.domain.VirtualSmsThread
import com.luma.local.domain.VirtualWishItem
import com.luma.local.util.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 全量数据 ZIP 导出/导入（对齐 iOS FullBackup）。
 * - 覆盖身份、角色、会话、消息、世界观、记忆、朋友圈、群聊、虚拟手机、非敏感偏好；
 * - 严格排除任何 API Key / 连接密钥（那在 DataStore/钥匙串，从不写入备份）；
 * - 导入语义显式化：默认「合并」（永不删除本地数据，id 冲突自动映射），
 *   「替换」仅在用户显式确认后执行，且核心表在同一事务内先清后写；
 * - 解析/校验（格式、版本、引用完整性、条目数与解压上限）全部在写入之前完成，失败即整体放弃；
 * - ZIP 内保留朋友圈 `data.json` 位置以兼容既有 Moments v2 导入端。
 */
class FullBackupRepository(
    private val context: Context,
    private val backupDao: BackupDao,
    private val virtualPhoneRepository: VirtualPhoneRepository,
) {
    companion object {
        const val SCHEMA = BackupFormat.SCHEMA
        const val VERSION = BackupFormat.VERSION
        const val ENTRY = BackupFormat.ENTRY
    }

    /** 导入前预览（不写数据）：供 UI 展示计数与警告，并让用户选择合并或替换。 */
    data class Preview(
        val version: Int,
        val exportedAt: Long,
        val mode: BackupImportPlanner.Mode,
        val identities: Int,
        val roles: Int,
        val conversations: Int,
        val messages: Int,
        val worlds: Int,
        val memories: Int,
        val whispers: Int,
        val groupConversations: Int,
        val groupMessages: Int,
        val phoneBoxes: Int,
        val remapped: Int,
        val skipped: Int,
        val warnings: List<String>,
    ) {
        val totalItems: Int
            get() = identities + roles + conversations + messages + worlds + memories + whispers +
                groupConversations + groupMessages + phoneBoxes
    }

    data class ImportResult(
        val mode: BackupImportPlanner.Mode,
        val identities: Int,
        val roles: Int,
        val conversations: Int,
        val messages: Int,
        val worlds: Int,
        val memories: Int,
        val whispers: Int,
        val groupConversations: Int,
        val groupMessages: Int,
        val phoneBoxes: Int,
        val remapped: Int,
        val skipped: Int,
        val warnings: List<String>,
    )

    suspend fun exportTo(target: Uri, conversationIds: Set<Long> = emptySet()): Int = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(target, "wt")
            ?: throw IOException(com.luma.local.util.AppLanguage.tr("无法写入导出文件", "Unable to write export file"))
        out.use { writeArchive(it, conversationIds) }
    }

    /** 局域网迁移：把同一份 ZIP 直接写入缓存文件，供迁移发送端提供下载。 */
    suspend fun exportToFile(file: File, conversationIds: Set<Long> = emptySet()): Int = withContext(Dispatchers.IO) {
        file.outputStream().use { writeArchive(it, conversationIds) }
    }

    private suspend fun writeArchive(raw: java.io.OutputStream, conversationIds: Set<Long> = emptySet()): Int {
        val identities = backupDao.identities()
        val roles = backupDao.roles()
        val conversations = backupDao.conversations()
            .filter { conversationIds.isEmpty() || it.id in conversationIds }
        val messages = backupDao.messages()
            .filter { conversationIds.isEmpty() || it.conversationId in conversationIds }
        val worlds = backupDao.worlds()
        val worldMembers = backupDao.worldMembers()
        val whispers = backupDao.whispers()
        val memories = backupDao.memories()
        val presets = backupDao.presets()
        val groupConversations = backupDao.groupConversations()
        val groupMessages = backupDao.groupMessages()
        val phoneSettings = virtualPhoneRepository.loadSettings()

        fun <T> arr(items: List<T>, encode: (T) -> Map<String, Any?>): List<Map<String, Any?>> =
            items.map { encode(it) }

        val root = LumaJson.encodeObject(
            "schema" to SCHEMA,
            "version" to VERSION,
            "exportedAt" to System.currentTimeMillis(),
            "identities" to arr(identities) { mapOf(
                "id" to it.id, "name" to it.name, "avatarUri" to it.avatarUri,
                "bio" to it.bio, "createdAt" to it.createdAt, "updatedAt" to it.updatedAt,
            ) },
            "roles" to arr(roles) { mapOf(
                "id" to it.id, "name" to it.name, "avatarUri" to it.avatarUri,
                "bio" to it.bio,
                "background" to it.background, "personality" to it.personality,
                "languageStyle" to it.languageStyle, "relationships" to it.relationships,
                "worldview" to it.worldview, "systemPrompt" to it.systemPrompt,
                "memory" to it.memory, "greeting" to it.greeting,
                "defaultModelId" to it.defaultModelId, "modelSource" to it.modelSource,
                "cloudProviderId" to it.cloudProviderId, "cloudModel" to it.cloudModel,
                "promptPresetId" to it.promptPresetId, "createdAt" to it.createdAt, "updatedAt" to it.updatedAt,
            ) },
            "conversations" to arr(conversations) { mapOf(
                "id" to it.id, "title" to it.title, "createdAt" to it.createdAt, "updatedAt" to it.updatedAt,
                "roleId" to it.roleId, "identityId" to it.identityId, "isPinned" to it.isPinned, "isUnread" to it.isUnread,
            ) },
            "messages" to arr(messages) { mapOf(
                "id" to it.id, "conversationId" to it.conversationId, "role" to it.role,
                "content" to it.content, "createdAt" to it.createdAt, "isComplete" to it.isComplete,
                "isError" to it.isError, "attachmentUri" to it.attachmentUri,
                "attachmentUris" to it.attachmentUris, "localOnly" to it.localOnly,
                "thinking" to it.thinking, "thinkingProvider" to it.thinkingProvider, "reaction" to it.reaction,
            ) },
            "worlds" to arr(worlds) { mapOf(
                "id" to it.id, "identityId" to it.identityId, "title" to it.title, "description" to it.description,
                "relationsJson" to it.relationsJson, "groupsJson" to it.groupsJson,
            ) },
            "worldMembers" to arr(worldMembers) { mapOf(
                "identityId" to it.identityId, "roleId" to it.roleId, "worldId" to it.worldId,
            ) },
            "whispers" to arr(whispers) { mapOf(
                "id" to it.id, "identityId" to it.identityId, "roleId" to it.roleId,
                "content" to it.content, "createdAt" to it.createdAt,
            ) },
            "memories" to arr(memories) { mapOf(
                "id" to it.id, "identityId" to it.identityId, "worldId" to it.worldId, "roleId" to it.roleId,
                "title" to it.title, "content" to it.content, "source" to it.source,
                "localOnly" to it.localOnly,
                "createdAt" to it.createdAt, "updatedAt" to it.updatedAt,
            ) },
            "presets" to arr(presets) { mapOf(
                "id" to it.id, "title" to it.title, "content" to it.content,
                "isBuiltin" to it.isBuiltin, "createdAt" to it.createdAt, "updatedAt" to it.updatedAt,
            ) },
            "groupConversations" to arr(groupConversations) { mapOf(
                "id" to it.id, "title" to it.title, "memberIds" to it.memberIds, "replyMode" to it.replyMode,
                "identityId" to it.identityId, "isPinned" to it.isPinned, "createdAt" to it.createdAt, "updatedAt" to it.updatedAt,
            ) },
            "groupMessages" to arr(groupMessages) { mapOf(
                "id" to it.id, "conversationId" to it.conversationId, "senderKind" to it.senderKind,
                "personaId" to it.personaId, "speakerName" to it.speakerName, "text" to it.text,
                "createdAt" to it.createdAt, "isComplete" to it.isComplete, "isError" to it.isError,
                "localOnly" to it.localOnly, "mentionedPersonaIds" to it.mentionedPersonaIds,
                "thinking" to it.thinking, "thinkingProvider" to it.thinkingProvider,
            ) },
            // 虚拟手机（按所有身份导出）；注意不含任何真机数据。
            "virtualPhones" to identities.flatMap { id ->
                virtualPhoneRepository.exportAll(id.id).map { box ->
                    mapOf(
                        "identityId" to box.identityId, "roleId" to box.roleId,
                        "smsThreads" to box.smsThreads.map { t -> mapOf(
                            "id" to t.id, "partnerRoleId" to t.partnerRoleId, "partnerName" to t.partnerName,
                            "worldId" to t.worldId, "updatedAt" to t.updatedAt,
                            "messages" to t.messages.map { m -> mapOf(
                                "id" to m.id, "senderRoleId" to m.senderRoleId, "senderName" to m.senderName,
                                "text" to m.text, "createdAt" to m.createdAt, "isIncoming" to m.isIncoming,
                                "isManual" to m.isManual, "writtenToMemory" to m.writtenToMemory,
                            ) },
                        ) },
                        "listings" to box.listings.map { l -> mapOf(
                            "id" to l.id, "title" to l.title, "priceText" to l.priceText,
                            "condition" to l.condition, "story" to l.story, "createdAt" to l.createdAt,
                            "isManual" to l.isManual,
                        ) },
                        "memos" to box.memos.map { m -> mapOf(
                            "id" to m.id, "title" to m.title, "body" to m.body,
                            "category" to m.category.id, "updatedAt" to m.updatedAt, "isPinned" to m.isPinned,
                            "isManual" to m.isManual,
                        ) },
                        "diary" to box.diary.map { d -> mapOf(
                            "id" to d.id, "title" to d.title, "body" to d.body, "mood" to d.mood,
                            "createdAt" to d.createdAt, "isManual" to d.isManual,
                        ) },
                        "heartSamples" to box.heartSamples.map { h -> mapOf(
                            "id" to h.id, "bpm" to h.bpm, "mood" to h.mood, "note" to h.note, "recordedAt" to h.recordedAt,
                        ) },
                        "agentRecords" to box.agentRecords.map { a -> mapOf(
                            "id" to a.id, "tool" to a.tool.id, "text" to a.text, "createdAt" to a.createdAt,
                        ) },
                        "aiExchanges" to box.aiExchanges.map { e -> mapOf(
                            "id" to e.id, "question" to e.question, "answer" to e.answer, "createdAt" to e.createdAt,
                        ) },
                        "wishes" to box.wishes.map { w -> mapOf(
                            "id" to w.id, "title" to w.title, "note" to w.note, "isFulfilled" to w.isFulfilled,
                            "createdAt" to w.createdAt, "fulfilledAt" to w.fulfilledAt, "isGenerated" to w.isGenerated,
                        ) },
                        "lastSmsGeneratedAt" to box.lastSmsGeneratedAt,
                    )
                }
            },
            "virtualPhoneSettings" to LumaJson.encodeObject(
                "allowAutoSmsUpdate" to phoneSettings.allowAutoSmsUpdate,
                "autoSmsCooldownMinutes" to phoneSettings.autoSmsCooldownMinutes,
            ),
            // 非敏感偏好（绝不导出 apiKey / 连接密钥）。
            "preferences" to LumaJson.encodeObject("theme" to "system", "note" to "sensitive keys excluded"),
        )

        ZipOutputStream(raw).use { zip ->
            zip.putNextEntry(ZipEntry(ENTRY))
            zip.write(root.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return identities.size + roles.size + conversations.size + messages.size + groupConversations.size
    }

    /**
     * 导入前的预览：不写任何数据，只解析 + 校验 + 试算落库计划。
     * UI 应当先展示这里的结果，让用户在「合并」与「替换」之间明确选择。
     */
    suspend fun preview(source: Uri, mode: BackupImportPlanner.Mode = BackupImportPlanner.Mode.MERGE): Preview =
        withContext(Dispatchers.IO) {
            val payload = readPayload(source)
            val plan = BackupImportPlanner.plan(payload, mode, snapshot())
            Preview(
                version = payload.version,
                exportedAt = payload.exportedAt,
                mode = mode,
                identities = plan.identities.size,
                roles = plan.roles.size,
                conversations = plan.conversations.size,
                messages = plan.messages.size,
                worlds = plan.worlds.size,
                memories = plan.memories.size,
                whispers = plan.whispers.size,
                groupConversations = plan.groupConversations.size,
                groupMessages = plan.groupMessages.size,
                phoneBoxes = plan.phones.size,
                remapped = plan.remapped,
                skipped = plan.skipped,
                warnings = plan.warnings,
            )
        }

    /**
     * 导入全量备份。
     *
     * - [BackupImportPlanner.Mode.MERGE]（默认）：非破坏合并。备份里的记录 id 与本地冲突时自动分配新 id，
     *   跨表引用同步改写，本地已有数据一条都不删；
     * - [BackupImportPlanner.Mode.REPLACE]：完整替换。核心业务表在单个数据库事务内先清后写；
     *   调用方必须先让用户看到 [preview] 的计数与「替换会删除现有数据」的提示。
     *
     * 任何解析/校验失败都会在任何写入之前抛出，数据保持原样。
     */
    suspend fun importFrom(
        source: Uri,
        mode: BackupImportPlanner.Mode = BackupImportPlanner.Mode.MERGE,
    ): ImportResult = withContext(Dispatchers.IO) {
        val payload = readPayload(source)
        val plan = BackupImportPlanner.plan(payload, mode, snapshot())

        when (mode) {
            BackupImportPlanner.Mode.MERGE -> {
                // 先落虚拟手机：合并模式下每份匣子都落在新 id 的文件名上，不可能覆盖本地既有文件；
                // 即使随后数据库写入失败，也只会多出孤立文件，不会造成数据丢失。
                virtualPhoneRepository.importBoxes(plan.phones)
                backupDao.mergeCore(
                    plan.identities, plan.roles, plan.conversations, plan.messages, plan.worlds,
                    plan.worldMembers, plan.whispers, plan.memories, plan.presets,
                    plan.groupConversations, plan.groupMessages,
                )
            }
            BackupImportPlanner.Mode.REPLACE -> {
                backupDao.replaceCore(
                    plan.identities, plan.roles, plan.conversations, plan.messages, plan.worlds,
                    plan.worldMembers, plan.whispers, plan.memories, plan.presets,
                    plan.groupConversations, plan.groupMessages,
                )
                try {
                    virtualPhoneRepository.replaceBoxes(plan.phones)
                    plan.settings?.let { virtualPhoneRepository.saveSettings(it) }
                } catch (err: IOException) {
                    throw IOException(
                        AppLanguage.tr(
                            "核心数据已替换，但虚拟手机文件写入失败：${err.message}",
                            "Core data replaced, but writing virtual-phone files failed: ${err.message}",
                        ),
                        err,
                    )
                }
            }
        }

        ImportResult(
            mode = mode,
            identities = plan.identities.size,
            roles = plan.roles.size,
            conversations = plan.conversations.size,
            messages = plan.messages.size,
            worlds = plan.worlds.size,
            memories = plan.memories.size,
            whispers = plan.whispers.size,
            groupConversations = plan.groupConversations.size,
            groupMessages = plan.groupMessages.size,
            phoneBoxes = plan.phones.size,
            remapped = plan.remapped,
            skipped = plan.skipped,
            warnings = plan.warnings,
        )
    }

    private suspend fun readPayload(source: Uri): BackupImportPlanner.Payload {
        val input = context.contentResolver.openInputStream(source)
            ?: throw IOException(AppLanguage.tr("无法读取备份文件", "Unable to read backup file"))
        val text = input.use { BoundedZipReader.readEntry(it) }
        return BackupImportPlanner.parse(LumaJson.decodeObject(text))
    }

    /** 本地现状快照：只查 id 与各表最大 id，用于冲突判定与新 id 分配。 */
    private suspend fun snapshot(): BackupImportPlanner.Existing {
        val maxId = listOf(
            backupDao.maxIdentityId(), backupDao.maxRoleId(), backupDao.maxConversationId(),
            backupDao.maxMessageId(), backupDao.maxWorldId(), backupDao.maxWhisperId(),
            backupDao.maxMemoryId(), backupDao.maxPresetId(), backupDao.maxGroupConversationId(),
            backupDao.maxGroupMessageId(),
        ).max()
        return BackupImportPlanner.Existing(
            identityIds = backupDao.identityIds().toSet(),
            roleIds = backupDao.roleIds().toSet(),
            conversationIds = backupDao.conversationIds().toSet(),
            worldIds = backupDao.worldIds().toSet(),
            groupConversationIds = backupDao.groupConversationIds().toSet(),
            presetIds = backupDao.presetIds().toSet(),
            maxId = maxId,
        )
    }
}
