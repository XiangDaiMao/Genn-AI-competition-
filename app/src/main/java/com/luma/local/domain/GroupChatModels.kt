package com.luma.local.domain

import com.luma.local.util.AppLanguage

/**
 * 多角色 AI 群聊策略（对齐 iOS `GroupChatModels.swift` / IOS-QA-28）。
 * 纯 Kotlin，无 Android 依赖，可在 JVM 单元测试里直接验证跨端行为。
 */

/** 群聊回复模式。 */
enum class GroupReplyMode(val id: String, private val titleZh: String, private val titleEn: String) {
    SEQUENTIAL("sequential", "依次轮流", "Sequential"),
    TARGETED("targeted", "指定 @角色", "Mentioned (@)"),
    ;

    val title: String get() = AppLanguage.tr(titleZh, titleEn)

    companion object {
        fun fromId(raw: String?): GroupReplyMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: SEQUENTIAL
    }
}

/** 群聊消息发送方类型。 */
enum class GroupSenderKind(val id: String) {
    USER("user"),
    PERSONA("persona"),
    ;

    companion object {
        fun fromId(raw: String?): GroupSenderKind =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: USER
    }
}

/**
 * 群聊发言人抽象：只依赖 id 与 name，避免 domain 层依赖 Room Entity。
 * 与 iOS `Persona` 的群聊相关字段一一对应。
 */
data class GroupMember(val id: Long, val name: String)

/** 群聊内单条消息（导出/导入契约，字段与 iOS GroupChatMessage 对齐）。 */
data class GroupChatMessageData(
    val senderKind: GroupSenderKind,
    val personaId: Long? = null,
    val speakerName: String? = null,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
    val isComplete: Boolean? = null,
    val isError: Boolean? = null,
    val localOnly: Boolean? = null,
    val mentionedPersonaIds: List<Long> = emptyList(),
    val thinking: String = "",
    val thinkingProvider: String = "",
) {
    val failed: Boolean get() = isError == true
    val stoppedEarly: Boolean get() = isComplete == false && isError != true
}

object GroupChatPolicy {
    const val MIN_MEMBERS = 2
    const val MAX_MEMBERS = 8
    const val MAX_HISTORY_MESSAGES = 20
    const val MAX_TITLE_LENGTH = 40

    /** 成员归一化：只保留有效且去重的角色 id，按给定顺序，最多 MAX_MEMBERS 人。 */
    fun normalizedMemberIds(ids: List<Long>, available: List<GroupMember>): List<Long> {
        val valid = available.map { it.id }.toSet()
        val seen = HashSet<Long>()
        val ordered = ArrayList<Long>()
        for (id in ids) {
            if (id in valid && seen.add(id)) {
                ordered.add(id)
                if (ordered.size >= MAX_MEMBERS) break
            }
        }
        return ordered
    }

