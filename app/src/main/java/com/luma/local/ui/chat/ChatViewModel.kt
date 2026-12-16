package com.luma.local.ui.chat

import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.data.db.ConversationEntity
import com.luma.local.data.db.ConversationSummary
import com.luma.local.data.db.MessageEntity
import com.luma.local.data.db.MessageEntity.Companion.ROLE_ASSISTANT
import com.luma.local.data.db.MessageEntity.Companion.ROLE_USER
import com.luma.local.data.prefs.ConversationDraftStore
import com.luma.local.data.prefs.ConversationDrafts
import com.luma.local.di.AppContainer
import com.luma.local.domain.BackendPreference
import com.luma.local.agent.AgentOrchestrator
import com.luma.local.agent.AgentRound
import com.luma.local.agent.AgentStep
import com.luma.local.agent.CalculatorTool
import com.luma.local.agent.CloudAgentLlm
import com.luma.local.agent.ConversationSearchTool
import com.luma.local.agent.CrewOrchestrator
import com.luma.local.agent.CurrentTimeTool
import com.luma.local.agent.ToolRegistry
import com.luma.local.domain.EdgeCloudRouter
import com.luma.local.domain.NetworkQuality
import com.luma.local.domain.PrivacyGuard
import com.luma.local.domain.PrivacyScan
import com.luma.local.domain.RouteDecision
import com.luma.local.domain.RouteEnvironment
import com.luma.local.domain.RouteEvidence
import com.luma.local.domain.RouteMode
import com.luma.local.domain.RouteTarget
import com.luma.local.domain.TaskProfile
import com.luma.local.experiment.ExperimentStore
import com.luma.local.experiment.ExperimentTask
import com.luma.local.experiment.ExperimentTasks
import com.luma.local.experiment.GenerationMeta
import com.luma.local.experiment.GenerationRecord
import com.luma.local.experiment.GenerationTrace
import com.luma.local.domain.CloudProviderKind
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Debug
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import com.luma.local.domain.ChatWallpaperStyle
import com.luma.local.data.db.MAX_MESSAGE_ATTACHMENTS
import com.luma.local.data.db.attachmentPaths
import com.luma.local.data.db.encodeAttachmentPaths
import com.luma.local.domain.ClipboardPastePolicy
import com.luma.local.domain.CloudSettings
import com.luma.local.domain.ConversationRolePolicy
import com.luma.local.domain.ConversationRoleState
import com.luma.local.domain.ConversationSparkState
import com.luma.local.domain.LocalTokenEstimator
import com.luma.local.domain.LocationCardPolicy
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.MemorySummaryPolicy
import com.luma.local.domain.PromptComposer
import com.luma.local.domain.PromptPreset
import com.luma.local.domain.Role
import com.luma.local.domain.SamplerSettings
import com.luma.local.domain.SparkPolicy
import com.luma.local.domain.ThoughtLinkPolicy
import com.luma.local.domain.ThoughtLinkState
import com.luma.local.domain.forRole
import com.luma.local.inference.BackendKind
import com.luma.local.inference.CloudChatClient
import com.luma.local.inference.ConversationSeed
import com.luma.local.inference.ModelFormat
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.inference.SeedMessage
import com.luma.local.inference.format
import com.luma.local.inference.AnswerTextFilter
import com.luma.local.inference.answerText
import com.luma.local.inference.splitThinkingAndAnswer
import com.luma.local.util.AppLanguage
import java.io.File
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

class ChatViewModel(private val container: AppContainer) : ViewModel() {

    private val identities = container.identityRepository
    val activeIdentity = identities.active.stateIn(viewModelScope, SharingStarted.Eagerly, com.luma.local.data.db.UserIdentityEntity.DEFAULT)
    val allIdentities = identities.identities.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val identityBusy = MutableStateFlow(false)

    fun switchIdentity(id: Long) {
        if (identityBusy.value || activeIdentity.value.id == id) return
        identityBusy.value = true
        viewModelScope.launch {
            try {
                stopAndAwait()
                stashDraft()
                currentId.value = null
                clearComposer()
                identities.switch(id)
                openIdentityConversation()
            } finally { identityBusy.value = false }
        }
    }

    suspend fun saveIdentity(id: Long?, name: String, bio: String, avatar: Uri?): Long = withContext(Dispatchers.IO) {
        identities.save(id, name, bio, avatar)
    }

    private suspend fun openIdentityConversation() {
        identities.ensureDefault()
        val conversation = chatRepo.mostRecentConversation()
        currentId.value = conversation?.id
        currentConversationRole.value = conversation?.roleId ?: 0L
        currentRoleIdState.value = conversation?.roleId ?: 0L
        restoreDraft(conversation?.id)
        engine.withSession { engine.invalidateConversation() }
    }

    private val chatRepo = container.chatRepository
    private val scheduledRepo = container.scheduledMessageRepository
    private val modelRepo = container.modelRepository
    private val settingsRepo = container.settingsRepository
    private val modelSettingsRepo = container.modelSettingsRepository
    private val roleRepo = container.roleRepository
    private val presetRepo = container.promptPresetRepository
    private val engine = container.engineManager
    val voiceModels = container.voiceModels
    private val voiceRepo = container.voiceConfigRepository
    private val cloudClient = CloudChatClient()
    private var lastAutoSummaryAt: Long? = null
    private var memorySummaryJob: Job? = null

    private val currentId = MutableStateFlow<Long?>(null)
    val currentConversationId: StateFlow<Long?> = currentId.asStateFlow()

    /** 全部本地角色；聊天页据此显示当前角色身份。 */
    val roles: StateFlow<List<Role>> = roleRepo.observeRoles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val currentRoleIdState = MutableStateFlow(0L)
    private val currentConversationRole = MutableStateFlow(0L)
    val currentRoleId: StateFlow<Long> = currentRoleIdState.asStateFlow()

