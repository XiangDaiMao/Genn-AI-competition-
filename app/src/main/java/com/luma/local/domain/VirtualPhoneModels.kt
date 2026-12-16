package com.luma.local.domain

import androidx.compose.runtime.Immutable
import com.luma.local.util.AppLanguage

/**
 * 角色虚拟手机「TA 的手机」（对齐 iOS VirtualPhoneModels.swift / IOS-QA-29~31）。
 * 纯虚构数据，按 identityId × roleId 隔离，绝不触碰真机短信/通讯录。
 * @Immutable 让 Compose 把这些纯数据模型视为稳定类型，数据未变时跳过重组。
 */

@Immutable
data class VirtualPhoneSettings(
    val allowAutoSmsUpdate: Boolean = false,
    val autoSmsCooldownMinutes: Int = 60,
    /** 记忆阁楼自动生成开关：开启后在打开虚拟手机时按冷却悄悄收藏一句动心的话。 */
    val allowAutoAtticUpdate: Boolean = false,
)

@Immutable
data class VirtualSmsMessage(
    val id: Long = 0L,
    val senderRoleId: Long,
    val senderName: String,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
    /** true 表示对方发给 TA；false 表示 TA 发给对方。 */
    val isIncoming: Boolean,
    val isManual: Boolean? = null,
    val writtenToMemory: Boolean? = null,
)

@Immutable
data class VirtualSmsThread(
    val id: Long = 0L,
    val partnerRoleId: Long,
    val partnerName: String,
    val worldId: Long = 0L,
    val messages: List<VirtualSmsMessage> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val previewText: String get() = messages.lastOrNull()?.text?.trim().orEmpty()
}

@Immutable
data class VirtualListing(
    val id: Long = 0L,
    val title: String,
    val priceText: String,
    val condition: String,
    val story: String,
    val createdAt: Long = System.currentTimeMillis(),
    val isManual: Boolean? = null,
)

enum class VirtualMemoCategory(val id: String, private val titleZh: String, private val titleEn: String) {
    CHECKLIST("checklist", "清单", "Checklist"),
    INSPIRATION("inspiration", "灵感", "Ideas"),
    PLAN("plan", "计划", "Plans"),
    MISC("misc", "随记", "Notes"),
    ;

    val title: String get() = AppLanguage.tr(titleZh, titleEn)

    companion object {
        fun fromId(raw: String?): VirtualMemoCategory =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: MISC
    }
}

@Immutable
data class VirtualMemo(
    val id: Long = 0L,
    val title: String,
    val body: String,
    val category: VirtualMemoCategory = VirtualMemoCategory.MISC,
    val updatedAt: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val isManual: Boolean? = null,
)

/** 角色自己的私人日记：与备忘录取舍分开（对齐 iOS VirtualDiaryEntry）。 */
@Immutable
data class VirtualDiaryEntry(
    val id: Long = 0L,
    val title: String,
    val body: String,
    val mood: String = "平静",
    val createdAt: Long = System.currentTimeMillis(),
    val isManual: Boolean? = null,
)

/** 故事世界内的虚构生理状态，不读取真机传感器（对齐 iOS VirtualHeartSample）。 */
@Immutable
data class VirtualHeartSample(
    val id: Long = 0L,
    val bpm: Int,
    val mood: String,
    val note: String,
    val recordedAt: Long = System.currentTimeMillis(),
)

/** 角色手机里的三个小智能体（对齐 iOS VirtualAgentTool）。 */
enum class VirtualAgentTool(val id: String, private val titleZh: String, private val titleEn: String) {
    SCHEDULE("schedule", "日程助手", "Schedule"),
    MOOD("mood", "心情观察", "Mood"),
    RELATIONSHIPS("relationships", "人际关系", "Relationships"),
    ;

    val title: String get() = AppLanguage.tr(titleZh, titleEn)

    val instruction: String
        get() = when (this) {
            SCHEDULE -> AppLanguage.tr(
                "以角色本人第一人称安排接下来一天的具体日程，包括时间与行动，不要假装已创建现实日历事件。",
                "Plan the character's next day in first person with concrete times and actions. Never pretend a real calendar event was created.",
            )
            MOOD -> AppLanguage.tr(
                "观察角色此刻心情，结合其近期经历分析情绪变化，提出一项适合该角色的自我照顾建议。",
                "Observe the character's mood right now, analyze the emotional shift using recent experiences, and suggest one fitting act of self-care.",
            )
            RELATIONSHIPS -> AppLanguage.tr(
                "结合明确存在的世界观关系与互动，梳理角色眼中的重要人物及可能的后续交流；没有证据的关系不要编造为既定事实。",
                "Use only established world relationships and interactions to describe the people who matter to this character and possible next steps. Never invent relationships as facts.",
            )
        }

