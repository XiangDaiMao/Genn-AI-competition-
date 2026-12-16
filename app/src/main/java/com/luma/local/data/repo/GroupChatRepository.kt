package com.luma.local.data.repo

import com.luma.local.data.db.GroupChatDao
import com.luma.local.data.db.GroupConversationEntity
import com.luma.local.data.db.GroupMessageEntity
import com.luma.local.data.prefs.SettingsRepository
import com.luma.local.domain.CloudSettings
import com.luma.local.domain.forRole
import com.luma.local.domain.Role
import com.luma.local.domain.GroupChatMessageData
import com.luma.local.domain.GroupChatPolicy
import com.luma.local.domain.GroupMember
import com.luma.local.domain.GroupReplyMode
import com.luma.local.domain.GroupSenderKind
import com.luma.local.domain.PromptComposer
import com.luma.local.domain.SamplerSettings
import com.luma.local.inference.CloudChatClient
import com.luma.local.inference.ConversationSeed
import com.luma.local.inference.LocalEngineRouter
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.inference.SeedMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import java.io.IOException

/**
 * 多角色 AI 群聊仓储：负责会话/消息的 Room 持久化与"逐发言人单轮生成"编排。
 * 生成逻辑沿用 MomentRepository.generateOnce 的模式，与聊天主会话上下文隔离。
 */