    /** 当前对话绑定的角色；未绑定角色时为 null。 */
    val currentRole: StateFlow<Role?> = combine(roles, currentConversationRole) { list, roleId ->
        if (roleId <= 0L) null else list.firstOrNull { it.id == roleId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 当前会话绑定的角色已被删除：历史只读，禁止用其他身份继续生成。 */
    val currentRoleDeleted: StateFlow<Boolean> = combine(roles, currentConversationRole) { list, roleId ->
        ConversationRolePolicy.stateOf(roleId, list.any { it.id == roleId }) == ConversationRoleState.DELETED
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val conversations: StateFlow<List<ConversationEntity>> = chatRepo.observeConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 首页聊天列表：带最后一条消息预览与消息数。 */
    val summaries: StateFlow<List<ConversationSummary>> = chatRepo.observeSummaries()
        .map { list -> list.map { summary ->
            if (summary.previewRole == ROLE_ASSISTANT) summary.copy(preview = summary.preview?.let(::answerText)?.trim())
            else summary
        } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 历史消息「可见回答」缓存；只在内容变化时重新拆分思考标签。 */
    private val visibleAnswerCache = VisibleAnswerCache()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<MessageEntity>> = currentId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else chatRepo.observeMessages(id) }
        .map { list ->
            // 历史消息内容不变时复用上次结果，避免每次落盘都重扫整段会话。
            list.map(visibleAnswerCache::visible)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 当前角色名下（当前身份隔离）的定时消息，按发送时间倒序。 */
    val scheduledMessages: StateFlow<List<com.luma.local.data.db.ScheduledMessageEntity>> = combine(
        scheduledRepo.observeAll(),
        currentConversationRole,
    ) { list, roleId ->
        if (roleId <= 0L) emptyList() else list.filter { it.roleId == roleId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<LumaSettings> = settingsRepo.settings
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            LumaSettings(),
        )

    val thoughtLinks: StateFlow<Map<Long, ThoughtLinkState>> = settingsRepo.thoughtLinks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val sparkStates: StateFlow<Map<Long, ConversationSparkState>> = settingsRepo.sparkStates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    @Volatile
    private var pendingLocationGuidance: String? = null

    /** UI observes the same role-resolved settings used by request snapshots. */
    val effectiveSettings: StateFlow<LumaSettings> = combine(
        settingsRepo.settings, roleRepo.observeRoles(), currentConversationRole,
    ) { snapshot, list, roleId ->
        snapshot.forRole(list.firstOrNull { it.id == roleId })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LumaSettings())

    private val voiceCallActive = MutableStateFlow(false)
    val localCallSettings = combine(settingsRepo.settings, currentRole) { snapshot, role ->
        snapshot.forLocalCall(role)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LumaSettings())

    fun setVoiceCallActive(active: Boolean) {
        voiceCallActive.value = active
    }

    val runtime: StateFlow<ModelRuntimeState> = engine.state

    private val draftStore = ConversationDraftStore(container.context)
    private val conversationDrafts = ConversationDrafts(draftStore.loadAll())
    val draft = MutableStateFlow("")
    val isGenerating = MutableStateFlow(false)
    val isStopping = MutableStateFlow(false)
    val streamingText = MutableStateFlow("")
    val streamingThinking = MutableStateFlow("")
    val streamingThinkingProvider = MutableStateFlow("")
    val streamingMessageId = MutableStateFlow<Long?>(null)

    /** 竞赛版路由凭证：按消息 id 索引，供聊天页在对应气泡下展示；仅内存、不落盘、不含原文。 */
    private val _routeEvidence = MutableStateFlow<Map<Long, RouteEvidence>>(emptyMap())
    val routeEvidence: StateFlow<Map<Long, RouteEvidence>> = _routeEvidence.asStateFlow()

    /** 待发送的图片附件：已拷贝进应用私有目录的绝对路径；null 表示没有附件。 */
    val pendingAttachments = MutableStateFlow<List<String>>(emptyList())
    private var composerVersion = 0L

    /** 深度思考：开启后注入更强的推理指令，让模型先想清楚再回答。 */
    val deepThinking = MutableStateFlow(false)

    /** 第一条 AI 回复后给出的 3 个快捷回复选项；空表示没有可用的建议。 */
    val quickReplies = MutableStateFlow<List<String>>(emptyList())
    val quickRepliesLoading = MutableStateFlow(false)

    private val greetedConversations = mutableSetOf<Long>()

    private val noticeChannel = Channel<String>(Channel.BUFFERED)
    val notices: Flow<String> = noticeChannel.receiveAsFlow()

    private var generationJob: Job? = null
    private var quickRepliesJob: Job? = null
    private var modelLoadJob: Job? = null

    @Volatile
    private var stopRequested = false

    init {
        identityBusy.value = true
        viewModelScope.launch {
            try { openIdentityConversation() }
            finally { identityBusy.value = false }
        }

        viewModelScope.launch {
            combine(effectiveSettings, localCallSettings, voiceCallActive) { chat, call, inCall ->
                val snapshot = if (inCall) call else chat
                Triple(snapshot.selectedModelId, snapshot.cloud, inCall)
            }.distinctUntilChanged().collect {
                stopAndAwait()
                val snapshot = currentSettingsSnapshot()
                loadModel(effectiveLocalModelId(snapshot))
            }
        }

        // 角色第一句话：进入绑定角色且没有消息的新对话时，由角色主动开场。
        viewModelScope.launch {
            messages.collect { list ->
                val convId = currentId.value ?: return@collect
                val roleId = currentConversationRole.value
                if (list.isNotEmpty() || roleId <= 0L || isGenerating.value) return@collect
                if (!greetedConversations.add(convId)) return@collect
                if (chatRepo.getMessages(convId).isNotEmpty()) return@collect
                val role = roleRepo.get(roleId) ?: return@collect
                val greeting = role.greeting.trim()
                if (greeting.isBlank()) return@collect
                chatRepo.addMessage(convId, ROLE_ASSISTANT, greeting)
                maybeGenerateQuickReplies(convId)
            }
        }

        // 定时消息投递：应用在前台时每 20 秒检查一次到期任务（对齐 iOS 的运行时投递）。
        viewModelScope.launch {
            while (true) {
                runCatching { deliverDueScheduledMessages() }
                kotlinx.coroutines.delay(SCHEDULED_TICK_MILLIS)
            }
        }
    }

    /** 排程一条定时消息；返回错误文案，`null` 表示成功。 */
    suspend fun scheduleMessage(text: String, atMillis: Long): String? {
        val roleId = currentConversationRole.value.takeIf { it > 0L } ?: currentRoleIdState.value
        if (roleId <= 0L) return AppLanguage.tr("请先选择角色", "Select a character first")
        if (roleRepo.get(roleId) == null) {
            return AppLanguage.tr("该角色已被删除，无法安排定时消息。", "This character was deleted; scheduling is unavailable.")
        }
        return scheduledRepo.schedule(roleId, text, atMillis).exceptionOrNull()?.message
    }

    fun cancelScheduledMessage(id: Long) {
        viewModelScope.launch { scheduledRepo.cancel(id) }
    }

    fun retryScheduledMessage(id: Long) {
        viewModelScope.launch { scheduledRepo.retry(id) }
    }

    fun onDraftChange(text: String) {
        draft.value = text
        val conversationId = currentId.value ?: return
        val identityId = activeIdentity.value.id
        conversationDrafts.set(identityId, conversationId, text)
        draftStore.put(identityId, conversationId, text)
    }

    /** 把当前输入框写回所属会话；切换会话/身份前必须调用。 */
    private fun stashDraft() {
        val conversationId = currentId.value ?: return
        val identityId = activeIdentity.value.id
        conversationDrafts.set(identityId, conversationId, draft.value)
        draftStore.put(identityId, conversationId, draft.value)
    }

    /** 恢复目标会话的草稿；没有会话时清空输入框。 */
    private suspend fun restoreDraft(conversationId: Long?) {
        draft.value = conversationId?.let {
            conversationDrafts.get(identities.currentId(), it)
        }.orEmpty()
    }

    private fun discardDraft(identityId: Long, conversationId: Long) {
        conversationDrafts.clear(identityId, conversationId)
        draftStore.remove(identityId, conversationId)
    }

    /** 切换深度思考模式。 */
    fun toggleDeepThinking() {
        deepThinking.value = !deepThinking.value
        emitNotice(
            if (deepThinking.value) AppLanguage.tr("已开启深度思考：回答会更深入，速度会稍慢。", "Deep thinking enabled: deeper answers, slightly slower.")
            else AppLanguage.tr("已关闭深度思考。", "Deep thinking disabled."),
        )
    }

    /** 点击快捷回复：填入输入框供修改，与 iOS「帮助我回复」行为一致。 */
    fun applyQuickReply(text: String) {
        onDraftChange(text.trim())
        quickReplies.value = emptyList()
    }

    /** 兼容旧调用方：直接作为用户消息发送。 */
    fun sendQuickReply(text: String) {
        quickReplies.value = emptyList()
        sendMessage(text.trim(), emptyList(), clearDraft = true)
    }

    fun dismissQuickReplies() {
        quickReplies.value = emptyList()
    }

    // ---- 图片附件 ----

    /**
     * 用户从系统选择器选了图片：逐张拷贝进应用私有目录（content Uri 重启后可能失效），
     * 再挂到待发送附件。最多保留 [MAX_MESSAGE_ATTACHMENTS] 张；任何一张失败都不影响已成功的。
     */
    fun onImagesPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val version = composerVersion
        val existing = pendingAttachments.value
        val slots = (MAX_MESSAGE_ATTACHMENTS - existing.size).coerceAtLeast(0)
        if (slots == 0) {
            emitNotice(AppLanguage.tr("最多只能添加 $MAX_MESSAGE_ATTACHMENTS 张图片。", "You can attach up to $MAX_MESSAGE_ATTACHMENTS images."))
            return
        }
        val wantsMoreThanSlots = uris.size > slots
        val wanted = uris.take(slots)
        viewModelScope.launch(Dispatchers.IO) {
            val copied = mutableListOf<String>()
            wanted.forEachIndexed { index, uri ->
                runCatching {
                    val dir = container.attachmentDir
                    val target = File(dir, "img_${System.currentTimeMillis()}_${index}_${System.nanoTime()}.jpg")
                    container.context.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException(AppLanguage.tr("无法读取所选图片", "Unable to read selected image"))
                    target.absolutePath
                }.onSuccess { copied += it }
                    .onFailure { t ->
                        val msg = t.message?.take(120) ?: AppLanguage.tr("未知错误", "Unknown error")
                        emitNotice(AppLanguage.tr("图片添加失败：$msg", "Failed to add image: $msg"))
                    }
            }
            withContext(Dispatchers.Main) {
                if (composerVersion != version) {
                    copied.forEach { runCatching { File(it).delete() } }
                    return@withContext
                }
                val current = pendingAttachments.value
                val room = (MAX_MESSAGE_ATTACHMENTS - current.size).coerceAtLeast(0)
                val accepted = copied.take(room)
                val dropped = copied.drop(room)
                dropped.forEach { runCatching { File(it).delete() } }
                pendingAttachments.value = current + accepted
                if (wantsMoreThanSlots) {
                    emitNotice(AppLanguage.tr("最多只能添加 $MAX_MESSAGE_ATTACHMENTS 张图片，多余图片已忽略。", "Only $MAX_MESSAGE_ATTACHMENTS images can be attached; extras were ignored."))
                }
                if (accepted.isNotEmpty() && !currentSettingsSnapshot().cloud.enabled && composerVersion == version) {
                    emitNotice(
                        AppLanguage.tr(
                            "当前本地接口仅支持保存图片附件，不能读取图片内容。",
                            "The local engine can save image attachments but cannot read image content yet.",
                        ),
                    )
                }
            }
        }
    }

    fun onImagePicked(uri: Uri?) {
        if (uri == null) return
        onImagesPicked(listOf(uri))
    }

    /**
     * 显式「粘贴」入口：文本并入草稿，图片走与系统选择器相同的拷贝/状态管理。
     * 不做任何剪贴板监听；读取失败由 UI 转成提示。
     */
    fun onClipboardPasted(text: String?, imageUris: List<Uri>) {
        val cleanText = text.orEmpty()
        if (cleanText.isNotBlank()) {
            onDraftChange(ClipboardPastePolicy.mergeDraft(draft.value, cleanText))
        }
        if (imageUris.isNotEmpty()) onImagesPicked(imageUris)
    }

    fun onClipboardUnavailable() {
        emitNotice(AppLanguage.tr("剪贴板没有可粘贴的文本或图片。", "The clipboard has no text or images to paste."))
    }

    fun onClipboardReadFailed(message: String?) {
        val detail = message?.take(120) ?: AppLanguage.tr("无法读取", "cannot read")
        emitNotice(AppLanguage.tr("剪贴板读取失败：$detail", "Clipboard read failed: $detail"))
    }

    /** 移除待发送附件；文件只属于本次待发送状态，删除不会影响已经落库的消息。 */
    fun clearAttachments() {
        composerVersion++
        pendingAttachments.value.forEach { runCatching { File(it).delete() } }
        pendingAttachments.value = emptyList()
    }

    fun clearAttachment() = clearAttachments()

    fun removePendingAttachment(path: String) {
        val current = pendingAttachments.value
        if (path !in current) return
        pendingAttachments.value = current - path
        runCatching { File(path).delete() }
    }

    fun send() {
        sendMessage(draft.value.trim(), pendingAttachments.value, clearDraft = true)
    }

    /** 语音单独发送，保留聊天框草稿和待发送图片。 */
    fun sendVoice(text: String, localOnly: Boolean = false): Boolean =
        sendMessage(text.trim(), emptyList(), clearDraft = false, localVoice = localOnly)

    private fun sendMessage(text: String, attachments: List<String>, clearDraft: Boolean, localVoice: Boolean = false): Boolean {
        if (isGenerating.value || isStopping.value || identityBusy.value) return false
        val attachmentPaths = attachments.filter { it.isNotBlank() }.distinct().take(MAX_MESSAGE_ATTACHMENTS)
        if (text.isEmpty() && attachmentPaths.isEmpty()) return false
        val conversationId = currentId.value ?: run {
            emitNotice(AppLanguage.tr("请先点击新建对话，再发送消息。", "Tap New Chat before sending a message."))
            return false
        }
        // Preserve the synchronous voice-send readiness result; re-read the repositories below
        // before any write, because the eager UI state may still be catching up with a role edit.
        if (!canGenerate(if (localVoice) localCallSettings.value else effectiveSettings.value)) return false
        isGenerating.value = true
        quickRepliesJob?.cancel()
        quickReplies.value = emptyList()
        val content = text.ifBlank { "[图片]" }
        generationJob = viewModelScope.launch {
            try {
                stopQuickReplies()
                val conversation = chatRepo.getConversation(conversationId) ?: return@launch
                if (currentId.value != conversationId || conversation.identityId != identities.currentId()) return@launch
                val role = roleRepo.get(conversation.roleId)
                val roleState = ConversationRolePolicy.stateOf(conversation.roleId, role != null)
                if (!ConversationRolePolicy.canSend(roleState)) {
                    emitNotice(AppLanguage.tr(
                        "该角色已被删除，历史记录仅可查看；请新建对话或选择其他角色。",
                        "This character was deleted. History is read-only; start a new chat or pick another character.",
                    ))
                    return@launch
                }
                val snapshot = requestSettings(role, localVoice)
                if (!canGenerate(snapshot)) return@launch
                chatRepo.addMessage(
                    conversationId,
                    ROLE_USER,
                    content,
                    attachmentUri = attachmentPaths.firstOrNull().orEmpty(),
                    attachmentUris = encodeAttachmentPaths(attachmentPaths),
                    localOnly = localVoice,
                )
                if (clearDraft) {
                    // 用户消息成功落库后才丢弃草稿；落库失败时保留输入与附件，便于重试。
                    // 附件路径已经被消息引用，不能删除文件，只清空待发送状态。
                    draft.value = ""
                    discardDraft(conversation.identityId, conversationId)
                    composerVersion++
                    pendingAttachments.value = emptyList()
                }
                val history = chatRepo.getMessages(conversationId)
                if ((conversation.title == "新对话" || conversation.title == "New chat") && history.count { it.role == ROLE_USER } == 1) {
                    chatRepo.renameConversation(conversationId, content)
                }
                chatRepo.touchConversation(conversationId)
                runGeneration(conversationId, localVoice)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val msg = t.message?.take(160) ?: AppLanguage.tr("未知错误", "Unknown error")
                emitNotice(AppLanguage.tr("发送失败：$msg", "Failed to send: $msg"))
            } finally {
                finishGeneration()
            }
        }
        return true
    }

    private fun canGenerate(snapshot: LumaSettings): Boolean {
        val cloud = snapshot.cloud
        if (cloud.enabled && cloud.isTestService) {
            emitNotice(
                AppLanguage.tr(
                    "当前是验收用模拟服务，不能正常聊天。请在云端模型中配置真实服务商。",
                    "A test stub service is active. Configure a real provider in Cloud Models.",
                ),
            )
            return false
        }
        if (cloud.enabled && !cloud.isConfigured) {
            emitNotice(
                AppLanguage.tr(
                    "云端请求失败：${cloud.configurationIssue}。请完成配置，或手动改用本地模型。",
                    "Cloud request failed: ${cloud.configurationIssue}. Finish setup or switch to a local model.",
                ),
            )
            return false
        }
        if (cloudReady(snapshot)) return true
        if (engine.checking.value) {
            emitNotice(AppLanguage.tr("本地模型正在自检，请稍候。", "Local model self-check in progress. Please wait."))
            return false
        }
        if (!snapshot.isLocalModelReady(runtime.value)) {
            emitNotice(
                if (snapshot.selectedModelId > 0L) {
                    AppLanguage.tr("当前角色的模型尚未就绪，请等待加载完成。", "This character's model is still loading. Please wait.")
                } else {
                    AppLanguage.tr("请先为当前角色选择本地模型或配置云端模型。", "Select a local model or configure a cloud model first.")
                },
            )
            return false
        }
        return true
    }

    private suspend fun requestSettings(role: Role?, localVoice: Boolean): LumaSettings {
        val snapshot = settingsRepo.settings.first()
        return if (localVoice) snapshot.forLocalCall(role) else snapshot.forRole(role)
    }

    private suspend fun currentSettingsSnapshot(): LumaSettings =
        requestSettings(roleRepo.get(currentConversationRole.value), voiceCallActive.value)

    private suspend fun ensureRequestSettings(conversationId: Long, snapshot: LumaSettings, localVoice: Boolean) {
        coroutineContext.ensureActive()
        val conversation = chatRepo.getConversation(conversationId)
            ?: throw CancellationException("Conversation was removed")
        if (currentId.value != conversationId || conversation.identityId != identities.currentId()) {
            throw CancellationException("Conversation changed")
        }
        val latest = requestSettings(roleRepo.get(conversation.roleId), localVoice)
        if (latest.selectedModelId != snapshot.selectedModelId || latest.cloud != snapshot.cloud) {
            throw CancellationException("Role model binding changed")
        }
    }

    private fun finishGeneration() {
        isGenerating.value = false
        streamingMessageId.value = null
        streamingText.value = ""
        streamingThinking.value = ""
        streamingThinkingProvider.value = ""
        stopRequested = false
    }

    fun stop() {
        if (!isGenerating.value || isStopping.value) return
        isStopping.value = true
        viewModelScope.launch { stopAndAwait() }
    }

    fun regenerate() {
        if (isGenerating.value || isStopping.value || identityBusy.value) return
        val conversationId = currentId.value ?: return
        if (!canGenerate(effectiveSettings.value)) return
        isGenerating.value = true
        quickReplies.value = emptyList()
        generationJob = viewModelScope.launch {
            try {
                stopQuickReplies()
                val conversation = chatRepo.getConversation(conversationId) ?: return@launch
                if (currentId.value != conversationId || conversation.identityId != identities.currentId()) return@launch
                val snapshot = settingsRepo.effectiveSettings(roleRepo.get(conversation.roleId))
                if (!canGenerate(snapshot)) return@launch
                val all = chatRepo.getMessages(conversationId)
                val lastAssistant = all.lastOrNull { it.role == ROLE_ASSISTANT } ?: return@launch
                if (lastAssistant.localOnly && snapshot.cloud.enabled) {
                    emitNotice(
                        AppLanguage.tr(
                            "这条回复来自本地通话。请切换到本地聊天模型再重新生成。",
                            "This reply came from a local voice call. Switch to a local model to regenerate.",
                        ),
                    )
                    return@launch
                }
                val startIndex = all.indexOf(lastAssistant)
                all.subList(startIndex, all.size).forEach { chatRepo.deleteMessage(it.id) }
                engine.withSession { engine.invalidateConversation() }
                runGeneration(conversationId, localVoice = lastAssistant.localOnly)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val msg = t.message?.take(160) ?: AppLanguage.tr("未知错误", "Unknown error")
                emitNotice(AppLanguage.tr("重新生成失败：$msg", "Failed to regenerate: $msg"))
            } finally {
                finishGeneration()
            }
        }
    }

    /** 新建对话；传入 roleId 时该对话归入这个角色，形成独立聊天记录。 */
    fun newChat(roleId: Long = currentRoleIdState.value) {
        if (identityBusy.value || isStopping.value) return
        identityBusy.value = true
        viewModelScope.launch {
            try {
                stopAndAwait()
                if (roleId < 0L || (roleId > 0L && roleRepo.get(roleId) == null)) {
                    emitNotice(AppLanguage.tr("角色已不存在，请重新选择角色。", "Character no longer exists. Please select another."))
                    return@launch
                }
                stashDraft()
                clearComposer()
                val id = chatRepo.createConversation("新对话", roleId)
                currentId.value = id
                currentConversationRole.value = roleId
                currentRoleIdState.value = roleId
                restoreDraft(id)
                engine.withSession { engine.invalidateConversation() }
            } finally { identityBusy.value = false }
        }
    }

    /** 切换角色只打开已有历史；没有历史时保留角色上下文，不隐式创建。 */
    fun selectRole(roleId: Long) {
        if (roleId <= 0L || identityBusy.value || isStopping.value) return
        identityBusy.value = true
        viewModelScope.launch {
            try {
                stopAndAwait()
                if (roleRepo.get(roleId) == null) {
                    emitNotice(AppLanguage.tr("角色已不存在，请重新选择角色。", "Character no longer exists. Please select another."))
                    return@launch
                }
                stashDraft()
                clearComposer()
                val target = chatRepo.mostRecentConversationForRole(roleId)
                currentId.value = target?.id
                currentConversationRole.value = roleId
                currentRoleIdState.value = roleId
                restoreDraft(target?.id)
                engine.withSession { engine.invalidateConversation() }
            } finally { identityBusy.value = false }
        }
    }

    private fun clearComposer() {
        draft.value = ""
        clearAttachment()
        quickReplies.value = emptyList()
        quickRepliesLoading.value = false
    }

    fun selectConversation(id: Long) {
        if (currentId.value == id || identityBusy.value || isStopping.value) return
        identityBusy.value = true
        viewModelScope.launch {
            try {
                stopAndAwait()
                val selected = chatRepo.getConversation(id) ?: return@launch
                if (selected.identityId != identities.currentId()) return@launch
                stashDraft()
                clearComposer()
                if (selected.isUnread) chatRepo.setConversationUnread(id, false)
                currentId.value = id
                currentConversationRole.value = selected.roleId
                currentRoleIdState.value = selected.roleId
                restoreDraft(id)
                engine.withSession { engine.invalidateConversation() }
            } finally { identityBusy.value = false }
        }
    }

    fun toggleConversationPinned(id: Long, currentlyPinned: Boolean) {
        viewModelScope.launch { chatRepo.setConversationPinned(id, !currentlyPinned) }
    }

    fun toggleConversationUnread(id: Long, currentlyUnread: Boolean) {
        viewModelScope.launch { chatRepo.setConversationUnread(id, !currentlyUnread) }
    }

    fun editOwnMessage(id: Long, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty() || isGenerating.value) return
        viewModelScope.launch {
            chatRepo.editMessageText(id, clean.take(4000))
        }
    }

    fun setMessageReaction(id: Long, emoji: String) {
        viewModelScope.launch {
            chatRepo.setMessageReaction(id, emoji)
        }
    }

    fun setChatWallpaper(style: ChatWallpaperStyle) {
        viewModelScope.launch { settingsRepo.setChatWallpaper(style) }
    }

    fun setThoughtLink(idea: String, turns: Int) {
        val id = currentId.value ?: return
        val state = ThoughtLinkPolicy.create(idea, turns) ?: return
        viewModelScope.launch {
            settingsRepo.setThoughtLink(id, state)
            emitNotice(
                AppLanguage.tr(
                    "思维连接已开启（剩余 ${state.remainingTurns} 轮）。",
                    "Thought Link enabled (${state.remainingTurns} turns left).",
                ),
            )
        }
    }

    fun clearThoughtLink() {
        val id = currentId.value ?: return
        viewModelScope.launch { settingsRepo.setThoughtLink(id, null) }
    }

    fun sendLocationCard(name: String, note: String?, worldTitle: String?) {
        val payload = LocationCardPolicy.sanitized(name, note, worldTitle) ?: return
        pendingLocationGuidance = "\n\n# 位置卡片说明\n" + LocationCardPolicy.promptGuidance(payload)
        sendMessage(LocationCardPolicy.messageText(payload), emptyList(), clearDraft = false)
    }

    fun sendSpark(title: String, theme: String, thoughtPrompt: String?, applyThoughtTurns: Int?) {
        val convId = currentId.value ?: return
        viewModelScope.launch {
            val next = settingsRepo.recordSpark(convId)
            val cleanThought = thoughtPrompt?.trim().orEmpty()
            if (cleanThought.isNotEmpty() && applyThoughtTurns != null && applyThoughtTurns > 0) {
                ThoughtLinkPolicy.create(cleanThought, applyThoughtTurns)?.let {
                    settingsRepo.setThoughtLink(convId, it)
                }
            }
            val text = SparkPolicy.userMessageText(title, theme, cleanThought.ifEmpty { null }, next.streakDays)
            sendMessage(text, emptyList(), clearDraft = false)
        }
    }

    fun deleteConversation(id: Long) {
        if (identityBusy.value || isStopping.value) return
        identityBusy.value = true
        viewModelScope.launch {
            try {
                if (currentId.value == id) stopAndAwait()
                val identityId = identities.currentId()
                if (chatRepo.getConversation(id)?.identityId != identityId) return@launch
                chatRepo.deleteConversation(id)
                discardDraft(identityId, id)
                greetedConversations.remove(id)
                if (currentId.value == id) {
                    clearComposer()
                    val next = chatRepo.mostRecentConversation()
                    currentId.value = next?.id
                    currentConversationRole.value = next?.roleId ?: 0L
                    currentRoleIdState.value = next?.roleId ?: 0L
                    restoreDraft(next?.id)
                    engine.withSession { engine.invalidateConversation() }
                }
            } finally { identityBusy.value = false }
        }
    }

    fun clearCurrentChat() {
        if (identityBusy.value || isStopping.value) return
        val id = currentId.value ?: return
        identityBusy.value = true
        viewModelScope.launch {
            try {
                stopAndAwait()
                if (chatRepo.getConversation(id)?.identityId != identities.currentId()) return@launch
                clearComposer()
                discardDraft(identities.currentId(), id)
                chatRepo.clearConversation(id)
                engine.withSession { engine.invalidateConversation() }
                emitNotice(AppLanguage.tr("当前对话已清空。", "Current chat cleared."))
            } finally { identityBusy.value = false }
        }
    }

    fun clearAllChats() {
        if (identityBusy.value || isStopping.value) return
        identityBusy.value = true
        viewModelScope.launch {
            try {
                stopAndAwait()
                chatRepo.deleteAll()
                currentId.value = null
                clearComposer()
                val identityId = identities.currentId()
                conversationDrafts.clearIdentity(identityId)
                draftStore.clearIdentity(identityId)
                currentConversationRole.value = 0L
                currentRoleIdState.value = 0L
                engine.withSession { engine.invalidateConversation() }
                emitNotice(AppLanguage.tr("当前身份的聊天记录已删除。", "Chat history cleared for the current identity."))
            } finally { identityBusy.value = false }
        }
    }

    fun deleteMessage(id: Long) {
        viewModelScope.launch { chatRepo.deleteMessage(id) }
    }

    // ---- 语音对话（阶段 D）----

    /** 语音弹层读取生效配置（角色级 → 全局默认）。 */
    suspend fun effectiveVoiceConfig(roleId: Long) = voiceRepo.effective(roleId)

    suspend fun saveVoiceConfig(config: com.luma.local.data.db.VoiceConfigEntity) =
        withContext(Dispatchers.IO) { voiceRepo.save(config) }

    /** 模型管理页调用：释放内存。 */
    fun unloadModel() {
        viewModelScope.launch {
            stopAndAwait()
            val loading = modelLoadJob
            loading?.cancel()
            withContext(NonCancellable) {
                if (loading?.isCompleted == false) runCatching { engine.stopGeneration() }
                loading?.join()
            }
            if (modelLoadJob === loading) modelLoadJob = null
            engine.withSession { engine.unload() }
            emitNotice(AppLanguage.tr("模型已卸载，内存已释放。", "Model unloaded and memory freed."))
        }
    }

    /** 模型管理页调用：重新加载当前选中的模型。 */
    fun loadSelectedModel() {
        viewModelScope.launch {
            val snapshot = currentSettingsSnapshot()
            loadModel(effectiveLocalModelId(snapshot))
        }
    }

    fun checkLocalModel(id: Long) {
        if (id <= 0L || engine.checking.value || identityBusy.value || isStopping.value) return
        viewModelScope.launch {
            stopAndAwait()
            // Checking a model must not rewrite the global preference or the role binding.
            loadModel(id, forceCheck = true)
        }
    }

    private suspend fun runLocalCheck(model: com.luma.local.data.db.ModelEntity, ready: ModelRuntimeState.Ready) {
        val dao = container.modelCheckDao
        dao.upsert(
            com.luma.local.data.db.ModelCheckEntity(
                model.id,
                "running",
                AppLanguage.tr("正在检查文字回复与短篇创作链路", "Checking text reply and short writing pipeline"),
                System.currentTimeMillis(),
            ),
        )
        try {
            val outputs = mutableListOf<String>()
            kotlinx.coroutines.withTimeout(60_000) {
                listOf("Reply with READY.", "Write one short sentence about a quiet morning.").forEachIndexed { i, prompt ->
                    engine.ensureConversation(ConversationSeed(
                        conversationId=-(9_000_000L+model.id*10+i),messages=emptyList(),
                        systemPrompt="Answer the request briefly.",sampler=SamplerSettings(0.2f,0.9f,20),enableThinking=false,
                    ),ready.contextTokens.takeIf{it>0} ?: 2048)
                    val text=StringBuilder()
                    engine.generate(prompt,24).collect{text.append(it)}
                    check(text.isNotBlank()) { AppLanguage.tr("模型返回空内容", "Model returned empty output") }
                    outputs += text.toString().take(100)
                    engine.invalidateConversation()
                }
            }
            dao.upsert(
                com.luma.local.data.db.ModelCheckEntity(
                    model.id,
                    "passed",
                    AppLanguage.tr(
                        "文字回复和创作请求均返回非空文字。仅验证生成链路，不代表内容准确性。",
                        "Both reply and writing checks returned non-empty text. Only verifies generation, not accuracy.",
                    ),
                    System.currentTimeMillis(),
                ),
            )
        } catch(t: Throwable) {
            val reason = t.message?.take(120) ?: AppLanguage.tr("生成超时或被中断", "Generation timed out or was interrupted")
            dao.upsert(
                com.luma.local.data.db.ModelCheckEntity(
                    model.id,
                    "failed",
                    AppLanguage.tr("自检未通过：$reason", "Self-check failed: $reason"),
                    System.currentTimeMillis(),
                ),
            )
            if(t is CancellationException && t !is kotlinx.coroutines.TimeoutCancellationException) throw t
        } finally { engine.invalidateConversation() }
    }

    private fun loadModel(selectedId: Long, forceCheck: Boolean = false) {
        val previous = modelLoadJob
        previous?.cancel()
        modelLoadJob = viewModelScope.launch {
            // A cancelled native self-check can still hold the session lock. Stop and await it
            // before touching the engine; never unload concurrently with prepare/generate.
            if (previous != null) {
                withContext(NonCancellable) {
                    if (!previous.isCompleted) runCatching { engine.stopGeneration() }
                    previous.join()
                }
            }
            stopAndAwait()
            val snapshot = currentSettingsSnapshot()
            val effectiveId = effectiveLocalModelId(snapshot)
            if (!forceCheck && effectiveId != selectedId) return@launch
            engine.withSession {
                coroutineContext.ensureActive()
                engine.invalidateConversation()
                if (selectedId <= 0L) {
                    engine.unload()
                    return@withSession
                }
                val model = modelRepo.getById(selectedId)
                if (model == null) {
                    engine.unload()
                    emitNotice(AppLanguage.tr("所选模型不存在，请重新导入。", "Selected model not found. Please re-import."))
                    return@withSession
                }
                val perModel = modelSettingsRepo.get(model.id, model.displayName)
                // 本地推理优化：加载前内存预检 + 加载标记（进程中途被杀时下次启动可发现）。
                val guarded = snapshot.edgeCloud.enabled && snapshot.edgeCloud.loadGuard
                if (guarded) {
                    val verdict = container.loadGuard.precheck(model.sizeBytes)
                    if (!verdict.allowed) {
                        engine.unload()
                        verdict.message?.let(::emitNotice)
                        container.modelCheckDao.upsert(
                            com.luma.local.data.db.ModelCheckEntity(model.id, "failed", verdict.message.orEmpty(), System.currentTimeMillis()),
                        )
                        return@withSession
                    }
                    container.loadGuard.beginLoad(model.id)
                }
                engine.checking.value = true
                try {
                    val result = engine.prepare(model, perModel.applyTo(snapshot))
                    if (guarded) container.loadGuard.endLoad()
                    coroutineContext.ensureActive()
                    if (result is ModelRuntimeState.Ready) {
                        modelRepo.touch(model.id)
                        if (forceCheck || container.modelCheckDao.get(model.id)?.status != "passed") {
                            runLocalCheck(model, result)
                        }
                    } else if (result is ModelRuntimeState.Error) {
                        container.modelCheckDao.upsert(
                            com.luma.local.data.db.ModelCheckEntity(
                                model.id,
                                "failed",
                                AppLanguage.tr("加载失败：${result.message}", "Load failed: ${result.message}"),
                                System.currentTimeMillis(),
                            ),
                        )
                    }
                } finally { engine.checking.value = false }
            }
            if (forceCheck) {
                val restore = currentSettingsSnapshot()
                val restoreId = effectiveLocalModelId(restore)
                if (restoreId != selectedId) {
                    // Schedule outside this job so loadModel never awaits itself.
                    viewModelScope.launch { loadModel(restoreId) }
                }
            }
        }
    }

    private suspend fun stopQuickReplies() {
        val job = quickRepliesJob ?: return
        job.cancel()
        withContext(NonCancellable) {
            if (!job.isCompleted) runCatching { engine.stopGeneration() }
            job.join()
        }
        if (quickRepliesJob === job) quickRepliesJob = null
        quickRepliesLoading.value = false
    }

    private suspend fun stopAndAwait() {
        val job = generationJob
        val suggestions = quickRepliesJob
        val summary = memorySummaryJob
        if (
            job?.isCompleted != false &&
            suggestions?.isCompleted != false &&
            summary?.isCompleted != false &&
            !isGenerating.value
        ) {
            isStopping.value = false
            return
        }
        stopRequested = true
        isStopping.value = true
        // Cancel the actual running jobs, not whichever provider is selected now. A role may
        // already have switched from cloud to local (or vice versa) when this executes.
        job?.cancel()
        suggestions?.cancel()
        // 自动记忆摘要同样占用引擎会话锁：切换角色/身份时必须一起停掉，
        // 否则旧会话的摘要可能阻塞新角色加载，或在切换后继续弹出旧会话通知。
        summary?.cancel()
        withContext(NonCancellable) {
            runCatching { engine.stopGeneration() }
            job?.join()
            suggestions?.join()
            summary?.join()
        }
        if (generationJob === job) generationJob = null
        if (quickRepliesJob === suggestions) quickRepliesJob = null
        if (memorySummaryJob === summary) memorySummaryJob = null
        finishGeneration()
        quickRepliesLoading.value = false
        isStopping.value = false
    }

    /**
     * 从数据库历史构建原生会话，然后流式生成最后一条用户消息的回复。
     * 会话（Context）由 LiteRT-LM 原生对象维护，因此多轮上下文不会丢失。
     */
    private suspend fun runGeneration(conversationId: Long, localVoice: Boolean = false) {
        var assistantId: Long? = null
        // 竞赛版实验指标：仅在设置开启时创建；finally 里统一落盘。
        var trace: GenerationTrace? = null
        var traceInput = ""
        var traceSucceeded = false
        var traceError: String? = null
        var requiredAny: List<String> = emptyList()
        // 竞赛版路由凭证：在发送 / 回退位置采集结构化信号，finally 汇总后交给聊天页展示。
        var plannedRoute: RouteDecision? = null
        var routeEvidenceAnchorId: Long? = null
        var sensitiveFoundCount = 0
        var cloudAttempted = false
        var cloudCharsSentCount = 0
        var sensitiveRedactedCount = 0
        var fallbackUsedFlag = false
        var localPathRan = false
        val builder = StringBuilder()
        val thinkingBuilder = StringBuilder()
        var thinkingProvider = ""
        try {
            // The persisted conversation owns the role, never a potentially switched UI role.
            val conversation = chatRepo.getConversation(conversationId) ?: return
            if (conversation.identityId != identities.currentId() || currentId.value != conversationId) return
            val role = roleRepo.get(conversation.roleId)
            if (ConversationRolePolicy.stateOf(conversation.roleId, role != null) == ConversationRoleState.DELETED) {
                throw IllegalStateException(AppLanguage.tr("角色已被删除，不能继续生成。", "This character was deleted; generation is unavailable."))
            }
            val snapshot = requestSettings(role, localVoice)
            val cloud = snapshot.cloud
            if (cloud.enabled && (cloud.isTestService || !cloud.isConfigured))
                throw java.io.IOException(
                    if (cloud.isTestService) AppLanguage.tr("云端请求失败：模拟服务不能用于正常聊天。", "Cloud request failed: test stub service cannot be used for chat.")
                    else AppLanguage.tr("云端请求失败：${cloud.configurationIssue}", "Cloud request failed: ${cloud.configurationIssue}"),
                )
            val identity = identities.get(conversation.identityId)
            val preset = presetRepo.get(role?.promptPresetId ?: 0L)

            val world = container.worldRepository.promptFor(identity.id, conversation.roleId)
            // 隐私判定用「云端口径」的记忆上下文（超集），保证路由看到的是可能出云的全部文本。
            val memoryTexts = container.memoryRepository.promptFor(identity.id, conversation.roleId, cloud = cloudReady(snapshot))
            val activeThought = settingsRepo.thoughtLinks.first()[conversationId]
            val thoughtPrompt = ThoughtLinkPolicy.promptBlock(activeThought).orEmpty()
            val locationPrompt = pendingLocationGuidance.orEmpty().also { pendingLocationGuidance = null }
            val extraContext = world + memoryTexts + thoughtPrompt + locationPrompt
            val messages = chatRepo.getMessages(conversationId)
            val privacyText = messages.joinToString("\n") { it.content } + "\n" + extraContext
            // 竞赛版：端云协同路由（隐私 → 网络 → 任务复杂度 → 用户偏好）；原版保持「角色绑定云端就走云端」。
            val edge = snapshot.edgeCloud
            val route = routeGeneration(snapshot, lastUserInput = messages.lastOrNull { it.role == ROLE_USER }?.content.orEmpty(), privacyText, localVoice)
            val privacyScan = PrivacyGuard.scan(privacyText)
            // 路由凭证只在实际端云路由生效时采集（原版 / 关闭端云 / 语音通话沿用原行为，不显示卡片）。
            val edgeRoutingActive = edge.enabled && !localVoice
            if (edgeRoutingActive) {
                plannedRoute = route
                sensitiveFoundCount = privacyScan.matches.size
                routeEvidenceAnchorId = messages.lastOrNull { it.role == ROLE_USER }?.id
            }
            val useCloud = route.useCloud
            val all = messages.modelHistory(useCloud).filter { it.content.isNotBlank() }
            val lastUserIndex = all.indexOfLast { it.role == ROLE_USER }
            if (lastUserIndex < 0) return
            val lastUser = all[lastUserIndex]
            trace = if (edge.enabled && edge.metricsEnabled) GenerationTrace(
                GenerationMeta(
                    target = route.target.name,
                    reasons = route.reasons.map { it.name },
                    mode = (trial?.mode ?: edge.mode).name,
                    privacyPolicy = edge.privacy.name,
                    model = if (useCloud) cloud.effectiveModel else (modelRepo.getById(snapshot.selectedModelId)?.displayName ?: ""),
                    provider = if (useCloud) cloud.provider.name else "local",
                    complexity = TaskProfile(input = lastUser.content).complexity,
                    inputChars = privacyText.length,
                    sensitiveFound = privacyScan.matches.size,
                    agent = when {
                        !useCloud || cloud.provider == CloudProviderKind.ANTHROPIC -> "none"
                        edge.multiAgent -> "crew"
                        edge.agentMode -> "cloud_tools"
                        else -> "none"
                    },
                    taskId = trial?.taskId,
                    arm = trial?.mode?.name,
                    priceInCnyPerMTok = cloudPrice(cloud.provider.name)?.first,
                    priceOutCnyPerMTok = cloudPrice(cloud.provider.name)?.second,
                ),
                pssKb = { Debug.getPss().toLong() },
            ) else null
            requiredAny = ExperimentTasks.byId(trial?.taskId.orEmpty())?.requiredAny.orEmpty()
            if (route.isBlocked) throw IllegalStateException(blockedMessage(route))
            if (route.needsUserApproval) throw IllegalStateException(needsApprovalMessage(privacyScan))
            if (!useCloud && !localModelReady(snapshot))
                throw IllegalStateException(AppLanguage.tr("当前角色的模型尚未加载完成", "This character's model is still loading"))
            // 云端多模态模型可以直读图片；本地纯文本模型只注入占位提示。
            val imagePaths = lastUser.attachmentPaths()
            val hasImage = imagePaths.isNotEmpty()
            val userImages = if (useCloud && hasImage) imagePaths else emptyList()
            var prompt = when {
                !hasImage -> lastUser.content
                userImages.isNotEmpty() -> lastUser.content.ifBlank {
                    if (imagePaths.size > 1) "请看看这几张图片，然后自然地回应我。" else "请看看这张图片，然后自然地回应我。"
                }
                else -> "（本地接口不支持读取图片。请明确说明无法看图，不要猜测图片中的任何内容）\n${lastUser.content}"
            }
            val seed = all.subList(0, lastUserIndex)
                .filter { it.role == ROLE_USER || (it.isComplete && !it.isError) }
                .map { SeedMessage(fromUser = it.role == ROLE_USER, text = it.content) }

            assistantId = chatRepo.addMessage(conversationId, ROLE_ASSISTANT, "", isComplete = false, localOnly = localVoice)
            if (edgeRoutingActive) routeEvidenceAnchorId = assistantId
            streamingMessageId.value = assistantId
            streamingText.value = ""
            streamingThinking.value = ""
            streamingThinkingProvider.value = ""
            var lastUiEmit = 0L
            val deepSuffix = if (deepThinking.value) "\n\n$DEEP_THINKING_PROMPT" else ""
            val allowThinkingDisplay = snapshot.showProviderThinking

            if (useCloud) {
                var persisted = false
                cloudAttempted = true
                try {
                ensureRequestSettings(conversationId, snapshot, localVoice)
                val tagFilter = AnswerTextFilter()
                // 云端路径：使用当前角色指定的服务商协议，SSE 流式（支持思考摘要与正文分离）。
                val baseRequest = CloudChatClient.Request(
                    baseUrl = cloud.effectiveBaseUrl,
                    apiKey = cloud.apiKey,
                    model = cloud.effectiveModel,
                    systemPrompt = PromptComposer.buildForCloud(snapshot.systemPrompt, role, preset, identity) + extraContext + deepSuffix,
                    history = seed,
                    userMessage = prompt,
                    userImages = userImages,
                    temperature = snapshot.temperature,
                    topP = snapshot.topP,
                    maxTokens = snapshot.maxTokens,
                    thinking = if(cloud.supportsThinkingSwitch)deepThinking.value else null,
                    provider = cloud.provider,
                )
                // 隐私保护：敏感内容出云前替换为占位符，原文只留在本机内存；回复展示前再还原。
                val batch = if (edge.enabled && privacyScan.hasSensitive) {
                    PrivacyGuard.redactAll(listOf(baseRequest.systemPrompt) + seed.map { it.text } + prompt)
                } else {
                    null
                }
                val request = if (batch == null) baseRequest else baseRequest.copy(
                    systemPrompt = batch.texts[0],
                    history = seed.mapIndexed { index, message -> message.copy(text = batch.texts[1 + index]) },
                    userMessage = batch.texts.last(),
                )
                traceInput = request.systemPrompt + "\n" + request.history.joinToString("\n") { it.text } + "\n" + request.userMessage
                trace?.cloudCharsSent = traceInput.length
                trace?.sensitiveRedacted = batch?.placeholders?.size ?: 0
                cloudCharsSentCount = traceInput.length
                sensitiveRedactedCount = batch?.placeholders?.size ?: 0

                suspend fun emitUi(force: Boolean) {
                    // UI 节流：每个 token 都置值会让整页重录+全部玻璃重新滤镜，约 90ms 刷一次足够流畅。
                    val now = SystemClock.elapsedRealtime()
                    if (force || now - lastUiEmit > 90L) {
                        lastUiEmit = now
                        streamingText.value = builder.toString()
                        if (allowThinkingDisplay) {
                            streamingThinking.value = thinkingBuilder.toString()
                            streamingThinkingProvider.value = thinkingProvider
                        }
                    }
                }
                suspend fun acceptText(delta: String) {
                    val visible = tagFilter.accept(delta)
                    val taggedThinking = tagFilter.takeThinking()
                    if (taggedThinking.isNotEmpty() && allowThinkingDisplay) {
                        thinkingBuilder.append(taggedThinking)
                        if (thinkingProvider.isEmpty()) thinkingProvider = AppLanguage.tr("模型思考过程", "Model thinking")
                    }
                    if (visible.isNotEmpty()) {
                        builder.append(visible)
                        trace?.onText(visible)
                    }
                    emitUi(false)
                }

                val agentEnabled = edge.enabled && cloud.provider != CloudProviderKind.ANTHROPIC && (edge.agentMode || edge.multiAgent)
                if (agentEnabled) {
                    // 智能体模式：有界 ReAct 循环（计算器 / 时间 / 会话检索）；多智能体时在起草阶段执行「专业起草 → 审核 → 修订」。
                    val registry = ToolRegistry(
                        listOf(
                            CalculatorTool,
                            CurrentTimeTool(),
                            ConversationSearchTool { seed.map { (if (it.fromUser) "user" else "assistant") to it.text } },
                        ),
                    )
                    val llm = CloudAgentLlm(cloudClient, request)
                    val steps: List<AgentStep> = if (edge.multiAgent) {
                        val crew = CrewOrchestrator(llm, registry).run(request.userMessage, request.history)
                        builder.append(crew.finalText)
                        trace?.onText(crew.finalText)
                        crew.steps
                    } else {
                        AgentOrchestrator(llm, registry).run(
                            AgentRound(
                                systemPrompt = request.systemPrompt,
                                history = request.history,
                                userMessage = request.userMessage,
                                tools = registry.specs(),
                                transcript = emptyList(),
                            ),
                        ) { acceptText(it) }.steps
                    }
                    steps.forEach { trace?.onTool(it.ok) }
                } else {
                    cloudClient.streamEvents(request)
                        .buffer(Channel.UNLIMITED)
                        .flowOn(Dispatchers.IO)
                        .collect { event ->
                            when (event) {
                                is CloudChatClient.StreamEvent.Thinking -> {
                                    if (allowThinkingDisplay) {
                                        thinkingBuilder.append(event.delta)
                                        if (thinkingProvider.isEmpty()) thinkingProvider = event.providerLabel
                                    }
                                }
                                is CloudChatClient.StreamEvent.Text -> acceptText(event.delta)
                                // 普通聊天不带工具定义，服务端不会返回工具调用；出现时按不支持处理，忽略即可。
                                is CloudChatClient.StreamEvent.ToolCall -> Unit
                            }
                        }
                }
                val tail = tagFilter.finish()
                val tailThinking = tagFilter.takeThinking()
                if (tailThinking.isNotEmpty() && allowThinkingDisplay) {
                    thinkingBuilder.append(tailThinking)
                    if (thinkingProvider.isEmpty()) thinkingProvider = AppLanguage.tr("模型思考过程", "Model thinking")
                }
                if (tail.isNotEmpty()) builder.append(tail)
                emitUi(true)
                if (batch != null && batch.placeholders.isNotEmpty()) {
                    val restored = PrivacyGuard.restore(builder.toString(), batch.placeholders)
                    builder.setLength(0)
                    builder.append(restored)
                }
                streamingText.value = builder.toString()
                if (allowThinkingDisplay) {
                    streamingThinking.value = thinkingBuilder.toString()
                    streamingThinkingProvider.value = thinkingProvider
                }
                // 云端路径不做中途落盘，结束后一次性写库
                persistAssistantResult(
                    conversationId,
                    assistantId,
                    builder,
                    thinking = if (allowThinkingDisplay) thinkingBuilder.toString().trim() else "",
                    thinkingProvider = if (allowThinkingDisplay) thinkingProvider else "",
                    suggestReplies = !localVoice,
                )
                persisted = true
                traceSucceeded = builder.isNotBlank()
                return
                } catch (t: Throwable) {
                    // 端云协同：云端失败且策略允许回退、本地模型就绪时，改走本地重新生成。
                    val canFallBack = t !is CancellationException && edge.enabled && route.allowFallback &&
                        snapshot.edgeCloud.fallbackEnabled && !persisted && localModelReady(snapshot)
                    if (!canFallBack) throw t
                    emitNotice(AppLanguage.tr("云端请求失败，已回退到本地模型。", "Cloud request failed; falling back to the local model."))
                    trace?.fallbackUsed = true
                    fallbackUsedFlag = true
                    builder.clear()
                    thinkingBuilder.clear()
                    thinkingProvider = ""
                    streamingText.value = ""
                    streamingThinking.value = ""
                    if (hasImage) prompt = "（本地接口不支持读取图片。请明确说明无法看图，不要猜测图片中的任何内容）\n${lastUser.content}"
                }
            }

            // GPU 生成失败自动回退：部分设备的 OpenCL 缺失只在生成阶段才暴露
            // （加载阶段探测不到），此时登记失败、按 CPU 后端重新加载并重试一次。
            localPathRan = true
            var gpuFallbackAttempted = false
            while (true) {
                try {
            engine.withSession {
            // 本地路径：原生引擎会话。
            val ready = engine.state.value as? ModelRuntimeState.Ready
                ?: throw IllegalStateException(AppLanguage.tr("模型尚未加载完成", "Model is not loaded yet"))
            check(localModelReady(snapshot, ready)) { AppLanguage.tr("当前角色的模型尚未加载完成", "This character's model is still loading") }
            val model = modelRepo.getById(ready.modelId)
            // 每个模型使用自己的一套推理参数，互不覆盖。
            val perModel = modelSettingsRepo.get(ready.modelId, model?.displayName.orEmpty())
            val effective = perModel.applyTo(snapshot)
            val thinkingSupported = model?.format == ModelFormat.LITERTLM
            val systemPrompt = PromptComposer.build(perModel.systemPrompt, role, preset, identity) + extraContext + deepSuffix

            engine.ensureConversation(
                seed = ConversationSeed(
                    conversationId = conversationId,
                    messages = seed,
                    systemPrompt = systemPrompt,
                    sampler = SamplerSettings(
                        temperature = effective.temperature,
                        topP = effective.topP,
                        topK = effective.topK,
                    ),
                    enableThinking = (perModel.enableThinking || deepThinking.value) && thinkingSupported,
                ),
                maxContextTokens = ready.contextTokens.takeIf { it > 0 } ?: 4_096,
            )

            ensureRequestSettings(conversationId, snapshot, localVoice)
            check(localModelReady(snapshot, engine.state.value)) { AppLanguage.tr("当前角色的模型尚未加载完成", "This character's model is still loading") }
            var lastPersisted = 0L
            traceInput = systemPrompt + "\n" + seed.joinToString("\n") { it.text } + "\n" + prompt
            engine.generate(prompt, effective.maxTokens)
                .buffer(Channel.UNLIMITED)
                .flowOn(Dispatchers.Default)
                .collect { chunk ->
                    builder.append(chunk)
                    trace?.onText(chunk)
                    // UI 节流：避免逐 token 触发整页重录，落盘节流保持不变。
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUiEmit > 90L) { lastUiEmit = now; streamingText.value = builder.toString() }
                    if (now - lastPersisted > 1_200L) {
                        lastPersisted = now
                        chatRepo.updateMessage(assistantId, builder.toString(), false)
                    }
                }
            streamingText.value = builder.toString()
            val estIn = LocalTokenEstimator.estimateTokens(systemPrompt + "\n" + seed.joinToString("\n") { it.text } + "\n" + prompt)
            val estOut = LocalTokenEstimator.estimateTokens(builder.toString())
            settingsRepo.recordLocalTokenUsage(estIn, estOut)

            persistAssistantResult(conversationId, assistantId, builder, suggestReplies = !localVoice)
            traceSucceeded = builder.isNotBlank()
            }
                    break
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    if (gpuFallbackAttempted || !isGpuGenerationFailure(t)) throw t
                    val readyNow = engine.state.value as? ModelRuntimeState.Ready ?: throw t
                    if (readyNow.backend != BackendKind.GPU) throw t
                    gpuFallbackAttempted = true
                    emitNotice(AppLanguage.tr("GPU 生成失败，正在回退到 CPU 重试…", "GPU generation failed; falling back to CPU…"))
                    engine.noteGpuFailure(readyNow.modelId)
                    val fbModel = modelRepo.getById(readyNow.modelId)
                    if (fbModel == null) throw t
                    val fbPerModel = modelSettingsRepo.get(fbModel.id, fbModel.displayName)
                    val fbReady = engine.prepare(fbModel, fbPerModel.applyTo(snapshot).copy(backend = BackendPreference.CPU))
                    if (fbReady !is ModelRuntimeState.Ready) throw t
                    // 丢弃 GPU 尝试产生的半截输出，重试会从重建的会话重新生成。
                    builder.clear()
                }
            }
        } catch (t: Throwable) {
            val id = assistantId
            if (t is CancellationException) {
                withContext(NonCancellable) {
                    if (id != null) chatRepo.updateMessage(id, builder.toString(), false)
                }
                if (!stopRequested) throw t
            } else {
                // 云端客户端抛出的 IOException 已带可读原因；其余按本地引擎错误归类。
                val friendly = if (t is java.io.IOException) {
                    t.message?.take(240) ?: AppLanguage.tr("云端请求失败，请检查网络与配置。", "Cloud request failed. Check your network and API settings.")
                } else {
                    friendlyError(t)
                }
                withContext(NonCancellable) {
                    if (id != null) {
                        if (builder.isBlank()) {
                            chatRepo.updateMessage(id, friendly, true, isError = true)
                        } else {
                            chatRepo.updateMessage(id, builder.toString(), false)
                        }
                    }
                }
                emitNotice(friendly)
                traceError = friendly
            }
        } finally {
            val t = trace
            if (t != null) {
                // 指标落盘不能被取消打断；记录里不含对话原文。
                val record = t.finish(traceSucceeded, traceError, builder.toString(), traceInput, requiredAny)
                withContext(NonCancellable) { runCatching { experiments.add(record) } }
                lastTrialRecord = record
            }
            val planned = plannedRoute
            val anchor = routeEvidenceAnchorId
            // 仅在实际走到某条确定路线时记录凭证；「每次询问需授权」「本地未就绪」等提前停止不产生卡片。
            if (planned != null && anchor != null && (planned.isBlocked || cloudAttempted || localPathRan)) {
                val evidence = RouteEvidence.resolve(
                    planned = planned,
                    sensitiveFound = sensitiveFoundCount,
                    cloudAttempted = cloudAttempted,
                    cloudCharsSent = cloudCharsSentCount,
                    sensitiveRedacted = sensitiveRedactedCount,
                    fallbackUsed = fallbackUsedFlag,
                )
                _routeEvidence.value = (_routeEvidence.value + (anchor to evidence)).let { map ->
                    if (map.size > MAX_ROUTE_EVIDENCE) map.entries.drop(map.size - MAX_ROUTE_EVIDENCE).associate { it.key to it.value } else map
                }
            }
            finishGeneration()
        }
    }

    // ── 竞赛版：端云协同路由 / 隐私保护 / 智能体 / 实验系统 / 本地推理优化 ──

    /** 对照实验进行中的单次试验：强制路由模式，并把指标归到该任务与分组。 */
    private class Trial(val taskId: String, val mode: RouteMode)

    private val experiments: ExperimentStore get() = container.experimentStore

    @Volatile
    private var trial: Trial? = null
    private var lastTrialRecord: GenerationRecord? = null
    private var idleUnloadJob: Job? = null
    private var unloadedWhileIdle = false

    val experimentBusy = MutableStateFlow(false)
    val experimentProgress = MutableStateFlow<String?>(null)
    val experimentResult = MutableStateFlow<List<GenerationRecord>>(emptyList())

    init {
        viewModelScope.launch {
            val interrupted = withContext(Dispatchers.IO) { container.loadGuard.takeInterrupted() }
            if (interrupted != null) {
                emitNotice(AppLanguage.tr(
                    "检测到上次本地模型加载未正常结束（进程可能被系统回收），已恢复为可加载状态。",
                    "The last local model load did not finish (the process may have been killed). Loading is available again.",
                ))
            }
        }
        // 本地推理优化：退到后台并闲置一段时间后卸载模型释放原生内存，回到前台再按需加载。
        viewModelScope.launch {
            container.inForeground.collect { foreground ->
                idleUnloadJob?.cancel()
                if (foreground) {
                    if (unloadedWhileIdle) {
                        unloadedWhileIdle = false
                        loadModel(effectiveLocalModelId(settingsRepo.settings.first()))
                    }
                    return@collect
                }
                idleUnloadJob = launch {
                    delay(IDLE_UNLOAD_MS)
                    val snapshot = settingsRepo.settings.first()
                    if (!snapshot.edgeCloud.enabled || !snapshot.edgeCloud.idleUnload) return@launch
                    if (isGenerating.value || isStopping.value || voiceCallActive.value) return@launch
                    if (runtime.value !is ModelRuntimeState.Ready) return@launch
                    engine.withSession {
                        engine.invalidateConversation()
                        engine.unload()
                        unloadedWhileIdle = true
                    }
                }
            }
        }
    }

    /**
     * 竞赛版：按「隐私 → 网络 → 任务复杂度 → 用户偏好」决定本次生成走本地还是云端。
     * [privacyText] 是本次可能出云的全部文本（历史、世界观、记忆、当前输入）。
     * 关闭端云协同或本地语音通话时，沿用原版行为：角色绑定了云端就走云端。
     */
    private suspend fun routeGeneration(snapshot: LumaSettings, lastUserInput: String, privacyText: String, localVoice: Boolean): RouteDecision {
        val cloudOk = cloudReady(snapshot)
        val edge = snapshot.edgeCloud
        if (!edge.enabled || localVoice) {
            return RouteDecision(if (cloudOk) RouteTarget.CLOUD else RouteTarget.LOCAL, emptyList(), false, false, false)
        }
        val ready = runtime.value as? ModelRuntimeState.Ready
        val localModel = if (snapshot.selectedModelId > 0L) modelRepo.getById(snapshot.selectedModelId) else null
        val environment = RouteEnvironment(
            network = currentNetworkQuality(),
            availableMemoryMb = container.loadGuard.memory().first shr 20,
            localModelMb = (localModel?.sizeBytes ?: 0L) shr 20,
            localModelReady = snapshot.selectedModelId > 0L && ready != null && ready.modelId == snapshot.selectedModelId,
            cloudReady = cloudOk,
        )
        return EdgeCloudRouter.decide(
            TaskProfile(input = lastUserInput, needsTools = edge.agentMode),
            environment,
            trial?.mode ?: edge.mode,
            edge.privacy,
            PrivacyGuard.scan(privacyText),
            edge.fallbackEnabled,
        )
    }

    /** 原版：云端角色不持有本地模型就绪状态；竞赛版端云协同时只看「所选本地模型是否已加载」。 */
    private fun localModelReady(snapshot: LumaSettings, state: ModelRuntimeState = runtime.value): Boolean =
        if (snapshot.edgeCloud.enabled) snapshot.selectedModelId > 0L && state is ModelRuntimeState.Ready && state.modelId == snapshot.selectedModelId
        else snapshot.isLocalModelReady(state)

    /** 竞赛版端云协同时，云端角色也让本地模型保持加载，以便走本地或失败回退。 */
    private fun effectiveLocalModelId(snapshot: LumaSettings): Long =
        if (snapshot.cloud.enabled && !keepsLocalWarm(snapshot)) -1L else snapshot.selectedModelId

    private fun keepsLocalWarm(snapshot: LumaSettings): Boolean =
        snapshot.edgeCloud.enabled && snapshot.selectedModelId > 0L && when (snapshot.edgeCloud.mode) {
            RouteMode.CLOUD_ONLY, RouteMode.CLOUD_PREFERRED -> false
            else -> true
        }

    /** 当前网络质量：无网络 / 未验证或下行 < 2Mbps 视为差 / 其余良好；读取失败记为未知。 */
    private fun currentNetworkQuality(): NetworkQuality {
        val manager = container.context.getSystemService(ConnectivityManager::class.java) ?: return NetworkQuality.UNKNOWN
        val caps = try {
            manager.activeNetwork?.let(manager::getNetworkCapabilities)
        } catch (_: SecurityException) {
            null
        } ?: return NetworkQuality.OFFLINE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return NetworkQuality.OFFLINE
        val down = caps.linkDownstreamBandwidthKbps
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) || down in 1 until POOR_NETWORK_KBPS) return NetworkQuality.POOR
        return NetworkQuality.GOOD
    }