    /** 群标题：显式标题优先（截断 40 字）；否则用前 3 位成员名拼出标题。 */
    fun sanitizedTitle(raw: String, members: List<GroupMember>): String {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) return trimmed.take(MAX_TITLE_LENGTH)
        val names = members.take(3).map { it.name.trim() }.filter { it.isNotEmpty() }
        if (names.isEmpty()) return "多角色群聊"
        val joined = names.joinToString("、")
        val suffix = if (members.size > 3) "等 ${members.size} 人群聊" else "的群聊"
        return (joined + suffix).take(MAX_TITLE_LENGTH)
    }

    /** 解析 `@角色名`，按名字长度降序匹配避免前缀碰撞，再按文本出现顺序返回。 */
    fun mentionedMembers(text: String, members: List<GroupMember>): List<GroupMember> {
        val byLength = members.sortedByDescending { it.name.length }
        val matched = ArrayList<GroupMember>()
        val seen = HashSet<Long>()
        for (member in byLength) {
            val name = member.name.trim()
            if (name.isEmpty() || !text.contains("@$name")) continue
            if (seen.add(member.id)) matched.add(member)
        }
        return matched.sortedWith { lhs, rhs ->
            val li = text.indexOf("@${lhs.name}").let { if (it < 0) Int.MAX_VALUE else it }
            val ri = text.indexOf("@${rhs.name}").let { if (it < 0) Int.MAX_VALUE else it }
            li.compareTo(ri)
        }
    }

    /** 按回复模式、显式点名与 @提及决定本轮需要发言的成员。 */
    fun resolvedSpeakers(
        text: String,
        mode: GroupReplyMode,
        explicitTargetId: Long?,
        members: List<GroupMember>,
    ): List<GroupMember> {
        if (members.isEmpty()) return emptyList()
        if (mode == GroupReplyMode.TARGETED) {
            if (explicitTargetId != null) {
                members.firstOrNull { it.id == explicitTargetId }?.let { return listOf(it) }
            }
            val mentioned = mentionedMembers(text, members)
            if (mentioned.isNotEmpty()) return mentioned
            return listOf(members[0])
        }
        return members
    }

    /** 当前发言角色必须代入自己的设定，禁止替其它角色代写台词或输出说话人标签。 */
    fun speakerSystemPrompt(
        speaker: GroupMember,
        baseSystemPrompt: String,
        groupTitle: String,
        members: List<GroupMember>,
        identityName: String,
    ): String {
        val others = members.filter { it.id != speaker.id }.joinToString("、") { it.name }
        val resolvedUser = identityName.trim().ifEmpty { PromptComposer.USER_NAME }
        val otherPart = if (others.isEmpty()) "" else "、其它角色（$others）"
        val rules = buildString {
            append("# 多角色群聊当前情境\n")
            append("- 群聊名称：$groupTitle\n")
            append("- 当前群成员：用户「$resolvedUser」、你（${speaker.name}）$otherPart\n")
            append("- 回复要求：当前只轮到你「${speaker.name}」发言。请完全代入自己的人设与世界观关系自然接话，" +
                "**绝对不要替其它角色代写台词，也不要在开头输出「[${speaker.name}]：」之类标签**。\n")
        }
        return if (baseSystemPrompt.isEmpty()) rules else "$baseSystemPrompt\n\n$rules"
    }

    /**
     * 把群聊历史转换成"当前发言角色"的隔离上下文：
     * 只有该角色自己的消息作为 assistant，用户与其它角色的消息作为带说话人标签的 user，
     * 防止多角色身份混淆。过滤错误/未完成/空白与（云端模式下）本地专属消息。
     */
    fun requestHistory(
        history: List<GroupChatMessageData>,
        speakerId: Long,
        members: List<GroupMember>,
        cloud: Boolean,
        maxMessages: Int = MAX_HISTORY_MESSAGES,
        continuePrompt: String,
    ): List<Pair<Boolean, String>> {
        val nameMap = members.associate { it.id to it.name }
        val filtered = history.filter { msg ->
            if (msg.isError == true || msg.isComplete == false) return@filter false
            if (cloud && msg.localOnly == true) return@filter false
            msg.text.trim().isNotEmpty()
        }.takeLast(maxMessages)

        val converted = ArrayList<Pair<Boolean, String>>()
        for (msg in filtered) {
            val text = msg.text.trim()
            when {
                msg.senderKind == GroupSenderKind.USER -> converted.add(true to "【用户】$text")
                msg.personaId == speakerId -> converted.add(false to text)
                else -> {
                    val otherName = msg.personaId?.let { nameMap[it] } ?: msg.speakerName ?: "群友"
                    converted.add(true to "【$otherName】$text")
                }
            }
        }
        while (converted.firstOrNull()?.first == false) converted.removeAt(0)
        if (converted.lastOrNull()?.first != true) converted.add(true to continuePrompt)
        return converted
    }

    /** 会话列表预览文本。 */
    fun previewText(messages: List<GroupChatMessageData>): String {
        val last = messages.lastOrNull { it.text.trim().isNotEmpty() } ?: return "新建群聊 · 准备就绪"
        val body = last.text.trim()
        return if (last.senderKind == GroupSenderKind.USER) {
            "我: $body"
        } else {
            val speaker = last.speakerName?.trim().takeUnless { it.isNullOrEmpty() }
            if (speaker != null) "$speaker: $body" else body
        }
    }
}