class GroupChatRepository(
    private val dao: GroupChatDao,
    private val identityRepository: IdentityRepository,
    private val roleRepository: RoleRepository,
    private val promptPresetRepository: PromptPresetRepository,
    private val worldRepository: WorldRepository,
    private val settingsRepository: SettingsRepository,
    private val modelRepository: ModelRepository,
    private val modelSettingsRepository: ModelSettingsRepository,
    private val engine: LocalEngineRouter,
) {
    // ---- 会话 ----

    fun observeConversations(): Flow<List<GroupConversationEntity>> =
        identityRepository.activeId.flatMapLatest { dao.observeConversations(it) }

    suspend fun getConversations(): List<GroupConversationEntity> =
        dao.getConversations(identityRepository.currentId())

    suspend fun getConversation(id: Long): GroupConversationEntity? = dao.getConversation(id)

    fun observeMessages(conversationId: Long): Flow<List<GroupMessageEntity>> = dao.observeMessages(conversationId)

    suspend fun getMessages(conversationId: Long): List<GroupMessageEntity> = dao.getMessages(conversationId)

    suspend fun createConversation(title: String, memberIds: List<Long>, mode: GroupReplyMode): Long {
        val now = System.currentTimeMillis()
        return dao.insertConversation(
            GroupConversationEntity(
                title = title,
                memberIds = memberIds.joinToString(","),
                replyMode = mode.id,
                identityId = identityRepository.currentId(),
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    suspend fun updateMeta(id: Long, title: String, memberIds: List<Long>, mode: GroupReplyMode) =
        dao.updateConversationMeta(id, title, memberIds.joinToString(","), mode.id, System.currentTimeMillis())

    suspend fun setPinned(id: Long, pinned: Boolean) = dao.setPinned(id, pinned)

    suspend fun deleteConversation(id: Long) = dao.deleteConversation(id)

    suspend fun touch(id: Long) = dao.touchConversation(id, System.currentTimeMillis())

    // ---- 消息 ----

    suspend fun addUserMessage(conversationId: Long, text: String, mentioned: List<Long>): Long {
        val id = dao.insertMessage(
            GroupMessageEntity(
                conversationId = conversationId,
                senderKind = GroupMessageEntity.SENDER_USER,
                text = text,
                createdAt = System.currentTimeMillis(),
                mentionedPersonaIds = mentioned.joinToString(","),
            ),
        )
        dao.touchConversation(conversationId, System.currentTimeMillis())
        return id
    }

    suspend fun insertGeneratingMessage(conversationId: Long, personaId: Long, speakerName: String): Long =
        dao.insertMessage(
            GroupMessageEntity(
                conversationId = conversationId,
                senderKind = GroupMessageEntity.SENDER_PERSONA,
                personaId = personaId,
                speakerName = speakerName,
                text = "",
                createdAt = System.currentTimeMillis(),
                isComplete = false,
            ),
        )

    suspend fun updateMessageContent(
        id: Long,
        text: String,
        complete: Boolean,
        isError: Boolean,
        thinking: String = "",
        thinkingProvider: String = "",
    ) = dao.updateMessageContent(id, text, complete, isError, thinking, thinkingProvider)

    suspend fun deleteMessage(id: Long) = dao.deleteMessage(id)

    // ---- 生成编排 ----

    /**
     * 针对一条用户消息，按群聊模式解析出发言角色，逐个生成回复并入盘。
     * @param onSpeakerStart 每个发言人开始生成时回调（messageId, 角色名），用于 UI 逐条显示
     * @return 本轮实际发言的角色数
     */
    suspend fun generateReplies(
        conversation: GroupConversationEntity,
        userText: String,
        mentionedIds: List<Long>,
        onSpeakerStart: (messageId: Long, speakerName: String) -> Unit,
        onSpeakerDelta: (messageId: Long, delta: String) -> Unit,
    ): Int {
        val identityId = conversation.identityId
        val memberIds = parseMemberIds(conversation.memberIds)
        val allRoles = roleRepository.getAll().associateBy { it.id }
        val members = memberIds.mapNotNull { id -> allRoles[id]?.let { GroupMember(id, it.name) } }
        val mode = GroupReplyMode.fromId(conversation.replyMode)
        val explicitTarget = mentionedIds.firstOrNull()?.takeIf { it in memberIds }
        val speakers = GroupChatPolicy.resolvedSpeakers(userText, mode, explicitTarget, members)
        if (speakers.isEmpty()) return 0

        val history = dao.getMessages(conversation.id).map { it.toData() }.toMutableList()
        val identity = identityRepository.get(identityId)
        val global = settingsRepository.settings.first()

        for (speaker in speakers) {
            val role = allRoles[speaker.id] ?: continue
            val messageId = insertGeneratingMessage(conversation.id, speaker.id, speaker.name)
            onSpeakerStart(messageId, speaker.name)
            try {
                val snapshot = global.forRole(role)
                val cloud = snapshot.cloud
                if (cloud.enabled && cloud.isTestService) {
                    throw IOException(
                        com.luma.local.util.AppLanguage.tr(
                            "模拟测试服务不能生成群聊回复，请先配置模型。",
                            "Test stub service cannot generate group chat replies. Please configure a model first.",
                        ),
                    )
                }
                if (cloud.enabled && !cloud.isConfigured) {
                    throw IOException(
                        com.luma.local.util.AppLanguage.tr(
                            "云端请求失败：${cloud.configurationIssue}",
                            "Cloud request failed: ${cloud.configurationIssue}",
                        ),
                    )
                }
                val world = worldRepository.promptFor(identityId, speaker.id)
                val preset = promptPresetRepository.get(role.promptPresetId)
                val baseSystem = if (cloud.enabled) {
                    PromptComposer.buildForCloud(snapshot.systemPrompt, role, preset, identity)
                } else {
                    PromptComposer.build(snapshot.systemPrompt, role, preset, identity)
                }
                val systemPrompt = GroupChatPolicy.speakerSystemPrompt(
                    speaker = speaker,
                    baseSystemPrompt = baseSystem,
                    groupTitle = conversation.title,
                    members = members,
                    identityName = identity.name,
                ) + world

                val converted = GroupChatPolicy.requestHistory(
                    history = history,
                    speakerId = speaker.id,
                    members = members,
                    cloud = cloud.enabled,
                    continuePrompt = "请作为「${speaker.name}」继续在群里自然回应。",
                )
                // 用户本轮消息作为当前触发：云端作为 userMessage，本地作为 generate 的 prompt。
                val currentUserMessage = "【用户】${userText.trim()}"
                val answer = if (cloud.enabled) {
                    val historyText = converted.joinToString("\n") { (fromUser, text) ->
                        if (fromUser) text else "（你之前说过）$text"
                    }
                    val instruction = if (historyText.isEmpty()) currentUserMessage else "$historyText\n\n$currentUserMessage"
                    generateViaCloud(cloud, systemPrompt, instruction, snapshot)
                } else {
                    generateViaLocal(snapshot, role, systemPrompt, converted, currentUserMessage, messageId)
                }
                val text = answer.text.ifBlank {
                    com.luma.local.util.AppLanguage.tr("（${speaker.name} 暂时没有回应）", "(${speaker.name} had no reply)")
                }
                onSpeakerDelta(messageId, text)
                dao.updateMessageContent(messageId, text, true, false, answer.thinking, answer.thinkingProvider)
                // 让后续发言人能看到本角色刚刚的回复，避免上下文断层。
                history.add(
                    GroupChatMessageData(
                        senderKind = GroupSenderKind.PERSONA,
                        personaId = speaker.id,
                        speakerName = speaker.name,
                        text = text,
                    ),
                )
            } catch (t: Throwable) {
                dao.updateMessageContent(
                    messageId,
                    t.message ?: com.luma.local.util.AppLanguage.tr("生成失败", "Generation failed"),
                    false,
                    true,
                    "",
                    "",
                )
            }
        }
        dao.touchConversation(conversation.id, System.currentTimeMillis())
        return speakers.size
    }

    private data class GeneratedAnswer(val text: String, val thinking: String = "", val thinkingProvider: String = "")

    private suspend fun generateViaCloud(
        cloud: CloudSettings,
        systemPrompt: String,
        instruction: String,
        snapshot: com.luma.local.domain.LumaSettings,
    ): GeneratedAnswer {
        val builder = StringBuilder()
        val client = CloudChatClient()
        client.stream(
            CloudChatClient.Request(
                baseUrl = cloud.effectiveBaseUrl,
                provider = cloud.provider,
                apiKey = cloud.apiKey,
                model = cloud.effectiveModel,
                systemPrompt = systemPrompt,
                history = emptyList(),
                userMessage = instruction,
                temperature = 0.9f,
                topP = 0.95f,
                maxTokens = snapshot.maxTokens.coerceAtLeast(64),
                thinking = if (cloud.supportsThinkingSwitch) false else null,
            ),
        ).collect { builder.append(it) }
        if (builder.isBlank()) {
            throw IOException(
                com.luma.local.util.AppLanguage.tr(
                    "云端模型没有返回内容，请检查配置或稍后重试。",
                    "Cloud model returned no content. Please check your configuration or try again.",
                ),
            )
        }
        return GeneratedAnswer(builder.toString().trim())
    }

    private suspend fun generateViaLocal(
        snapshot: com.luma.local.domain.LumaSettings,
        role: Role,
        systemPrompt: String,
        converted: List<Pair<Boolean, String>>,
        currentUserMessage: String,
        messageId: Long,
    ): GeneratedAnswer {
        return engine.withSession {
            check(!engine.checking.value) {
                com.luma.local.util.AppLanguage.tr("本地模型正在自检，请稍候", "Local model self-check in progress, please wait")
            }
            val ready = engine.state.value as? ModelRuntimeState.Ready
                ?: error(
                    com.luma.local.util.AppLanguage.tr(
                        "请先加载一个本地模型，或在设置中启用云端模型",
                        "Please load a local model first, or enable a cloud model in Settings",
                    ),
                )
            val model = modelRepository.getById(ready.modelId)
            val perModel = modelSettingsRepository.get(ready.modelId, model?.displayName.orEmpty())
            val effective = perModel.applyTo(snapshot)
            val seedMessages = converted.map { (fromUser, text) -> SeedMessage(fromUser = fromUser, text = text) }
            // 每条群聊回复用独立负 id 会话，避免覆盖聊天主会话的原生上下文。
            val seedId = -(3_000_000L + (messageId % 100_000L))
            engine.invalidateConversation()
            engine.ensureConversation(
                seed = ConversationSeed(
                    conversationId = seedId,
                    messages = seedMessages,
                    systemPrompt = systemPrompt,
                    sampler = SamplerSettings(
                        temperature = effective.temperature,
                        topP = effective.topP,
                        topK = effective.topK,
                    ),
                    enableThinking = false,
                ),
                maxContextTokens = ready.contextTokens.takeIf { it > 0 } ?: 4_096,
            )
            val builder = StringBuilder()
            engine.generate(currentUserMessage, effective.maxTokens.coerceAtLeast(64))
                .collect { builder.append(it) }
            GeneratedAnswer(builder.toString().trim())
        }
    }

    // ---- 备份 / 导入（供 FullBackupRepository 使用）----

    suspend fun getAllConversations(identityId: Long) = dao.getAllConversations(identityId)
    suspend fun getAllMessages(identityId: Long) = dao.getAllMessages(identityId)

    companion object {
        fun parseMemberIds(raw: String): List<Long> =
            raw.split(',').mapNotNull { it.trim().toLongOrNull() }

        private fun GroupMessageEntity.toData() = GroupChatMessageData(
            senderKind = GroupSenderKind.fromId(senderKind),
            personaId = personaId,
            speakerName = speakerName.takeIf { it.isNotBlank() },
            text = text,
            createdAt = createdAt,
            isComplete = isComplete,
            isError = isError,
            localOnly = localOnly,
            mentionedPersonaIds = parseMemberIds(mentionedPersonaIds),
            thinking = thinking,
            thinkingProvider = thinkingProvider,
        )

    }
}