    private fun blockedMessage(decision: RouteDecision): String {
        val labels = decision.reasons.joinToString("；") { AppLanguage.tr(it.labelZh, it.labelEn) }
        return AppLanguage.tr(
            "已停止生成：内容不会发往云端，且没有可用的本地模型。原因：$labels",
            "Generation stopped: the content will not be sent to the cloud and no local model is available. Reasons: $labels",
        )
    }

    private fun needsApprovalMessage(scan: PrivacyScan): String = AppLanguage.tr(
        "这条消息及上下文包含 ${scan.matches.size} 处敏感信息，按当前隐私策略需要授权后才能发送到云端。" +
            "请在「设置 › 竞赛功能」把隐私策略改为「脱敏后上云」或「仅本地」，或切换为仅本地模式。",
        "This message and its context contain ${scan.matches.size} sensitive item(s). The current privacy policy requires approval " +
            "before anything leaves the device. Change the policy in Settings › Competition to Redact or Local only, or switch to Local-only mode.",
    )

    private fun cloudPrice(provider: String): Pair<Double, Double>? = experiments.prices.value[provider]

    /**
     * 对照实验：在新建的独立会话里，对「每个路由分组 × 每个任务」各生成一次并记录指标。
     * 分组通过 [trial] 强制生效；不可用的一端会留下失败记录，这正是要测的现象之一。
     */
    fun runExperiment(
        tasks: List<ExperimentTask> = ExperimentTasks.all,
        arms: List<RouteMode> = ExperimentTasks.defaultArms,
    ): Boolean {
        if (experimentBusy.value || isGenerating.value || isStopping.value || identityBusy.value) return false
        experimentBusy.value = true
        viewModelScope.launch {
            val collected = ArrayList<GenerationRecord>()
            try {
                newChat()
                identityBusy.first { !it }
                for (arm in arms) for (task in tasks) {
                    experimentProgress.value = "${arm.labelZh} · ${task.title}"
                    trial = Trial(task.id, arm)
                    lastTrialRecord = null
                    if (!sendMessage(task.prompt, emptyList(), clearDraft = false)) break
                    withTimeoutOrNull(TRIAL_TIMEOUT_MS) { isGenerating.first { !it } }
                    lastTrialRecord?.let(collected::add)
                }
                emitNotice(AppLanguage.tr(
                    "对照实验完成：${collected.size} 条记录，可在「设置 › 竞赛功能」查看统计并导出 CSV。",
                    "Experiment finished: ${collected.size} records. See statistics and export CSV in Settings › Competition.",
                ))
            } finally {
                trial = null
                experimentProgress.value = null
                experimentBusy.value = false
                experimentResult.value = collected
            }
        }
        return true
    }