    companion object {
        fun fromId(raw: String?): VirtualAgentTool =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: SCHEDULE
    }
}

@Immutable
data class VirtualAgentRecord(
    val id: Long = 0L,
    val tool: VirtualAgentTool,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** 角色与 TA 手机里 AI 助手的问答记录（对齐 iOS VirtualPhoneAIExchange）。 */
@Immutable
data class VirtualPhoneAIExchange(
    val id: Long = 0L,
    val question: String,
    val answer: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** 单个身份 × 角色名下的心愿单（对齐 iOS VirtualWishItem）。 */
@Immutable
data class VirtualWishItem(
    val id: Long = 0L,
    val title: String,
    val note: String = "",
    val isFulfilled: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val fulfilledAt: Long? = null,
    val isGenerated: Boolean = false,
)

/**
 * 记忆阁楼：角色把「用户说过、最让 TA 动心的一句话」收进阁楼。
 * quote 必须是用户真实说过的原话（生成时从用户消息里挑），note 是角色的心动注脚。
 */
@Immutable
data class VirtualAtticMemory(
    val id: Long = 0L,
    val quote: String,
    val note: String,
    val createdAt: Long = System.currentTimeMillis(),
    val isManual: Boolean = false,
)

/** 通讯录联系人（纯视图模型，由世界观关系推导，不单独持久化）。 */
@Immutable
data class VirtualContact(
    val roleId: Long,
    val name: String,
    val relationLabel: String,
    val note: String = "",
    val lastSmsPreview: String = "",
    val hasSmsThread: Boolean = false,
)

/**
 * 虚拟手机应用目录：市场与桌面共用的稳定 key。
 * installedApps 为 null 表示「旧数据 / 默认装机集合」，保证向后兼容。
 */
object VirtualPhoneAppCatalog {
    const val SMS = "sms"
    const val LISTINGS = "listings"
    const val MEMOS = "memos"
    const val DIARY = "diary"
    const val WISHES = "wishes"
    const val HEART = "heart"
    const val AGENT = "agent"
    const val AI = "ai"
    const val CONTACTS = "contacts"
    const val STOCKS = "stocks"
    const val ATTIC = "attic"
    const val MARKET = "market"

    /** 旧版本默认就装在桌面上的应用（不含市场本身，市场常驻）。 */
    val legacyDefault: List<String> = listOf(SMS, LISTINGS, MEMOS, DIARY, WISHES, HEART, AGENT, AI)

    /** 新增、需要去市场安装的应用。 */
    val storeOnly: List<String> = listOf(CONTACTS, STOCKS, ATTIC)

    fun isInstalled(installedApps: List<String>?, key: String): Boolean {
        if (key == MARKET) return true
        val set = installedApps ?: legacyDefault
        return key in set
    }
}

/** 一个身份 × 角色 的虚拟手机匣子（持久化到 JSON 文件的顶层结构）。 */
@Immutable
data class VirtualPhoneBox(
    val identityId: Long,
    val roleId: Long,
    val smsThreads: List<VirtualSmsThread> = emptyList(),
    val listings: List<VirtualListing> = emptyList(),
    val memos: List<VirtualMemo> = emptyList(),
    val diary: List<VirtualDiaryEntry> = emptyList(),
    val heartSamples: List<VirtualHeartSample> = emptyList(),
    val agentRecords: List<VirtualAgentRecord> = emptyList(),
    val aiExchanges: List<VirtualPhoneAIExchange> = emptyList(),
    val wishes: List<VirtualWishItem> = emptyList(),
    val atticMemories: List<VirtualAtticMemory> = emptyList(),
    /** null = 旧数据默认装机集合；非 null = 用户在市场里安装/卸载后的实际集合。 */
    val installedApps: List<String>? = null,
    val lastSmsGeneratedAt: Long? = null,
    val lastAtticGeneratedAt: Long? = null,
)

/** 短信生成资格：严格依赖世界观与角色关系（对齐 iOS VirtualPhoneSmsEligibility）。 */
sealed interface VirtualPhoneSmsEligibility {
    data object BlockedMissingWorld : VirtualPhoneSmsEligibility
    data class BlockedMissingRelations(val worldTitle: String) : VirtualPhoneSmsEligibility
    data class Ready(val worldTitle: String, val partnerRoleIds: List<Long>) : VirtualPhoneSmsEligibility
}

object VirtualPhonePolicy {
    const val AUTO_SMS_COOLDOWN_MINUTES = 60
    const val MAX_MEMO_TITLE = 80
    const val MAX_MEMO_BODY = 4000
    /** 手机 AI 单次提问上限（对齐 iOS askVirtualPhoneAI 的 800 字）。 */
    const val MAX_AI_QUESTION = 800
    /** 手机 AI 问答保留条数（对齐 iOS suffix(60)）。 */
    const val MAX_AI_EXCHANGES = 60
    /** 小智能体观察保留条数（对齐 iOS prefix(90)）。 */
    const val MAX_AGENT_RECORDS = 90

    /** 记忆阁楼保留条数与自动生成冷却（毫秒）。 */
    const val MAX_ATTIC_MEMORIES = 60
    const val AUTO_ATTIC_COOLDOWN_MS = 12L * 60 * 60 * 1000
    /** 自动生成至少需要的用户消息条数，避免刚聊两句就收藏。 */
    const val AUTO_ATTIC_MIN_USER_MESSAGES = 3

    /** 记忆阁楼自动生成是否到冷却（与短信冷却同构）。 */
    fun shouldAutoAttic(lastGeneratedAt: Long?, now: Long, userMessageCount: Int): Boolean {
        if (userMessageCount < AUTO_ATTIC_MIN_USER_MESSAGES) return false
        if (lastGeneratedAt == null) return true
        return now - lastGeneratedAt >= AUTO_ATTIC_COOLDOWN_MS
    }

    /** 心愿标题去重：忽略大小写与首尾空白（对齐 iOS localizedCaseInsensitiveCompare）。 */
    fun isDuplicateWishTitle(existing: List<VirtualWishItem>, title: String): Boolean =
        existing.any { it.title.trim().equals(title.trim(), ignoreCase = true) }

    /** 二手生成语境校验（对齐 iOS VirtualPhonePolicy.hasListingContext）。 */
    fun hasListingContext(hasNonErrorMessage: Boolean, hasMemories: Boolean, worldSummary: String?): Boolean =
        hasNonErrorMessage || hasMemories || !worldSummary.isNullOrBlank()

    /**
     * 短信资格（iOS 契约版）：必须存在世界观，且该角色在世界观里至少有一条
     * 可见关系（StoryWorldPolicy.visibleRelationships），伙伴取关系另一端。
     */
    fun smsEligibility(
        worldTitle: String?,
        memberRoleIds: Set<Long>,
        relationships: List<WorldRelationship>,
        ownerRoleId: Long,
    ): VirtualPhoneSmsEligibility {
        if (worldTitle.isNullOrBlank()) return VirtualPhoneSmsEligibility.BlockedMissingWorld
        val visible = StoryWorldPolicy.visibleRelationships(memberRoleIds, relationships, ownerRoleId)
        val partners = visible.flatMap { listOf(it.sourceRoleId, it.targetRoleId) }
            .filter { it != ownerRoleId }.distinct()
        if (partners.isEmpty()) return VirtualPhoneSmsEligibility.BlockedMissingRelations(worldTitle)
        return VirtualPhoneSmsEligibility.Ready(worldTitle, partners)
    }

    /**
     * 短信资格校验：必须有世界观，且世界观里至少有 1 位其它角色作为对话伙伴，
     * 才允许生成虚构短信。纯虚构，不涉及真机短信。
     */
    fun smsEligibility(
        worldTitle: String?,
        worldMemberRoleIds: List<Long>,
        ownerRoleId: Long,
    ): VirtualPhoneSmsEligibility {
        if (worldTitle.isNullOrBlank()) return VirtualPhoneSmsEligibility.BlockedMissingWorld
        val partners = worldMemberRoleIds.filter { it != ownerRoleId }.distinct()
        if (partners.isEmpty()) return VirtualPhoneSmsEligibility.BlockedMissingRelations(worldTitle)
        return VirtualPhoneSmsEligibility.Ready(worldTitle, partners)
    }

    /** 自动短信更新是否需要冷却（分钟）。 */
    fun shouldAutoUpdate(lastGeneratedAt: Long?, now: Long, cooldownMinutes: Int): Boolean {
        if (lastGeneratedAt == null) return true
        val elapsed = now - lastGeneratedAt
        return elapsed >= cooldownMinutes * 60_000L
    }

    fun sanitizedMemo(title: String, body: String, category: VirtualMemoCategory): VirtualMemo? {
        val cleanTitle = title.trim().take(MAX_MEMO_TITLE)
        val cleanBody = body.trim().take(MAX_MEMO_BODY)
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) return null
        return VirtualMemo(
            title = cleanTitle.ifEmpty { "无标题" },
            body = cleanBody,
            category = category,
            updatedAt = System.currentTimeMillis(),
        )
    }

    fun previewText(thread: VirtualSmsThread): String = thread.previewText
}
