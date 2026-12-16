package com.luma.local.data.backup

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

/** 全量备份包的格式常量（供导出端与导入端共用）。 */
object BackupFormat {
    const val SCHEMA = "luma.full_backup"
    const val VERSION = 1
    const val ENTRY = "full_backup.json"

    /** 单个 ZIP 条目解压后的上限：64 MiB。 */
    const val MAX_ENTRY_BYTES = 64L * 1024 * 1024

    /** 整个 ZIP 允许的最大条目数（避免构造出的海量小条目拖死解压）。 */
    const val MAX_ENTRIES = 256
}

/** 备份文件本身不合法（结构 / 版本 / 越界），属于硬失败：必须整体放弃、不写任何数据。 */
class BackupFormatException(message: String) : IllegalArgumentException(message)

/** 有界读取：只按需解压目标条目，其余条目跳过，绝不把整包读进内存。 */
object BoundedZipReader {
    fun readEntry(
        input: java.io.InputStream,
        entryName: String = BackupFormat.ENTRY,
        maxBytes: Long = BackupFormat.MAX_ENTRY_BYTES,
        maxEntries: Int = BackupFormat.MAX_ENTRIES,
    ): String {
        java.util.zip.ZipInputStream(input).use { zip ->
            var index = 0
            while (true) {
                val entry = zip.nextEntry
                    ?: break
                index++
                if (index > maxEntries) {
                    throw BackupFormatException(
                        AppLanguage.tr(
                            "备份包条目过多（上限 $maxEntries），已拒绝导入",
                            "Backup archive has too many entries (limit $maxEntries)",
                        ),
                    )
                }
                if (entry.name == entryName) {
                    if (entry.size > maxBytes) {
                        throw BackupFormatException(
                            AppLanguage.tr(
                                "备份条目过大（${entry.size} 字节，上限 ${maxBytes}）",
                                "Backup entry too large (${entry.size} bytes, limit $maxBytes)",
                            ),
                        )
                    }
                    return readBounded(zip, maxBytes)
                }
                zip.closeEntry()
            }
        }
        throw BackupFormatException(
            AppLanguage.tr("备份文件缺少 $entryName", "Backup file is missing $entryName"),
        )
    }

    private fun readBounded(zip: java.util.zip.ZipInputStream, maxBytes: Long): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = zip.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw BackupFormatException(
                    AppLanguage.tr(
                        "备份内容解压后超出上限（${maxBytes} 字节）",
                        "Backup content exceeds the ${maxBytes}-byte limit after decompression",
                    ),
                )
            }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

/**
 * 备份导入的纯逻辑层：解析 → 校验 → 生成可落库的实体计划（含 ID 映射）。
 *
 * 语义：
 * - [Mode.MERGE]（默认，非破坏）：不删除本地任何数据；备份里的实体若 id 与本地冲突则分配新 id，
 *   并把跨表引用（会话→角色、消息→会话、成员/私语/记忆中的人与世界观等）一并改写；
 * - [Mode.REPLACE]（破坏，需要用户显式确认）：清空核心业务表后按备份原 id 写回；
 *   校验失败的引用会跳过并计入报告，不会静默丢数据。
 */
object BackupImportPlanner {

    enum class Mode { MERGE, REPLACE }

    /** 导入前本地已有的 id 集合，用于判定冲突与分配新 id。 */
    data class Existing(
        val identityIds: Set<Long> = emptySet(),
        val roleIds: Set<Long> = emptySet(),
        val conversationIds: Set<Long> = emptySet(),
        val worldIds: Set<Long> = emptySet(),
        val groupConversationIds: Set<Long> = emptySet(),
        val presetIds: Set<Long> = emptySet(),
        val maxId: Long = 0L,
    )

    data class Payload(
        val version: Int,
        val exportedAt: Long,
        val identities: List<UserIdentityEntity>,
        val roles: List<RoleEntity>,
        val conversations: List<ConversationEntity>,
        val messages: List<MessageEntity>,
        val worlds: List<StoryWorldEntity>,
        val worldMembers: List<StoryWorldMemberEntity>,
        val whispers: List<WhisperEntity>,
        val memories: List<MemoryEntryEntity>,
        val presets: List<PromptPresetEntity>,
        val groupConversations: List<GroupConversationEntity>,
        val groupMessages: List<GroupMessageEntity>,
        val phones: List<VirtualPhoneBox>,
        val settings: VirtualPhoneSettings?,
    ) {
        val isEmpty: Boolean
            get() = identities.isEmpty() && roles.isEmpty() && conversations.isEmpty() &&
                messages.isEmpty() && worlds.isEmpty() && memories.isEmpty() && phones.isEmpty()
    }