    /** 生成结束后统一落盘：空回复标记错误，否则写完整内容并刷新会话时间。 */
    private suspend fun persistAssistantResult(
        conversationId: Long,
        assistantId: Long,
        builder: StringBuilder,
        thinking: String = "",
        thinkingProvider: String = "",
        suggestReplies: Boolean,
    ) {
        val raw = builder.toString()
        val (inlineThinking, cleanAnswer) = splitThinkingAndAnswer(raw)
        val mergedThinking = when {
            thinking.isNotBlank() && inlineThinking.isNotBlank() -> "$thinking\n$inlineThinking"
            thinking.isNotBlank() -> thinking
            else -> inlineThinking
        }
        val finalContent = if (inlineThinking.isNotBlank()) cleanAnswer.trimStart() else raw
        if (finalContent.isBlank()) {
            chatRepo.updateMessage(assistantId, AppLanguage.tr("模型没有返回任何内容。", "The model returned an empty response."), true, isError = true)
            emitNotice(AppLanguage.tr("模型没有返回任何内容，请检查模型与配置。", "The model returned nothing. Check your model and settings."))
        } else {
            val allowThinking = settingsRepo.settings.first().showProviderThinking
            chatRepo.updateMessage(
                id = assistantId,
                content = finalContent,
                isComplete = true,
                isError = false,
                thinking = if (allowThinking) mergedThinking else "",
                thinkingProvider = if (allowThinking && mergedThinking.isNotBlank()) {
                    thinkingProvider.ifBlank { AppLanguage.tr("模型思考过程", "Model thinking") }
                } else {
                    ""
                },
            )
            // 仅在回复成功完成时扣减思维连接剩余轮次，归零自动失效（对齐 iOS）。
            val activeThought = settingsRepo.thoughtLinks.first()[conversationId]
            if (activeThought != null) {
                settingsRepo.setThoughtLink(conversationId, ThoughtLinkPolicy.decrementAfterCompletedTurn(activeThought))
            }
        }
        chatRepo.touchConversation(conversationId)
        val latestSettings = settingsRepo.settings.first()
        // Voice calls keep all model requests on device, including follow-up suggestions.
        if (suggestReplies && latestSettings.replyAssistEnabled) {
            maybeGenerateQuickReplies(conversationId, manual = false)
        }
        if (suggestReplies && latestSettings.memorySummary.enabled) {
            maybeAutoSummarizeMemory(conversationId)
        }
    }

