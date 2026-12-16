package com.luma.local.ui.roles

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.di.AppContainer
import com.luma.local.domain.Role
import com.luma.local.domain.ChatAvatarStyle
import com.luma.local.domain.ChatWallpaperStyle
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.RoleVoiceTimbreStore
import com.luma.local.domain.forRole
import com.luma.local.R
import com.luma.local.data.db.ConversationEntity
import com.luma.local.data.db.ModelEntity
import com.luma.local.data.repo.MemoryRepository
import com.luma.local.inference.CloudChatClient
import com.luma.local.ui.chat.ChatWallpaperDialog
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaAlertDialog
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.theme.Luma
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 从聊天页点开角色后的「角色资料卡」。对应 iOS 的 iMessage Contact Info：
 * 只读资料 + 快捷动作 + 会话信息；编辑走独立的 [RoleEditScreen]，不再把资料卡变成编辑表单。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RoleChatSettingsViewModel(
    private val container: AppContainer,
    private val roleId: Long,
    private val conversationId: Long = 0L,
) : ViewModel() {

    private val roleRepo = container.roleRepository

    private val _role = MutableStateFlow<Role?>(null)
    val role: StateFlow<Role?> = _role.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _describing = MutableStateFlow(false)
    val describing: StateFlow<Boolean> = _describing.asStateFlow()

    private val _avatarDescription = MutableStateFlow<String?>(null)
    val avatarDescription: StateFlow<String?> = _avatarDescription.asStateFlow()

    private val _worldId = MutableStateFlow<Long?>(null)

    val models: StateFlow<List<ModelEntity>> = container.modelRepository.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val settings: StateFlow<LumaSettings> = container.settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LumaSettings())
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** 聊天页传入的会话；缺省时回退到该角色最近的会话。 */
    val conversation: StateFlow<ConversationEntity?> = container.chatRepository.observeConversations()
        .map { list ->
            if (conversationId > 0L) {
                list.firstOrNull { it.id == conversationId }
            } else {
                list.firstOrNull { it.roleId == roleId } ?: list.firstOrNull()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 与 iOS「独立记忆」一致：按当前身份 + 角色 + 世界观过滤。 */
    val memoryCount: StateFlow<Int> = combine(
        container.identityRepository.activeId.flatMapLatest { id -> container.memoryRepository.observe(id) },
        _worldId,
    ) { entries, worldId ->
        MemoryRepository.matchingMemories(entries, roleId.takeIf { it > 0L }, worldId).size
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** 只读展示当前解析出来的回复模型，不在此页修改。 */
    val replyModelName: StateFlow<String> = combine(_role, settings, models) { current, snapshot, availableModels ->
        val effective = snapshot.forRole(current)
        val localName = availableModels.firstOrNull { it.id == effective.selectedModelId }?.displayName
        val cloud = effective.cloud
        when {
            cloud.accessIssue != null -> cloud.accessIssue.orEmpty()
            cloud.enabled && !cloud.provider.appUsageAllowed ->
                container.context.getString(R.string.role_model_plan_restriction)
            cloud.enabled && cloud.isConfigured && !cloud.isTestService ->
                container.context.getString(
                    R.string.role_model_cloud_status,
                    cloud.provider.displayName,
                    cloud.effectiveModel,
                )
            cloud.enabled -> container.context.getString(R.string.role_model_unconfigured)
            localName != null -> container.context.getString(R.string.role_model_local_status, localName)
            else -> container.context.getString(R.string.role_model_local_missing)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    val avatarStyle: StateFlow<ChatAvatarStyle> = RoleVoiceTimbreStore.observeAvatarStyle(container.context)
    val chatWallpaper: StateFlow<ChatWallpaperStyle> = settings.map { it.chatWallpaper }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatWallpaperStyle.CLASSIC)
    val voiceSummary: StateFlow<String> = MutableStateFlow(
        RoleVoiceTimbreStore.loadRoleTimbre(container.context, roleId).summaryLabel(),
    ).asStateFlow()

    init {
        viewModelScope.launch {
            _role.value = if (roleId > 0L) {
                roleRepo.get(roleId) ?: Role(id = roleId, name = AppLanguage.tr("角色", "Character"))
            } else {
                // roleId = 0 是内置 Luma 通用会话：资料卡仍要有完整内容，不能跳到全局设置。
                Role(
                    id = 0L,
                    name = com.luma.local.domain.Edition.assistantName,
                    bio = AppLanguage.tr("默认 AI 助手", "Default AI assistant"),
                    personality = AppLanguage.tr("准确、友好、简洁", "Accurate, friendly, concise"),
                )
            }
            if (roleId > 0L) {
                val identityId = container.identityRepository.currentId()
                _worldId.value = container.worldRepository.worldForRole(identityId, roleId)?.setting?.id
            }
        }
    }

    fun update(transform: (Role) -> Role) {
        _role.update { current -> current?.let(transform) }
    }

    fun consumeNotice() {
        _notice.value = null
    }

    fun setAvatarStyle(style: ChatAvatarStyle) =
        RoleVoiceTimbreStore.setAvatarStyle(container.context, style)

    fun setChatWallpaper(style: ChatWallpaperStyle) {
        viewModelScope.launch { container.settingsRepository.setChatWallpaper(style) }
    }

    fun setConversationPinned(id: Long, pinned: Boolean) {
        viewModelScope.launch { container.chatRepository.setConversationPinned(id, pinned) }
    }

    fun setConversationUnread(id: Long, unread: Boolean) {
        viewModelScope.launch { container.chatRepository.setConversationUnread(id, unread) }
    }

    private fun persist(successMessage: Int?, block: suspend () -> Unit) {
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                block()
                successMessage?.let { _notice.value = container.context.getString(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _notice.value = container.context.getString(R.string.role_model_save_failed)
            } finally {
                _busy.value = false
            }
        }
    }

    /** Save details without overwriting an independently committed model choice. */
    fun save() {
        val current = _role.value ?: return
        persist(null) {
            val id = roleRepo.saveDetails(current)
            val stored = roleRepo.get(id)
            update { draft -> draft.copy(
                id = id,
                modelSource = stored?.modelSource ?: draft.modelSource,
                defaultModelId = stored?.defaultModelId ?: draft.defaultModelId,
                cloudProviderId = stored?.cloudProviderId ?: draft.cloudProviderId,
                cloudModel = stored?.cloudModel ?: draft.cloudModel,
            ) }
            _notice.value = AppLanguage.tr("角色设置已保存。", "Character settings saved.")
        }
    }

    /** 更换头像：拷贝进应用私有目录，保证重启后仍可显示。 */
    fun onAvatarPicked(uri: Uri?) {
        if (uri == null) return
        val id = _role.value?.id ?: roleId
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val dir = File(container.context.filesDir, "avatars").apply { mkdirs() }
                val target = File(dir, "avatar_${id}_${System.currentTimeMillis()}.jpg")
                container.context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException(AppLanguage.tr("无法读取所选图片", "Unable to read selected image"))
                target.absolutePath
            }.onSuccess { path ->
                update { it.copy(avatarUri = path) }
                save()
            }.onFailure { t ->
                val msg = t.message?.take(120) ?: AppLanguage.tr("未知错误", "Unknown error")
                _notice.value = AppLanguage.tr("头像更换失败：$msg", "Failed to update avatar: $msg")
            }
        }
    }

    /** 让云端多模态模型读一读头像，返回形象描述。 */
    fun describeAvatar() {
        val current = _role.value ?: return
        if (current.avatarUri.isBlank()) {
            _notice.value = AppLanguage.tr("这个角色还没有头像，先换一张。", "This character doesn't have an avatar yet. Choose one first.")
            return
        }
        if (_busy.value || !_describing.compareAndSet(false, true)) return
        viewModelScope.launch {
            _avatarDescription.value = null
            runCatching {
                withContext(Dispatchers.IO) {
                    val snapshot = container.settingsRepository.settings.first()
                    val cloud = snapshot.forRole(current).cloud
                    if (!cloud.enabled || !cloud.isConfigured || !cloud.provider.appUsageAllowed) {
                        throw IllegalStateException(container.context.getString(R.string.role_model_avatar_unconfigured))
                    }
                    val path = materializeAvatar(current.avatarUri)
                    val out = StringBuilder()
                    CloudChatClient().stream(
                        CloudChatClient.Request(
                            provider = cloud.provider,
                            baseUrl = cloud.effectiveBaseUrl,
                            apiKey = cloud.apiKey,
                            model = cloud.effectiveModel,
                            systemPrompt = AppLanguage.tr(
                                "你是图片描述助手。用简体中文客观描述图片中的人物形象（外貌、气质、风格），150 字以内，不要猜测身份姓名。",
                                "You are an image description assistant. Objectively describe the person's appearance, vibe, and style in English within 100 words without guessing names.",
                            ),
                            history = emptyList(),
                            userMessage = AppLanguage.tr("请描述这张头像。", "Please describe this avatar."),
                            userImages = listOf(path),
                            temperature = 0.6f,
                            topP = 0.9f,
                            maxTokens = 400,
                        ),
                    ).collect { out.append(it) }
                    out.toString().trim()
                }
            }.onSuccess { text ->
                if (text.isBlank()) {
                    _notice.value = AppLanguage.tr("模型没有返回描述，可能不支持读图。", "No description returned; this model may not support vision.")
                } else {
                    _avatarDescription.value = text
                }
            }.onFailure { t ->
                val msg = t.message?.take(160) ?: AppLanguage.tr("未知错误", "Unknown error")
                _notice.value = AppLanguage.tr("读取头像失败：$msg", "Failed to analyze avatar: $msg")
            }
            _describing.value = false
        }
    }

    /** 把头像描述写进角色记忆，让角色"知道自己长什么样"。 */
    fun saveAvatarDescriptionToMemory() {
        val current = _role.value ?: return
        val desc = _avatarDescription.value ?: return
        val memory = buildString {
            append(current.memory.trim())
            if (isNotEmpty()) append("\n")
            append(AppLanguage.tr("[头像形象] ", "[Avatar] ")).append(desc)
        }
        update { it.copy(memory = memory) }
        save()
        _avatarDescription.value = null
    }

    fun dismissAvatarDescription() {
        _avatarDescription.value = null
    }

    /** content:// 或 file:// 统一落地成本地文件，交给云端客户端读取。 */
    private fun materializeAvatar(avatarUri: String): String {
        val parsed = Uri.parse(avatarUri)
        return when (parsed.scheme) {
            null, "file" -> parsed.path ?: avatarUri
            else -> {
                val tmp = File(container.context.cacheDir, "avatar_read_${System.currentTimeMillis()}.jpg")
                container.context.contentResolver.openInputStream(parsed)?.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException(AppLanguage.tr("无法读取头像文件", "Unable to read avatar file"))
                tmp.absolutePath
            }
        }
    }
}

@Composable
fun RoleChatSettingsScreen(
    vm: RoleChatSettingsViewModel,
    onBack: () -> Unit,
    onEditRole: (Long) -> Unit,
    onVoiceSettings: (Long) -> Unit,
    onCall: () -> Unit,
    onNewConversation: (Long) -> Unit,
    onHistory: () -> Unit,
    onOpenVirtualPhone: (Long) -> Unit = {},
) {
    val role by vm.role.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val describing by vm.describing.collectAsStateWithLifecycle()
    val avatarDescription by vm.avatarDescription.collectAsStateWithLifecycle()
    val memoryCount by vm.memoryCount.collectAsStateWithLifecycle()
    val replyModelName by vm.replyModelName.collectAsStateWithLifecycle()
    val avatarStyle by vm.avatarStyle.collectAsStateWithLifecycle()
    val chatWallpaper by vm.chatWallpaper.collectAsStateWithLifecycle()
    val voiceSummary by vm.voiceSummary.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val colors = Luma.colors
    val type = Luma.type
    var showAppearance by remember { mutableStateOf(false) }

    LaunchedEffect(notice) {
        notice?.let {
            snackbar.showSnackbar(it)
            vm.consumeNotice()
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> vm.onAvatarPicked(uri) }
    val pickAvatar: () -> Unit = {
        avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    val fallbackRoleName = tr("角色", "Character")
    val roleName = role?.name?.ifBlank { fallbackRoleName } ?: fallbackRoleName
    LumaPageScaffold(
        title = tr("角色资料", "Role Info"),
        onBack = onBack,
        modifier = Modifier.testTag("role-chat-settings-page"),
        headerActions = {
            role?.let { current ->
                LumaHeaderAction(
                    icon = IosIcons.Compose,
                    contentDescription = tr("编辑角色", "Edit role"),
                    onClick = { onEditRole(current.id) },
                )
            }
        },
        snackbarHostState = snackbar,
    ) {
        // iMessage Contact Info 风格角色海报头：居中大头像 + 粗体姓名 + 4 格等宽圆角快捷功能栏。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RoleAvatar(
                avatarUri = role?.avatarUri.orEmpty(),
                name = roleName,
                size = 108.dp,
                cornerRadius = if (avatarStyle == ChatAvatarStyle.WECHAT) 22.dp else null,
                iosStyle = avatarStyle != ChatAvatarStyle.WECHAT,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = roleName,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
            )
            val bio = role?.bio?.trim().orEmpty()
            if (bio.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = bio,
                    style = type.caption,
                    color = colors.textSecondary,
                    maxLines = 2,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RoleQuickActionTile(
                    label = tr("信息", "Info"),
                    icon = IosIcons.Info,
                    onClick = onBack,
                    modifier = Modifier.weight(1f),
                )
                RoleQuickActionTile(
                    label = tr("通话", "Call"),
                    icon = IosIcons.Phone,
                    onClick = onCall,
                    modifier = Modifier.weight(1f),
                )
                // 竞赛版隐藏「TA 的手机」快捷入口（Edition.virtualPhoneEnabled）。
                if (com.luma.local.domain.Edition.virtualPhoneEnabled) {
                    RoleQuickActionTile(
                        label = tr("手机", "Phone"),
                        icon = IosIcons.Person,
                        onClick = { role?.let { onOpenVirtualPhone(it.id) } },
                        modifier = Modifier.weight(1f),
                    )
                }
                RoleQuickActionTile(
                    label = tr("音色", "Voice"),
                    icon = IosIcons.Sparkle,
                    onClick = { role?.let { onVoiceSettings(it.id) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 头像扩展能力保留在资料卡内：换照片、AI 识别形象、写入角色记忆。
        // 内置 Luma 对话没有数据库角色行，避免在资料卡里静默创建新角色。
        if ((role?.id ?: 0L) > 0L) {
            LumaSectionHeader(title = tr("角色照片", "Role photo"))
            LumaCard(padding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                LumaRow(
                    title = tr("更换头像", "Change avatar"),
                    icon = IosIcons.Photo,
                    chevron = true,
                    onClick = pickAvatar,
                )
                LumaRow(
                    title = if (describing) tr("识别中…", "Reading…") else tr("AI 识别形象", "Describe avatar"),
                    icon = IosIcons.Sparkle,
                    chevron = true,
                    onClick = { if (!describing) vm.describeAvatar() },
                )
            }
        }

        // 外观与声音：与 iOS「Appearance & Sound」分组对齐。
        LumaSectionHeader(title = tr("外观与声音", "Appearance & Sound"))
        LumaCard(padding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            LumaRow(
                title = tr("头像与气泡样式", "Avatar & Bubble Style"),
                subtitle = avatarStyle.title,
                icon = IosIcons.PersonCircle,
                chevron = true,
                onClick = { showAppearance = true },
            )
            LumaRow(
                title = tr("通话音色定制", "Custom call voice"),
                subtitle = voiceSummary,
                icon = IosIcons.Sparkle,
                chevron = true,
                onClick = { role?.let { onVoiceSettings(it.id) } },
            )
            // 竞赛版隐藏「TA 的手机」入口（Edition.virtualPhoneEnabled）。
            if (com.luma.local.domain.Edition.virtualPhoneEnabled) {
                LumaRow(
                    title = tr("TA 的手机", "Their phone"),
                    icon = IosIcons.Person,
                    chevron = true,
                    onClick = { role?.let { onOpenVirtualPhone(it.id) } },
                )
            }
        }

        // 会话操作：与 iOS 的「开始新对话 / 历史对话 / 置顶 / 未读」一致。
        if (conversation != null) {
            val current = conversation ?: return@LumaPageScaffold
            LumaSectionHeader(title = tr("当前会话", "Conversation"))
            LumaCard(padding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                LumaRow(
                    title = tr("开始新对话", "New conversation"),
                    icon = IosIcons.Compose,
                    chevron = true,
                    onClick = { onNewConversation(role?.id ?: 0L) },
                )
                LumaRow(
                    title = tr("历史对话", "History"),
                    icon = IosIcons.Clock,
                    chevron = true,
                    onClick = onHistory,
                )
                LumaRow(
                    title = tr("置顶会话", "Pin conversation"),
                    icon = IosIcons.Check,
                    trailing = {
                        Switch(
                            checked = current.isPinned,
                            onCheckedChange = { vm.setConversationPinned(current.id, it) },
                        )
                    },
                )
                LumaRow(
                    title = tr("标记为未读", "Mark as unread"),
                    icon = IosIcons.Info,
                    trailing = {
                        Switch(
                            checked = current.isUnread,
                            onCheckedChange = { vm.setConversationUnread(current.id, it) },
                        )
                    },
                )
            }
        }

        // 只读信息：iOS 用 LabeledContent 展示解析后的模型和独立记忆数量。
        LumaSectionHeader(title = tr("信息", "Info"))
        LumaCard(padding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            LumaRow(
                title = tr("当前回复模型", "Current reply model"),
                subtitle = replyModelName,
                icon = IosIcons.Models,
            )
            LumaRow(
                title = tr("独立记忆", "Independent memories"),
                trailingText = memoryCount.toString(),
                icon = IosIcons.Doc,
            )
        }
    }

    if (showAppearance) {
        ChatWallpaperDialog(
            selected = chatWallpaper,
            onSelect = { vm.setChatWallpaper(it) },
            onDismiss = { showAppearance = false },
            avatarStyle = avatarStyle,
            onSelectAvatarStyle = { vm.setAvatarStyle(it) },
        )
    }

    avatarDescription?.let { desc ->
        LumaAlertDialog(
            onDismissRequest = { vm.dismissAvatarDescription() },
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(tr("AI 看到的头像", "Avatar Description")) },
            text = { Text(desc) },
            confirmButton = {
                TextButton(onClick = { vm.saveAvatarDescriptionToMemory() }) {
                    Text(tr("记入角色记忆", "Save to Memory"), color = colors.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissAvatarDescription() }) {
                    Text(tr("关闭", "Close"), color = colors.textSecondary)
                }
            },
        )
    }
}

/** iMessage Contact Info 风格等宽圆角快捷卡片按钮。 */
@Composable
private fun RoleQuickActionTile(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Luma.colors
    Column(
        modifier = modifier
            .height(68.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.readingSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = colors.accent,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = colors.accent,
            maxLines = 1,
        )
    }
}