    /** 落库计划。REPLACE 模式下调用方应先清表再写入；MERGE 模式只做插入。 */
    data class Plan(
        val mode: Mode,
        val identities: List<UserIdentityEntity>,
        val roles: List<RoleEntity>,
        val conversations: List<ConversationEntity>,
        val messages: List<MessageEntity>,
        val worlds: List<StoryWorldEntity>,
        val worldMembers: List<StoryWorldMemberEntity>,
        val whispers: List<WhisperEntity>,
        val memories: List<MemoryEntryEntity>,
        val presets: List<PromptPresetEntity>,
        val groupConversations: List<GroupConversationEntity>,
        val groupMessages: List<GroupMessageEntity>,
        val phones: List<VirtualPhoneBox>,
        val settings: VirtualPhoneSettings?,
        val remapped: Int,
        val skipped: Int,
        val warnings: List<String>,
    )

    // ---------------------------------------------------------------- 解析

    fun parse(root: Map<*, *>): Payload {
        val schema = LumaJson.string(root["schema"])
        if (schema != BackupFormat.SCHEMA) {
            throw BackupFormatException(
                AppLanguage.tr("不是 Luma 全量备份文件", "Not a Luma full backup file"),
            )
        }
        val version = LumaJson.int(root["version"], 0)
        if (version <= 0) {
            throw BackupFormatException(
                AppLanguage.tr("备份文件缺少版本号，可能已损坏", "Backup has no version field; the file may be corrupted"),
            )
        }
        if (version > BackupFormat.VERSION) {
            throw BackupFormatException(
                AppLanguage.tr(
                    "备份版本 $version 高于当前应用支持的 ${BackupFormat.VERSION}，请先升级应用",
                    "Backup version $version is newer than the supported ${BackupFormat.VERSION}; update the app first",
                ),
            )
        }

        fun arr(key: String): List<Map<*, *>> {
            val raw: List<*> = when (val v = root[key]) {
                is List<*> -> v
                is String -> try { LumaJson.decodeArray(v) } catch (_: Throwable) { emptyList<Any?>() }
                else -> emptyList<Any?>()
            }
            return raw.mapNotNull { it as? Map<*, *> }
        }

        val identities = arr("identities").map { m -> UserIdentityEntity(
            LumaJson.long(m["id"]), LumaJson.string(m["name"]), LumaJson.string(m["avatarUri"]),
            LumaJson.string(m["bio"]), LumaJson.long(m["createdAt"]), LumaJson.long(m["updatedAt"]),
        ) }
        if (identities.isEmpty()) {
            throw BackupFormatException(
                AppLanguage.tr("备份中没有任何身份，无法导入", "Backup contains no identity; cannot import"),
            )
        }
        val roles = arr("roles").map { m -> RoleEntity(
            id = LumaJson.long(m["id"]), name = LumaJson.string(m["name"]),
            avatarUri = LumaJson.string(m["avatarUri"]), bio = LumaJson.string(m["bio"]),
            background = LumaJson.string(m["background"]),
            personality = LumaJson.string(m["personality"]), languageStyle = LumaJson.string(m["languageStyle"]),
            relationships = LumaJson.string(m["relationships"]), worldview = LumaJson.string(m["worldview"]),
            systemPrompt = LumaJson.string(m["systemPrompt"]), memory = LumaJson.string(m["memory"]),
            greeting = LumaJson.string(m["greeting"]), defaultModelId = LumaJson.long(m["defaultModelId"]),
            modelSource = LumaJson.string(m["modelSource"], "global"),
            cloudProviderId = LumaJson.string(m["cloudProviderId"]), cloudModel = LumaJson.string(m["cloudModel"]),
            promptPresetId = LumaJson.long(m["promptPresetId"]),
            createdAt = LumaJson.long(m["createdAt"]), updatedAt = LumaJson.long(m["updatedAt"]),
        ) }
        val conversations = arr("conversations").map { m -> ConversationEntity(
            id = LumaJson.long(m["id"]), title = LumaJson.string(m["title"]),
            createdAt = LumaJson.long(m["createdAt"]), updatedAt = LumaJson.long(m["updatedAt"]),
            roleId = LumaJson.long(m["roleId"]), identityId = LumaJson.long(m["identityId"], 1L),
            isPinned = m["isPinned"] as? Boolean ?: false, isUnread = m["isUnread"] as? Boolean ?: false,
        ) }
        val messages = arr("messages").map { m -> MessageEntity(
            id = LumaJson.long(m["id"]), conversationId = LumaJson.long(m["conversationId"]),
            role = LumaJson.string(m["role"]), content = LumaJson.string(m["content"]),
            createdAt = LumaJson.long(m["createdAt"]), isComplete = m["isComplete"] as? Boolean ?: true,
            isError = m["isError"] as? Boolean ?: false, attachmentUri = LumaJson.string(m["attachmentUri"]),
            attachmentUris = LumaJson.string(m["attachmentUris"]).ifBlank { LumaJson.string(m["attachmentUri"]) },
            localOnly = m["localOnly"] as? Boolean ?: false, thinking = LumaJson.string(m["thinking"]),
            thinkingProvider = LumaJson.string(m["thinkingProvider"]), reaction = LumaJson.string(m["reaction"]),
        ) }
        val worlds = arr("worlds").map { m -> StoryWorldEntity(
            id = LumaJson.long(m["id"]), identityId = LumaJson.long(m["identityId"]),
            title = LumaJson.string(m["title"]), description = LumaJson.string(m["description"]),
            relationsJson = LumaJson.string(m["relationsJson"]), groupsJson = LumaJson.string(m["groupsJson"]),
        ) }
        val worldMembers = arr("worldMembers").map { m -> StoryWorldMemberEntity(
            LumaJson.long(m["identityId"]), LumaJson.long(m["roleId"]), LumaJson.long(m["worldId"]),
        ) }
        val whispers = arr("whispers").map { m -> WhisperEntity(
            LumaJson.long(m["id"]), LumaJson.long(m["identityId"]), LumaJson.long(m["roleId"]),
            LumaJson.string(m["content"]), LumaJson.long(m["createdAt"]),
        ) }
        val memories = arr("memories").map { m -> MemoryEntryEntity(
            id = LumaJson.long(m["id"]), identityId = LumaJson.long(m["identityId"]),
            worldId = (m["worldId"] as? Number)?.toLong(), roleId = (m["roleId"] as? Number)?.toLong(),
            title = LumaJson.string(m["title"]), content = LumaJson.string(m["content"]),
            source = LumaJson.string(m["source"], "manual"),
            localOnly = m["localOnly"] as? Boolean ?: false,
            createdAt = LumaJson.long(m["createdAt"]), updatedAt = LumaJson.long(m["updatedAt"]),
        ) }
        val presets = arr("presets").map { m -> PromptPresetEntity(
            id = LumaJson.long(m["id"]), title = LumaJson.string(m["title"]), content = LumaJson.string(m["content"]),
            isBuiltin = m["isBuiltin"] as? Boolean ?: false,
            createdAt = LumaJson.long(m["createdAt"]), updatedAt = LumaJson.long(m["updatedAt"]),
        ) }
        val groupConversations = arr("groupConversations").map { m -> GroupConversationEntity(
            id = LumaJson.long(m["id"]), title = LumaJson.string(m["title"]),
            memberIds = LumaJson.string(m["memberIds"]), replyMode = LumaJson.string(m["replyMode"], "sequential"),
            identityId = LumaJson.long(m["identityId"], 1L), isPinned = m["isPinned"] as? Boolean ?: false,
            createdAt = LumaJson.long(m["createdAt"]), updatedAt = LumaJson.long(m["updatedAt"]),
        ) }
        val groupMessages = arr("groupMessages").map { m -> GroupMessageEntity(
            id = LumaJson.long(m["id"]), conversationId = LumaJson.long(m["conversationId"]),
            senderKind = LumaJson.string(m["senderKind"], "user"),
            personaId = (m["personaId"] as? Number)?.toLong(), speakerName = LumaJson.string(m["speakerName"]),
            text = LumaJson.string(m["text"]), createdAt = LumaJson.long(m["createdAt"]),
            isComplete = m["isComplete"] as? Boolean ?: true, isError = m["isError"] as? Boolean ?: false,
            localOnly = m["localOnly"] as? Boolean ?: false, mentionedPersonaIds = LumaJson.string(m["mentionedPersonaIds"]),
            thinking = LumaJson.string(m["thinking"]), thinkingProvider = LumaJson.string(m["thinkingProvider"]),
        ) }

        val phones = arr("virtualPhones").mapNotNull { m -> parsePhoneBox(m) }
        val settings = (root["virtualPhoneSettings"] as? String)?.let { rawSettings ->
            runCatching {
                val s = LumaJson.decodeObject(rawSettings)
                VirtualPhoneSettings(
                    allowAutoSmsUpdate = s["allowAutoSmsUpdate"] as? Boolean ?: false,
                    autoSmsCooldownMinutes = LumaJson.long(s["autoSmsCooldownMinutes"], 60L).toInt(),
                )
            }.getOrNull()
        }

        return Payload(
            version = version,
            exportedAt = LumaJson.long(root["exportedAt"]),
            identities = identities, roles = roles, conversations = conversations, messages = messages,
            worlds = worlds, worldMembers = worldMembers, whispers = whispers, memories = memories,
            presets = presets, groupConversations = groupConversations, groupMessages = groupMessages,
            phones = phones, settings = settings,
        )
    }