    /** 手动触发「帮我回复」或「换一组」建议（对齐 iOS ChatComposer Reply Assist）。 */
    fun requestQuickReplies() {
        val convId = currentId.value ?: return
        if (isGenerating.value || isStopping.value) return
        maybeGenerateQuickReplies(convId, manual = true)
    }

    // ---- 定时消息投递（对齐 iOS ChatStore.deliverDueRoleMessages）----

    private suspend fun deliverDueScheduledMessages() {
        val now = System.currentTimeMillis()
        for (item in scheduledRepo.due(now)) {
            if (item.status == com.luma.local.data.db.ScheduledMessageEntity.STATUS_SENDING &&
                now - item.lastAttemptAtMillis < com.luma.local.data.repo.ScheduledMessageRepository.RETRY_BACKOFF_MILLIS
            ) {
                continue
            }
            if (item.roleId > 0L && roleRepo.get(item.roleId) == null) {
                scheduledRepo.markFailed(
                    item.id,
                    AppLanguage.tr("角色已删除，定时消息未投递", "Character deleted; scheduled message skipped"),
                    item.retryCount + 1,
                )
                continue
            }
            val existing = chatRepo.mostRecentConversationForRole(item.roleId)
            val conversation = if (existing != null && existing.identityId == item.identityId) {
                existing
            } else {
                val newId = chatRepo.createConversation("新对话", item.roleId, identityId = item.identityId)
                chatRepo.getConversation(newId) ?: continue
            }
            if (conversation.identityId != item.identityId) continue
            scheduledRepo.markSending(item, now)
            var delivered = false
            try {
                if (!chatRepo.hasScheduledMessage(conversation.id, item.id)) {
                    chatRepo.addMessage(
                        conversation.id,
                        ROLE_USER,
                        item.text,
                        scheduledMessageId = item.id,
                    )
                    if (conversation.title == "新对话" || conversation.title == "New chat") {
                        chatRepo.renameConversation(conversation.id, item.text.replace('\n', ' ').take(40))
                    }
                    chatRepo.touchConversation(conversation.id)
                }
                scheduledRepo.markSent(item.id, conversation.id)
                delivered = true
                // 当前会话空闲时走正常流式链路，其它会话用一次性生成，避免抢占输入区。
                if (currentId.value == conversation.id && !isGenerating.value && !isStopping.value) {
                    isGenerating.value = true
                    generationJob = viewModelScope.launch {
                        try {
                            runGeneration(conversation.id)
                        } finally {
                            finishGeneration()
                        }
                    }
                } else if (currentId.value != conversation.id) {
                    generateScheduledReply(conversation.id)
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val message = t.message?.take(240)
                    ?: AppLanguage.tr("定时消息发送失败", "Scheduled message failed")
                if (delivered) {
                    // 消息已落库，只有回复生成失败：保留「已发送」，仅提示。
                    emitNotice(AppLanguage.tr("定时消息已发送，但回复生成失败：$message", "Message sent, but reply failed: $message"))
                } else {
                    scheduledRepo.markFailed(item.id, message, item.retryCount + 1)
                }
            }
        }
    }

    /** 后台为定时消息生成一条回复并落库（不占用当前会话的流式状态）。 */
    private suspend fun generateScheduledReply(conversationId: Long) {
        val conversation = chatRepo.getConversation(conversationId) ?: return
        val role = roleRepo.get(conversation.roleId) ?: return
        val identity = identities.get(conversation.identityId)
        val snapshot = requestSettings(role, false)
        val cloud = snapshot.cloud
        if (cloud.enabled && (cloud.isTestService || !cloud.isConfigured)) {
            throw java.io.IOException(
                if (cloud.isTestService) AppLanguage.tr("云端测试服务不能用于正常聊天", "Test stub service cannot be used for chat")
                else AppLanguage.tr("云端请求失败：${cloud.configurationIssue}", "Cloud request failed: ${cloud.configurationIssue}"),
            )
        }
        val useCloud = cloudReady(snapshot)
        if (!useCloud && !snapshot.isLocalModelReady(runtime.value)) {
            throw IllegalStateException(AppLanguage.tr("当前角色的模型尚未加载完成", "This character's model is still loading"))
        }
        val all = chatRepo.getMessages(conversationId).filter { it.content.isNotBlank() }
        val lastUserIndex = all.indexOfLast { it.role == ROLE_USER }
        if (lastUserIndex < 0) return
        val lastUser = all[lastUserIndex]
        val seed = all.subList(0, lastUserIndex)
            .filter { it.role == ROLE_USER || (it.isComplete && !it.isError) }
            .map { SeedMessage(fromUser = it.role == ROLE_USER, text = it.content) }
        val preset = presetRepo.get(role.promptPresetId)
        val world = container.worldRepository.promptFor(conversation.identityId, conversation.roleId)
        val memories = container.memoryRepository.promptFor(conversation.identityId, conversation.roleId, cloud = useCloud)
        val baseSystem = if (useCloud) {
            PromptComposer.buildForCloud(snapshot.systemPrompt, role, preset, identity)
        } else {
            PromptComposer.build(snapshot.systemPrompt, role, preset, identity)
        }
        val systemPrompt = baseSystem + world + memories
        val messageId = chatRepo.addMessage(conversationId, ROLE_ASSISTANT, "", isComplete = false)
        try {
            val raw = StringBuilder()
            if (useCloud) {
                CloudChatClient().stream(
                    CloudChatClient.Request(
                        baseUrl = cloud.effectiveBaseUrl,
                        apiKey = cloud.apiKey,
                        model = cloud.effectiveModel,
                        systemPrompt = systemPrompt,
                        history = seed,
                        userMessage = lastUser.content.ifBlank { "请自然地继续这段对话。" },
                        temperature = snapshot.temperature,
                        topP = snapshot.topP,
                        maxTokens = snapshot.maxTokens,
                        thinking = if (cloud.supportsThinkingSwitch) false else null,
                        provider = cloud.provider,
                    ),
                ).collect { raw.append(it) }
            } else {
                engine.withSession {
                    val ready = engine.state.value as? ModelRuntimeState.Ready
                        ?: throw IllegalStateException(AppLanguage.tr("本地模型未就绪", "Local model is not ready"))
                    if (!snapshot.isLocalModelReady(ready)) {
                        throw IllegalStateException(AppLanguage.tr("本地模型未就绪", "Local model is not ready"))
                    }
                    engine.ensureConversation(
                        seed = ConversationSeed(
                            conversationId = -(5_000_000L + conversationId),
                            messages = seed,
                            systemPrompt = systemPrompt,
                            sampler = SamplerSettings(snapshot.temperature, snapshot.topP, snapshot.topK),
                            enableThinking = false,
                        ),
                        maxContextTokens = ready.contextTokens.takeIf { it > 0 } ?: 4_096,
                    )
                    engine.generate(lastUser.content.ifBlank { "请自然地继续这段对话。" }, snapshot.maxTokens)
                        .collect { raw.append(it) }
                    engine.invalidateConversation()
                }
            }
            val (thinking, answer) = splitThinkingAndAnswer(raw.toString())
            chatRepo.updateMessage(
                messageId,
                answer.ifBlank { AppLanguage.tr("（角色暂时没有回应）", "(No reply)") },
                true,
                false,
                thinking,
                "",
            )
            chatRepo.touchConversation(conversationId)
        } catch (t: Throwable) {
            chatRepo.updateMessage(
                messageId,
                t.message ?: AppLanguage.tr("生成失败", "Generation failed"),
                false,
                true,
            )
            throw t
        }
    }

    // ---- 独立记忆自动总结（对齐 iOS MemorySummaryPolicy）----

    private fun maybeAutoSummarizeMemory(conversationId: Long) {
        if (voiceCallActive.value) return
        memorySummaryJob?.cancel()
        memorySummaryJob = viewModelScope.launch {
            runCatching {
                val conversation = chatRepo.getConversation(conversationId) ?: return@launch
                if (conversation.identityId != identities.currentId()) return@launch
                val msgs = chatRepo.getMessages(conversationId)
                val lastUser = msgs.lastOrNull { it.role == ROLE_USER }?.content?.trim().orEmpty()
                if (lastUser.isEmpty()) return@launch
                val role = roleRepo.get(conversation.roleId)
                if (conversation.roleId > 0L && role == null) return@launch
                val snapshot = settingsRepo.effectiveSettings(role)
                val useCloud = cloudReady(snapshot)
                val now = System.currentTimeMillis()
                if (!MemorySummaryPolicy.shouldSummarize(lastUser, snapshot.memorySummary, useCloud, now, lastAutoSummaryAt)) {
                    return@launch
                }
                val world = if (role != null) container.worldRepository.worldForRole(conversation.identityId, role.id) else null
                val prompt = MemorySummaryPolicy.instruction(lastUser, world?.setting?.title, world?.setting?.description)
                val out = StringBuilder()
                if (useCloud) {
                    val cloud = snapshot.cloud
                    CloudChatClient().stream(
                        CloudChatClient.Request(
                            baseUrl = cloud.effectiveBaseUrl,
                            apiKey = cloud.apiKey,
                            model = cloud.effectiveModel,
                            systemPrompt = MemorySummaryPolicy.SYSTEM_PROMPT,
                            history = emptyList(),
                            userMessage = prompt,
                            temperature = 0.2f,
                            topP = 0.9f,
                            maxTokens = 200,
                            thinking = if (cloud.supportsThinkingSwitch) false else null,
                            provider = cloud.provider,
                        ),
                    ).collect { out.append(it) }
                } else {
                    if (engine.checking.value) return@launch
                    engine.withSession {
                        val ready = engine.state.value as? ModelRuntimeState.Ready ?: return@withSession
                        if (!snapshot.isLocalModelReady(ready)) return@withSession
                        val sideId = -(4_000_000L + conversationId)
                        engine.ensureConversation(
                            seed = ConversationSeed(
                                conversationId = sideId,
                                messages = emptyList(),
                                systemPrompt = MemorySummaryPolicy.SYSTEM_PROMPT,
                                sampler = SamplerSettings(0.2f, 0.9f, 40),
                                enableThinking = false,
                            ),
                            maxContextTokens = ready.contextTokens.takeIf { it > 0 } ?: 4_096,
                        )
                        engine.generate(prompt, 200).collect { out.append(it) }
                        engine.invalidateConversation()
                    }
                }
                lastAutoSummaryAt = System.currentTimeMillis()
                val parsed = MemorySummaryPolicy.parse(out.toString()) ?: return@launch
                // 生成结束后若已切换角色/身份，取消的摘要不得再落库。
                coroutineContext.ensureActive()
                val saved = container.memoryRepository.saveAutoIfUnique(
                    identityId = conversation.identityId,
                    title = parsed.first,
                    content = parsed.second,
                    roleId = role?.id,
                    worldId = world?.setting?.id,
                )
                if (
                    saved &&
                    currentId.value == conversationId &&
                    conversation.identityId == identities.currentId()
                ) {
                    emitNotice(AppLanguage.tr("已自动提炼记忆：${parsed.first}", "Auto-saved memory: ${parsed.first}"))
                }
            }
        }
    }

    // ---- 快捷回复 ----

    /**
     * 生成 [$QUICK_REPLY_MAX_SUGGESTIONS] 条用户可选的回复。
     * 自动触发仅在会话首条完成回复时生效；用户点击「帮我回复 / 换一组」时（[manual] = true）任意轮次均可触发。
     * 条数/字数与 iOS `ReplyAssistPolicy` 对齐。
     */
    private fun maybeGenerateQuickReplies(conversationId: Long, manual: Boolean = false) {
        if (voiceCallActive.value) return
        val previous = quickRepliesJob
        previous?.cancel()
        quickRepliesJob = viewModelScope.launch {
            try {
                if (previous != null) {
                    if (!previous.isCompleted) engine.stopGeneration()
                    previous.join()
                }
                if (currentId.value != conversationId || isStopping.value) return@launch
                val conversation = chatRepo.getConversation(conversationId) ?: return@launch
                if (conversation.identityId != identities.currentId()) return@launch
                val msgs = chatRepo.getMessages(conversationId)
                val assistants = msgs.filter { it.role == ROLE_ASSISTANT && it.isComplete && !it.isError }
                if (!manual && assistants.size != 1) {
                    quickReplies.value = emptyList()
                    return@launch
                }
                if (manual && msgs.isEmpty()) return@launch
                val role = roleRepo.get(conversation.roleId)
                if (conversation.roleId > 0L && role == null) return@launch
                val preset = presetRepo.get(role?.promptPresetId ?: 0L)
                val snapshot = settingsRepo.effectiveSettings(role)
                quickRepliesLoading.value = true
                val identity = identities.get(conversation.identityId)
                val suggestions = generateQuickReplies(conversationId, snapshot, role, preset, msgs, identity)
                coroutineContext.ensureActive()
                // Only the originating conversation can receive these suggestions.
                if (currentId.value == conversationId && !isGenerating.value && !isStopping.value) {
                    quickReplies.value = suggestions
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (currentId.value == conversationId) quickReplies.value = emptyList()
            } finally {
                quickRepliesLoading.value = false
            }
        }
    }

    private suspend fun generateQuickReplies(
        conversationId: Long,
        snapshot: LumaSettings,
        role: Role?,
        preset: PromptPreset?,
        msgs: List<MessageEntity>,
        identity: com.luma.local.data.db.UserIdentityEntity,
    ): List<String> {
        val system = "你是聊天的用户「${identity.name}」（${identity.bio}）。根据角色（${role?.name?.ifBlank { null } ?: "对方"}）最新的回复，" +
            "给出 $QUICK_REPLY_MAX_SUGGESTIONS 条用户接下来可以发送的消息。要求：口语化、简短（不超过 $QUICK_REPLY_MAX_CHARS 个字）、贴合上下文与双方关系。" +
            "只输出 $QUICK_REPLY_MAX_SUGGESTIONS 行，每行一条，不要编号、不要引号、不要任何解释。"
        if(engine.checking.value && !snapshot.cloud.enabled)return emptyList()
        val recent = msgs.modelHistory(snapshot.cloud.enabled).takeLast(6)
            .filter { it.role == ROLE_USER || (it.isComplete && !it.isError) }
            .map { SeedMessage(fromUser = it.role == ROLE_USER, text = it.content) }
        val out = StringBuilder()
        val cloud = snapshot.cloud
        if(cloud.enabled && (cloud.isTestService || !cloud.isConfigured))return emptyList()
        if (cloudReady(snapshot)) {
            ensureRequestSettings(conversationId, snapshot, localVoice = false)
            CloudChatClient().stream(
                CloudChatClient.Request(
                    baseUrl = cloud.effectiveBaseUrl,
                    apiKey = cloud.apiKey,
                    model = cloud.effectiveModel,
                    systemPrompt = system,
                    history = recent,
                    userMessage = "请生成 $QUICK_REPLY_MAX_SUGGESTIONS 条回复选项。",
                    temperature = 0.9f,
                    topP = snapshot.topP,
                    maxTokens = 200,
                    thinking = if(cloud.supportsThinkingSwitch)false else null,
                    provider = cloud.provider,
                ),
            ).collect { out.append(it) }
        } else {
            engine.withSession {
            val ready = engine.state.value as? ModelRuntimeState.Ready ?: return@withSession
            if (!snapshot.isLocalModelReady(ready)) return@withSession
            coroutineContext.ensureActive()
            val model = modelRepo.getById(ready.modelId)
            val perModel = modelSettingsRepo.get(ready.modelId, model?.displayName.orEmpty())
            val effective = perModel.applyTo(snapshot)
            val sideId = -(3_000_000L + (role?.id ?: 0L))
            engine.ensureConversation(
                seed = ConversationSeed(
                    conversationId = sideId,
                    messages = recent,
                    systemPrompt = system,
                    sampler = SamplerSettings(
                        temperature = effective.temperature,
                        topP = effective.topP,
                        topK = effective.topK,
                    ),
                    enableThinking = false,
                ),
                maxContextTokens = ready.contextTokens.takeIf { it > 0 } ?: 4_096,
            )
            ensureRequestSettings(conversationId, snapshot, localVoice = false)
            if (!snapshot.isLocalModelReady(engine.state.value)) return@withSession
            engine.generate("请生成 $QUICK_REPLY_MAX_SUGGESTIONS 条回复选项。", 300).collect { out.append(it) }
            engine.invalidateConversation()
            }
        }
        return out.toString().lines()
            .map { it.trim().trimStart('-', '*', '•').trim() }
            .map { it.replace(QUICK_REPLY_NUMBERING, "") }
            .map { it.replace(QUICK_REPLY_BRACKET, "") }
            .map { it.replace(QUICK_REPLY_PREFIX, "") }
            .filter { it.isNotBlank() && !it.endsWith("：") && !it.endsWith(":") }
            .filter { it.isNotBlank() && it.length <= QUICK_REPLY_PARSE_MAX_CHARS }
            .distinct()
            .take(QUICK_REPLY_MAX_SUGGESTIONS)
    }

    companion object {
        /** 本地模型闲置多久后卸载（退到后台且空闲）。 */
        const val IDLE_UNLOAD_MS = 10 * 60 * 1000L
        /** 下行带宽低于该值（Kbps）或网络未验证时，视为弱网。 */
        const val POOR_NETWORK_KBPS = 2_000
        /** 对照实验单次试验的超时。 */
        const val TRIAL_TIMEOUT_MS = 5 * 60 * 1000L
        /** 路由凭证内存索引上限，超出后丢弃最早条目，避免长会话无限增长。 */
        const val MAX_ROUTE_EVIDENCE = 512
        /**
         * 快捷回复建议条数（对齐 iOS `ReplyAssistPolicy.maxSuggestions = 4`）。
         * 生成提示词、清洗上限与 UI 展示共用，避免散落的魔法数字。
         */
        const val QUICK_REPLY_MAX_SUGGESTIONS = 4
        /** 每条建议的字数要求（对齐 iOS prompt「每条不超过 28 个字」）。 */
        const val QUICK_REPLY_MAX_CHARS = 28
        /** 解析时容忍的单行最大长度（对齐 iOS `ReplyAssistPolicy.parse` 的 50）。 */
        const val QUICK_REPLY_PARSE_MAX_CHARS = 50

        // 快捷回复清洗正则：编译一次复用，避免逐行重复构造。
        private val QUICK_REPLY_NUMBERING = Regex("^[0-9０-９]+[.、．:：)]\\s*")
        private val QUICK_REPLY_BRACKET = Regex("^\\[[^\\]]*\\]\\s*[:：]?\\s*")
        private val QUICK_REPLY_PREFIX = Regex("^(选项|回复|用户)\\s*[一二三0-9]?\\s*[:：]?\\s*")

        /** 定时消息投递轮询间隔（对齐 iOS 运行时投递的检查节奏）。 */
        const val SCHEDULED_TICK_MILLIS = 20_000L

        /** 深度思考模式追加的系统指令。 */
        const val DEEP_THINKING_PROMPT =
            "# 深度思考模式\n" +
                "本次回答请先在心里进行逐步推理：仔细理解对方话语的表面意思与潜在情绪，" +
                "权衡几种可能的回应方向后选择最合适的一种，再组织回答。" +
                "回答本身保持自然、贴合角色，不要输出机械的分步推理清单或\"思考过程\"标签。"
    }

    /** 云端模型是否已启用并配置完整（此时即使没有本地模型也能聊天）。 */
    private fun cloudReady(snapshot: LumaSettings = effectiveSettings.value): Boolean =
        snapshot.cloud.let { it.enabled && it.isConfigured && !it.isTestService }

    /** 云端连续失败时，用户可在错误提示条上点「改用本地」一键回落。 */
    fun disableCloud() {
        if (identityBusy.value || isStopping.value) return
        identityBusy.value = true
        viewModelScope.launch {
            try {
                stopAndAwait()
                val role = roleRepo.get(currentConversationRole.value)
                if (role?.modelSource == "cloud") {
                    val global = settingsRepo.settings.first()
                    val local = modelRepo.getById(role.defaultModelId)
                        ?: modelRepo.getById(global.selectedModelId)
                        ?: modelRepo.mostRecent()
                    if (local == null) {
                        emitNotice(AppLanguage.tr("尚无可用的本地模型，请先导入并在角色详情中选择。", "No local model available. Import one and select it in character settings."))
                        return@launch
                    }
                    roleRepo.saveModelBinding(role.id, "local", local.id, role.cloudProviderId, role.cloudModel)
                } else {
                    settingsRepo.setCloudEnabled(false)
                }
                emitNotice(
                    AppLanguage.tr(
                        "已切回本地模型模式；云端配置保留，可随时在角色详情或设置中重新启用。",
                        "Switched back to local mode. Cloud config is saved and can be re-enabled anytime.",
                    ),
                )
            } finally { identityBusy.value = false }
        }
    }

    private fun friendlyError(t: Throwable): String {
        val raw = t.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            lower.contains("memory") || lower.contains("alloc") ->
                AppLanguage.tr("内存不足，生成中断。请关闭其他应用或换用更小的模型。", "Out of memory. Close other apps or try a smaller model.")
            lower.contains("token") || lower.contains("context") || lower.contains("kv cache") ->
                AppLanguage.tr("上下文已超出模型的容量，请清空对话或缩短输入后重试。", "Context limit exceeded. Clear the chat or shorten your input.")
            raw.isBlank() -> AppLanguage.tr("生成失败，请重试。", "Generation failed. Please try again.")
            else -> AppLanguage.tr("生成失败：${raw.take(200)}", "Generation failed: ${raw.take(200)}")
        }
    }

    private fun emitNotice(message: String) {
        noticeChannel.trySend(message)
    }

    override fun onCleared() {
        super.onCleared()
        stashDraft()
        // 离开应用时不主动销毁引擎，交由进程生命周期；但取消进行中的生成任务。
        generationJob?.cancel()
        quickRepliesJob?.cancel()
        memorySummaryJob?.cancel()
    }
}

internal fun List<MessageEntity>.modelHistory(cloud: Boolean): List<MessageEntity> =
    filterNot { cloud && it.localOnly }.map { it.withVisibleAnswer() }

internal fun LumaSettings.forLocalCall(role: Role?): LumaSettings = copy(
    // 通话只走本机模型（localOnly），但角色自己的本地模型要优先于全局默认，
    // 否则云端角色会把通话静默切到另一台模型，听起来像换了个人。
    selectedModelId = when {
        role == null -> selectedModelId
        role.defaultModelId > 0L -> role.defaultModelId
        else -> selectedModelId
    },
    cloud = CloudSettings(),
)

/** A Ready state from the previous role is not readiness for the newly selected model. */
internal fun LumaSettings.isLocalModelReady(state: ModelRuntimeState): Boolean =
    !cloud.enabled && selectedModelId > 0L &&
        state is ModelRuntimeState.Ready && state.modelId == selectedModelId

/**
 * 判断异常是否为 GPU 生成阶段的失败（OpenCL 缺失、GPU 驱动错误等）。
 * 沿 cause 链聚合全部消息后匹配关键字，避免嵌套包装异常漏判。
 */
internal fun isGpuGenerationFailure(t: Throwable): Boolean {
    val text = buildString {
        var e: Throwable? = t
        while (e != null) {
            append(e.message.orEmpty()).append(' ')
            e = e.cause
        }
    }.lowercase()
    return listOf("opencl", "gpu", "cuda", "vulkan", "metal").any { it in text }
}