    private fun parsePhoneBox(m: Map<*, *>): VirtualPhoneBox? {
        val identityId = LumaJson.long(m["identityId"], -1L)
        val roleId = LumaJson.long(m["roleId"], -1L)
        if (identityId < 0 || roleId <= 0) return null
        fun nested(key: String): List<Map<*, *>> {
            val raw: List<*> = when (val v = m[key]) {
                is List<*> -> v
                is String -> try { LumaJson.decodeArray(v) } catch (_: Throwable) { emptyList<Any?>() }
                else -> emptyList<Any?>()
            }
            return raw.mapNotNull { it as? Map<*, *> }
        }
        val threads = nested("smsThreads").map { t ->
            val msgs = ((t["messages"] as? List<*>) ?: emptyList<Any?>()).mapNotNull { it as? Map<*, *> }.map { x ->
                VirtualSmsMessage(
                    id = LumaJson.long(x["id"]), senderRoleId = LumaJson.long(x["senderRoleId"]),
                    senderName = LumaJson.string(x["senderName"]), text = LumaJson.string(x["text"]),
                    createdAt = LumaJson.long(x["createdAt"]), isIncoming = x["isIncoming"] as? Boolean ?: false,
                    isManual = x["isManual"] as? Boolean, writtenToMemory = x["writtenToMemory"] as? Boolean,
                )
            }
            VirtualSmsThread(
                id = LumaJson.long(t["id"]), partnerRoleId = LumaJson.long(t["partnerRoleId"]),
                partnerName = LumaJson.string(t["partnerName"]), worldId = LumaJson.long(t["worldId"]),
                updatedAt = LumaJson.long(t["updatedAt"]), messages = msgs,
            )
        }
        val listings = nested("listings").map { l -> VirtualListing(
            id = LumaJson.long(l["id"]), title = LumaJson.string(l["title"]),
            priceText = LumaJson.string(l["priceText"]), condition = LumaJson.string(l["condition"]),
            story = LumaJson.string(l["story"]), createdAt = LumaJson.long(l["createdAt"]),
            isManual = l["isManual"] as? Boolean,
        ) }
        val memos = nested("memos").map { x -> VirtualMemo(
            id = LumaJson.long(x["id"]), title = LumaJson.string(x["title"]),
            body = LumaJson.string(x["body"]), category = VirtualMemoCategory.fromId(LumaJson.string(x["category"])),
            updatedAt = LumaJson.long(x["updatedAt"]), isPinned = x["isPinned"] as? Boolean ?: false,
            isManual = x["isManual"] as? Boolean,
        ) }
        return VirtualPhoneBox(
            identityId = identityId, roleId = roleId,
            smsThreads = threads, listings = listings, memos = memos,
            diary = nested("diary").map { d -> VirtualDiaryEntry(
                id = LumaJson.long(d["id"]), title = LumaJson.string(d["title"]),
                body = LumaJson.string(d["body"]), mood = LumaJson.string(d["mood"]).ifBlank { "平静" },
                createdAt = LumaJson.long(d["createdAt"]), isManual = d["isManual"] as? Boolean,
            ) },
            heartSamples = nested("heartSamples").map { h -> VirtualHeartSample(
                id = LumaJson.long(h["id"]), bpm = LumaJson.long(h["bpm"]).toInt(),
                mood = LumaJson.string(h["mood"]), note = LumaJson.string(h["note"]),
                recordedAt = LumaJson.long(h["recordedAt"]),
            ) },
            agentRecords = nested("agentRecords").map { a -> VirtualAgentRecord(
                id = LumaJson.long(a["id"]), tool = VirtualAgentTool.fromId(LumaJson.string(a["tool"])),
                text = LumaJson.string(a["text"]), createdAt = LumaJson.long(a["createdAt"]),
            ) },
            aiExchanges = nested("aiExchanges").map { e -> VirtualPhoneAIExchange(
                id = LumaJson.long(e["id"]), question = LumaJson.string(e["question"]),
                answer = LumaJson.string(e["answer"]), createdAt = LumaJson.long(e["createdAt"]),
            ) },
            wishes = nested("wishes").map { w -> VirtualWishItem(
                id = LumaJson.long(w["id"]), title = LumaJson.string(w["title"]),
                note = LumaJson.string(w["note"]), isFulfilled = w["isFulfilled"] as? Boolean ?: false,
                createdAt = LumaJson.long(w["createdAt"]),
                fulfilledAt = (w["fulfilledAt"] as? Number)?.toLong(),
                isGenerated = w["isGenerated"] as? Boolean ?: false,
            ) },
            lastSmsGeneratedAt = (m["lastSmsGeneratedAt"] as? Number)?.toLong(),
        )
    }

    // ---------------------------------------------------------------- 计划

    private class IdAllocator(start: Long) {
        private var next = start
        fun fresh(): Long = ++next
    }

    private data class Assigned(val ids: List<Long>, val map: Map<Long, Long>, val duplicates: Int)

    /**
     * 为一组实体分配 id。
     * - MERGE：与本地已占用 id 冲突时分配新 id；备份内部重复 id 也各自分配新 id（不合并丢数据）；
     * - REPLACE：保持原 id；备份内部重复 id 只保留第一次出现。
     */
    private fun assign(
        rawIds: List<Long>,
        used: MutableSet<Long>,
        allocator: IdAllocator,
        mode: Mode,
    ): Assigned {
        val ids = ArrayList<Long>(rawIds.size)
        val map = LinkedHashMap<Long, Long>()
        var duplicates = 0
        for (raw in rawIds) {
            var keep = raw > 0 && raw !in used
            if (mode == Mode.REPLACE && raw > 0 && raw in used) {
                keep = false
            }
            if (keep) {
                used.add(raw)
                ids += raw
                map.putIfAbsent(raw, raw)
            } else {
                if (raw > 0) duplicates++
                val fresh = allocator.fresh()
                used.add(fresh)
                ids += fresh
                // 关键：新分配的 id 必须写回映射表，否则跨表引用会错落到本地同号实体上。
                if (raw > 0) map.putIfAbsent(raw, fresh)
            }
        }
        return Assigned(ids, map, duplicates)
    }

    fun plan(payload: Payload, mode: Mode, existing: Existing = Existing()): Plan {
        val warnings = ArrayList<String>()
        var remapped = 0
        var skipped = 0

        val payloadMax = maxOf(
            payload.identities.maxOfOrNull { it.id } ?: 0L,
            payload.roles.maxOfOrNull { it.id } ?: 0L,
            payload.conversations.maxOfOrNull { it.id } ?: 0L,
            payload.messages.maxOfOrNull { it.id } ?: 0L,
            payload.worlds.maxOfOrNull { it.id } ?: 0L,
            payload.whispers.maxOfOrNull { it.id } ?: 0L,
            payload.memories.maxOfOrNull { it.id } ?: 0L,
            payload.presets.maxOfOrNull { it.id } ?: 0L,
            payload.groupConversations.maxOfOrNull { it.id } ?: 0L,
            payload.groupMessages.maxOfOrNull { it.id } ?: 0L,
        )
        val start = maxOf(existing.maxId, payloadMax) + 1
        // MERGE 用独立分配器隔离各表空间；REPLACE 下分配器只服务于重复 id 的兜底。
        val identityAlloc = IdAllocator(start)
        val roleAlloc = IdAllocator(start)
        val conversationAlloc = IdAllocator(start)
        val messageAlloc = IdAllocator(start)
        val worldAlloc = IdAllocator(start)
        val whisperAlloc = IdAllocator(start)
        val memoryAlloc = IdAllocator(start)
        val presetAlloc = IdAllocator(start)
        val groupConvAlloc = IdAllocator(start)
        val groupMsgAlloc = IdAllocator(start)

        val usedIdentities = if (mode == Mode.MERGE) existing.identityIds.toMutableSet() else mutableSetOf()
        val usedRoles = if (mode == Mode.MERGE) existing.roleIds.toMutableSet() else mutableSetOf()
        val usedConversations = if (mode == Mode.MERGE) existing.conversationIds.toMutableSet() else mutableSetOf()
        val usedWorlds = if (mode == Mode.MERGE) existing.worldIds.toMutableSet() else mutableSetOf()
        val usedGroups = if (mode == Mode.MERGE) existing.groupConversationIds.toMutableSet() else mutableSetOf()
        val usedPresets = if (mode == Mode.MERGE) existing.presetIds.toMutableSet() else mutableSetOf()

        val identities = assign(payload.identities.map { it.id }, usedIdentities, identityAlloc, mode)
        val roles = assign(payload.roles.map { it.id }, usedRoles, roleAlloc, mode)
        val conversations = assign(payload.conversations.map { it.id }, usedConversations, conversationAlloc, mode)
        val messages = assign(payload.messages.map { it.id }, mutableSetOf(), messageAlloc, mode)
        val worlds = assign(payload.worlds.map { it.id }, usedWorlds, worldAlloc, mode)
        val whispers = assign(payload.whispers.map { it.id }, mutableSetOf(), whisperAlloc, mode)
        val memories = assign(payload.memories.map { it.id }, mutableSetOf(), memoryAlloc, mode)
        val presets = assign(payload.presets.map { it.id }, usedPresets, presetAlloc, mode)
        val groupConversations = assign(payload.groupConversations.map { it.id }, usedGroups, groupConvAlloc, mode)
        val groupMessages = assign(payload.groupMessages.map { it.id }, mutableSetOf(), groupMsgAlloc, mode)

        remapped += identities.ids.indices.count { identities.ids[it] != payload.identities[it].id }
        remapped += roles.ids.indices.count { roles.ids[it] != payload.roles[it].id }
        remapped += conversations.ids.indices.count { conversations.ids[it] != payload.conversations[it].id }
        remapped += messages.ids.indices.count { messages.ids[it] != payload.messages[it].id }
        remapped += worlds.ids.indices.count { worlds.ids[it] != payload.worlds[it].id }
        remapped += whispers.ids.indices.count { whispers.ids[it] != payload.whispers[it].id }
        remapped += memories.ids.indices.count { memories.ids[it] != payload.memories[it].id }
        remapped += presets.ids.indices.count { presets.ids[it] != payload.presets[it].id }
        remapped += groupConversations.ids.indices.count { groupConversations.ids[it] != payload.groupConversations[it].id }
        remapped += groupMessages.ids.indices.count { groupMessages.ids[it] != payload.groupMessages[it].id }

        val totalDuplicates = identities.duplicates + roles.duplicates + conversations.duplicates +
            messages.duplicates + worlds.duplicates + whispers.duplicates + memories.duplicates +
            presets.duplicates + groupConversations.duplicates + groupMessages.duplicates
        if (totalDuplicates > 0) {
            warnings += AppLanguage.tr(
                "备份内有 $totalDuplicates 条记录 id 重复，已分别保留（不会互相覆盖）",
                "The backup contains $totalDuplicates duplicated ids; each record is kept separately",
            )
        }

        // 引用解析：先查映射表，再允许指向本地已有实体（仅 MERGE）。
        val localIdentities = if (mode == Mode.MERGE) existing.identityIds else emptySet()
        val localRoles = if (mode == Mode.MERGE) existing.roleIds else emptySet()
        val localConversations = if (mode == Mode.MERGE) existing.conversationIds else emptySet()
        val localGroups = if (mode == Mode.MERGE) existing.groupConversationIds else emptySet()
        val localWorlds = if (mode == Mode.MERGE) existing.worldIds else emptySet()

        fun resolve(raw: Long, map: Map<Long, Long>, local: Set<Long>): Long? {
            if (raw <= 0) return null
            map[raw]?.let { return it }
            return if (raw in local) raw else null
        }

        val conversationEntities = ArrayList<ConversationEntity>(payload.conversations.size)
        payload.conversations.forEachIndexed { index, c ->
            val roleId = resolve(c.roleId, roles.map, localRoles)
            if (roleId == null) {
                skipped++
                warnings += AppLanguage.tr(
                    "会话「${c.title}」的角色在本地与备份中都不存在，已跳过",
                    "Chat \"${c.title}\" refers to a character missing from both backup and local data; skipped",
                )
                return@forEachIndexed
            }
            val identityId = resolve(c.identityId, identities.map, localIdentities)
                ?: identities.ids.firstOrNull() ?: 1L
            conversationEntities += c.copy(id = conversations.ids[index], roleId = roleId, identityId = identityId)
        }

        val messageEntities = ArrayList<MessageEntity>(payload.messages.size)
        var orphanMessages = 0
        payload.messages.forEachIndexed { index, m ->
            val conversationId = resolve(m.conversationId, conversations.map, localConversations)
            if (conversationId == null) {
                orphanMessages++
                return@forEachIndexed
            }
            messageEntities += m.copy(id = messages.ids[index], conversationId = conversationId)
        }
        if (orphanMessages > 0) {
            skipped += orphanMessages
            warnings += AppLanguage.tr(
                "$orphanMessages 条消息找不到对应会话，已跳过",
                "$orphanMessages messages have no matching chat and were skipped",
            )
        }

        val worldEntities = payload.worlds.mapIndexed { index, w ->
            w.copy(
                id = worlds.ids[index],
                identityId = resolve(w.identityId, identities.map, localIdentities) ?: identities.ids.first(),
            )
        }

        val memberEntities = ArrayList<StoryWorldMemberEntity>()
        var skippedMembers = 0
        payload.worldMembers.forEach { m ->
            val worldId = resolve(m.worldId, worlds.map, localWorlds)
            val roleId = resolve(m.roleId, roles.map, localRoles)
            val identityId = resolve(m.identityId, identities.map, localIdentities)
            if (worldId == null || roleId == null || identityId == null) {
                skippedMembers++
            } else {
                memberEntities += StoryWorldMemberEntity(identityId, roleId, worldId)
            }
        }
        if (skippedMembers > 0) {
            skipped += skippedMembers
            warnings += AppLanguage.tr(
                "$skippedMembers 条世界观成员关系引用缺失，已跳过",
                "$skippedMembers world memberships reference missing data and were skipped",
            )
        }

        val whisperEntities = ArrayList<WhisperEntity>()
        var skippedWhispers = 0
        payload.whispers.forEachIndexed { index, w ->
            val identityId = resolve(w.identityId, identities.map, localIdentities)
            val roleId = resolve(w.roleId, roles.map, localRoles)
            if (identityId == null || roleId == null) {
                skippedWhispers++
            } else {
                whisperEntities += w.copy(id = whispers.ids[index], identityId = identityId, roleId = roleId)
            }
        }
        if (skippedWhispers > 0) {
            skipped += skippedWhispers
            warnings += AppLanguage.tr(
                "$skippedWhispers 条私语引用缺失，已跳过",
                "$skippedWhispers whispers reference missing data and were skipped",
            )
        }

        var detachedMemories = 0
        val memoryEntities = payload.memories.mapIndexed { index, m ->
            val identityId = resolve(m.identityId, identities.map, localIdentities) ?: identities.ids.first()
            val worldId = m.worldId?.let { raw -> resolve(raw, worlds.map, localWorlds) }
            val roleId = m.roleId?.let { raw -> resolve(raw, roles.map, localRoles) }
            if ((m.worldId != null && worldId == null) || (m.roleId != null && roleId == null)) detachedMemories++
            m.copy(id = memories.ids[index], identityId = identityId, worldId = worldId, roleId = roleId)
        }
        if (detachedMemories > 0) {
            warnings += AppLanguage.tr(
                "$detachedMemories 条记忆的世界观/角色已不存在，已保留内容但清空关联",
                "$detachedMemories memories lost their world/character link; content kept, link cleared",
            )
        }

        val presetEntities = payload.presets.mapIndexed { index, p ->
            p.copy(id = presets.ids[index])
        }

        val groupEntities = ArrayList<GroupConversationEntity>()
        var skippedGroups = 0
        payload.groupConversations.forEachIndexed { index, g ->
            val identityId = resolve(g.identityId, identities.map, localIdentities) ?: identities.ids.first()
            val members = g.memberIds.split(',').mapNotNull { it.trim().toLongOrNull() }
                .mapNotNull { resolve(it, roles.map, localRoles) }
            if (members.isEmpty()) {
                skippedGroups++
                warnings += AppLanguage.tr(
                    "群聊「${g.title}」没有可用成员，已跳过",
                    "Group chat \"${g.title}\" has no valid members; skipped",
                )
            } else {
                groupEntities += g.copy(
                    id = groupConversations.ids[index],
                    identityId = identityId,
                    memberIds = members.joinToString(","),
                )
            }
        }
        skipped += skippedGroups

        val groupMessageEntities = ArrayList<GroupMessageEntity>()
        var orphanGroupMessages = 0
        payload.groupMessages.forEachIndexed { index, m ->
            val conversationId = resolve(m.conversationId, groupConversations.map, localGroups)
            if (conversationId == null) {
                orphanGroupMessages++
                return@forEachIndexed
            }
            val mentioned = m.mentionedPersonaIds.split(',').mapNotNull { it.trim().toLongOrNull() }
                .mapNotNull { resolve(it, roles.map, localRoles) }
            groupMessageEntities += m.copy(
                id = groupMessages.ids[index],
                conversationId = conversationId,
                personaId = m.personaId?.let { resolve(it, roles.map, localRoles) },
                mentionedPersonaIds = mentioned.joinToString(","),
            )
        }
        if (orphanGroupMessages > 0) {
            skipped += orphanGroupMessages
            warnings += AppLanguage.tr(
                "$orphanGroupMessages 条群聊消息找不到对应群聊，已跳过",
                "$orphanGroupMessages group messages have no matching group chat and were skipped",
            )
        }

        // 虚拟手机：按 (身份, 角色) 唯一；同一对出现多次时保留条目最多的一份。
        val phoneByPair = LinkedHashMap<Pair<Long, Long>, VirtualPhoneBox>()
        var skippedPhones = 0
        var duplicatePhones = 0
        payload.phones.forEach { box ->
            val identityId = resolve(box.identityId, identities.map, localIdentities)
            val roleId = resolve(box.roleId, roles.map, localRoles)
            if (identityId == null || roleId == null) {
                skippedPhones++
                return@forEach
            }
            val key = identityId to roleId
            val candidate = box.copy(
                identityId = identityId,
                roleId = roleId,
                smsThreads = box.smsThreads.map { t ->
                    t.copy(partnerRoleId = resolve(t.partnerRoleId, roles.map, localRoles) ?: t.partnerRoleId)
                },
            )
            val previous = phoneByPair[key]
            if (previous == null) {
                phoneByPair[key] = candidate
            } else {
                duplicatePhones++
                if (candidate.itemCount() > previous.itemCount()) phoneByPair[key] = candidate
            }
        }
        if (skippedPhones > 0) {
            skipped += skippedPhones
            warnings += AppLanguage.tr(
                "$skippedPhones 份虚拟手机数据找不到对应角色，已跳过",
                "$skippedPhones virtual-phone bundles have no matching character and were skipped",
            )
        }
        if (duplicatePhones > 0) {
            warnings += AppLanguage.tr(
                "$duplicatePhones 份虚拟手机数据重复（同一身份+角色），已保留内容最多的一份",
                "$duplicatePhones virtual-phone bundles were duplicated for the same identity+character; kept the largest",
            )
        }

        val settings = if (mode == Mode.REPLACE) payload.settings else null

        return Plan(
            mode = mode,
            identities = identities.ids.mapIndexed { i, id -> payload.identities[i].copy(id = id) },
            roles = roles.ids.mapIndexed { i, id -> payload.roles[i].copy(id = id) },
            conversations = conversationEntities,
            messages = messageEntities,
            worlds = worldEntities,
            worldMembers = memberEntities,
            whispers = whisperEntities,
            memories = memoryEntities,
            presets = presetEntities,
            groupConversations = groupEntities,
            groupMessages = groupMessageEntities,
            phones = phoneByPair.values.toList(),
            settings = settings,
            remapped = remapped,
            skipped = skipped,
            warnings = warnings.distinct(),
        )
    }

    private fun VirtualPhoneBox.itemCount(): Int =
        smsThreads.size + smsThreads.sumOf { it.messages.size } + listings.size + memos.size +
            diary.size + heartSamples.size + agentRecords.size + aiExchanges.size + wishes.size
}
