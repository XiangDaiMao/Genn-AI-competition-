package com.luma.local.ui.chat

import android.app.TimePickerDialog

import androidx.activity.compose.BackHandler
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import com.luma.local.ui.components.LumaAlertDialog
import com.luma.local.ui.components.LumaDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import com.luma.local.ui.components.LumaModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import com.luma.local.R
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.MessageBubbleShape
import com.luma.local.ui.components.GlassPageContent
import com.luma.local.ui.components.LiquidGlassScene
import com.luma.local.ui.components.LocalLiquidGlass
import com.luma.local.ui.components.liquidGlass
import com.luma.local.ui.components.lumaChrome
import com.luma.local.ui.components.liquidPress
import com.luma.local.ui.components.chatBubbleSurface
import com.luma.local.ui.components.readingSurface
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.data.db.ConversationEntity
import com.luma.local.data.db.MessageEntity
import com.luma.local.domain.ChatAvatarStyle
import com.luma.local.domain.Role
import com.luma.local.domain.RoleVoiceTimbreStore
import com.luma.local.domain.RouteEvidence
import com.luma.local.inference.BackendKind
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.ui.components.MarkdownContent
import com.luma.local.data.db.MAX_MESSAGE_ATTACHMENTS
import com.luma.local.domain.ClipboardPastePolicy
import com.luma.local.data.db.attachmentPaths
import com.luma.local.ui.components.AttachmentBubbleGroup
import com.luma.local.ui.components.AttachmentSquareImage
import com.luma.local.ui.components.AttachmentFullImage
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.components.copyText
import com.luma.local.ui.components.glassSurface
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.ui.theme.rememberReducedMotion
import com.luma.local.ui.voice.VoiceCallScreen
import com.luma.local.ui.voice.VoiceChatSheet
import com.luma.local.util.formatRelativeTime
import com.luma.local.util.tr
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import com.luma.local.ui.components.lumaGlass
import com.luma.local.ui.components.LumaDivider

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRoleSettings: () -> Unit = onOpenSettings,
    onOpenCloudSettings: () -> Unit = onOpenSettings,
    onOpenConversations: () -> Unit = onBack,
    onOpenWhispers: () -> Unit = {},
    onRunExperiment: (() -> Unit)? = null,
    onOpenCallModels: () -> Unit = onOpenModels,
    autoStartCall: Boolean = false,
    onAutoStartCallConsumed: () -> Unit = {},
    /** 从角色资料卡返回后打开历史对话；每次自增触发一次。 */
    openHistoryRequest: Long = 0L,
) {
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接，以支持 Android 预测性侧滑返回。
    val messages by vm.messages.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val runtime by vm.runtime.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val isGenerating by vm.isGenerating.collectAsStateWithLifecycle()
    val isStopping by vm.isStopping.collectAsStateWithLifecycle()
    val streamingText by vm.streamingText.collectAsStateWithLifecycle()
    val streamingThinking by vm.streamingThinking.collectAsStateWithLifecycle()
    val streamingThinkingProvider by vm.streamingThinkingProvider.collectAsStateWithLifecycle()
    val streamingId by vm.streamingMessageId.collectAsStateWithLifecycle()
    val routeEvidence by vm.routeEvidence.collectAsStateWithLifecycle()
    val currentId by vm.currentConversationId.collectAsStateWithLifecycle()
    val currentRole by vm.currentRole.collectAsStateWithLifecycle()
    val currentRoleDeleted by vm.currentRoleDeleted.collectAsStateWithLifecycle()
    val activeIdentity by vm.activeIdentity.collectAsStateWithLifecycle()
    val pendingAttachments by vm.pendingAttachments.collectAsStateWithLifecycle()
    val deepThinking by vm.deepThinking.collectAsStateWithLifecycle()
    val quickReplies by vm.quickReplies.collectAsStateWithLifecycle()
    val quickRepliesLoading by vm.quickRepliesLoading.collectAsStateWithLifecycle()
    val thoughtLinks by vm.thoughtLinks.collectAsStateWithLifecycle()
    val sparkStates by vm.sparkStates.collectAsStateWithLifecycle()
    val scheduledMessages by vm.scheduledMessages.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val avatarStyle by remember(context) { RoleVoiceTimbreStore.observeAvatarStyle(context) }.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showWallpaper by rememberSaveable { mutableStateOf(false) }
    var showScheduled by rememberSaveable { mutableStateOf(false) }
    var showLocation by rememberSaveable { mutableStateOf(false) }
    var showThoughtLink by rememberSaveable { mutableStateOf(false) }
    var showSpark by rememberSaveable { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var showVoice by rememberSaveable { mutableStateOf(false) }
    var showCall by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(autoStartCall) {
        if (autoStartCall) {
            showCall = true
            onAutoStartCallConsumed()
        }
    }
    LaunchedEffect(openHistoryRequest) {
        if (openHistoryRequest > 0L) showHistory = true
    }
    var imagePreviewPaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var imagePreviewIndex by remember { mutableStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_MESSAGE_ATTACHMENTS),
    ) { uris -> vm.onImagesPicked(uris) }

    LaunchedEffect(Unit) {
        vm.notices.collect { message ->
            // 云端请求类错误提供一键回落本地；其余保持普通提示。
            val cloudIssue = (message.contains("云端") || message.contains("cloud", ignoreCase = true)) && listOf(
                "失败", "超时", "无法", "无效", "未授权", "频繁", "额度", "没有返回", "权限",
                "failed", "timeout", "timed out", "unable", "invalid", "unauthorized", "rate", "quota", "empty", "denied",
            ).any { message.contains(it, ignoreCase = true) }
            if (cloudIssue) {
                val result = snackbar.showSnackbar(
                    message,
                    actionLabel = com.luma.local.util.AppLanguage.tr("改用本地", "Use local"),
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) vm.disableCloud()
            } else {
                snackbar.showSnackbar(message)
            }
        }
    }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size)
    }
    LaunchedEffect(isGenerating, streamingId) {
        if (!isGenerating) return@LaunchedEffect
        // 流式期间只收集文本变化，避免每个 token 都重建一个 LaunchedEffect 协程。
        snapshotFlow { streamingText }.collect { text ->
            if (text.isNotEmpty() && messages.isNotEmpty() && !listState.canScrollForward) {
                listState.scrollToItem(messages.size)
            }
        }
    }

    val canScrollForward by remember { derivedStateOf { listState.canScrollForward } }
    val settingsSnapshot by vm.effectiveSettings.collectAsStateWithLifecycle()
    val cloudActive = settingsSnapshot.cloud.enabled
    val ready = if (cloudActive) {
        settingsSnapshot.cloud.isConfigured && !settingsSnapshot.cloud.isTestService
    } else {
        settingsSnapshot.isLocalModelReady(runtime)
    }
    val hasConversation = currentId != null && conversations.any { it.id == currentId }
    val openModelSettings = if (currentRole?.id?.let { it > 0L } == true) {
        onOpenRoleSettings
    } else if (cloudActive) {
        onOpenCloudSettings
    } else {
        onOpenModels
    }

    LiquidGlassScene {
        val glass = LocalLiquidGlass.current!!
        val density = LocalDensity.current
        var topPixels by remember { mutableStateOf(0) }
        var bottomPixels by remember { mutableStateOf(0) }
        val topInset = with(density) { topPixels.toDp() }
        val bottomInset = with(density) { bottomPixels.toDp() }

        GlassPageContent(Modifier.fillMaxSize()) {
            ChatWallpaperOverlay(settingsSnapshot.chatWallpaper, Luma.colors.isDark)
            if (avatarStyle == ChatAvatarStyle.WECHAT && settingsSnapshot.chatWallpaper == com.luma.local.domain.ChatWallpaperStyle.CLASSIC) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(if (Luma.colors.isDark) Color(0xFF111111) else Color(0xFFEDEDED))
                )
            }
            if (messages.isEmpty()) {
                WelcomeContent(
                    runtime = runtime, cloudActive = cloudActive, onOpenModels = openModelSettings,
                    onSuggestion = { vm.onDraftChange(it) },
                    modifier = Modifier.fillMaxSize().padding(top = topInset, bottom = bottomInset),
                )
            } else {
                MessageList(
                    messages = messages, streamingId = streamingId, streamingText = streamingText,
                    streamingThinking = streamingThinking,
                    streamingThinkingProvider = streamingThinkingProvider,
                    showProviderThinking = settingsSnapshot.showProviderThinking,
                    isGenerating = isGenerating,
                    routeEvidence = routeEvidence,
                    assistantName = if (currentRoleDeleted) tr("角色已删除", "Character deleted") else currentRole?.name?.ifBlank { com.luma.local.domain.Edition.assistantName } ?: com.luma.local.domain.Edition.assistantName,
                    assistantAvatarUri = currentRole?.avatarUri.orEmpty(),
                    userName = activeIdentity.name.ifBlank { "我" },
                    userAvatarUri = activeIdentity.avatarUri,
                    avatarStyle = avatarStyle,
                    onTapAssistantAvatar = onOpenRoleSettings,
                    onCopy = { text -> copyText(context, text) }, onRegenerate = { if (hasConversation && ready) vm.regenerate() },
                    onEdit = { editingMessage = it },
                    onReact = { id, emoji -> vm.setMessageReaction(id, emoji) },
                    onDelete = { vm.deleteMessage(it) }, onImageTap = { paths, index ->
                        imagePreviewPaths = paths
                        imagePreviewIndex = index
                    },
                    state = listState, topInset = topInset, bottomInset = bottomInset,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Column(Modifier.align(Alignment.TopCenter).onSizeChanged { topPixels = it.height }
            .statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
            ChatTopBar(
                runtime = runtime, role = currentRole, roleDeleted = currentRoleDeleted, cloudActive = cloudActive,
                cloudModelName = settingsSnapshot.cloud.statusLabel,
                avatarStyle = avatarStyle,
                onBack = onBack,
                onNewChat = onOpenConversations, onHistory = { showHistory = true },
                onSearch = { showSearch = true },
                onWallpaper = { showWallpaper = true },
                onScheduledMessages = { showScheduled = true },
                onSettings = onOpenRoleSettings, onOpenModels = openModelSettings,
                hasConversation = hasConversation, onCall = { if (hasConversation) showCall = true },
            )
            val activeThought = currentId?.let { thoughtLinks[it] }?.takeIf { it.isActive }
            if (deepThinking || activeThought != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (deepThinking) {
                        Text(
                            text = tr("深度思考 · 已开启", "Deep thinking · On"),
                            style = Luma.type.overline,
                            color = Luma.colors.accent,
                            modifier = Modifier
                                .clip(CircleShape)
                                .readingSurface(CircleShape)
                                .clickable(enabled = !isGenerating) { vm.toggleDeepThinking() }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    if (activeThought != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(CircleShape)
                                .readingSurface(CircleShape)
                                .clickable { showThoughtLink = true }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = tr("思维连接中 · 剩余 ${activeThought.remainingTurns} 轮", "Thought link active · ${activeThought.remainingTurns} turns left"),
                                style = Luma.type.overline,
                                color = Luma.colors.accent,
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = IosIcons.Close,
                                contentDescription = tr("退出连接", "End link"),
                                tint = Luma.colors.textSecondary,
                                modifier = Modifier.size(13.dp).clickable { vm.clearThoughtLink() },
                            )
                        }
                    }
                }
            }
            if (!cloudActive && runtime !is ModelRuntimeState.Ready && messages.isNotEmpty()) {
                RuntimeBanner(runtime = runtime, onOpenModels = openModelSettings, onRetry = { vm.loadSelectedModel() })
            }
        }

        Box(Modifier.align(Alignment.BottomCenter).onSizeChanged { bottomPixels = it.height }) {
            Composer(
                draft = draft, onDraftChange = vm::onDraftChange, runtime = runtime, ready = ready,
                hasConversation = hasConversation, onOpenConversations = onOpenConversations,
                cloudActive = cloudActive, isGenerating = isGenerating, isStopping = isStopping,
                roleName = if (currentRoleDeleted) tr("角色已删除", "Character deleted") else currentRole?.name?.ifBlank { com.luma.local.domain.Edition.assistantName } ?: com.luma.local.domain.Edition.assistantName,
                roleDeleted = currentRoleDeleted, pendingAttachments = pendingAttachments,
                onPickImage = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onPasteClipboard = {
                    val pasted = readClipboard(context)
                    if (pasted.error != null) {
                        vm.onClipboardReadFailed(pasted.error)
                    } else {
                        val normalized = ClipboardPastePolicy.normalize(
                            pasted.text,
                            pasted.imageUris.map(Uri::toString),
                            MAX_MESSAGE_ATTACHMENTS,
                        )
                        if (normalized.isEmpty) vm.onClipboardUnavailable()
                        else vm.onClipboardPasted(normalized.text, normalized.imageUris.map(Uri::parse))
                    }
                },
                onRemoveAttachment = vm::removePendingAttachment,
                onSend = { if (hasConversation && ready && !currentRoleDeleted) vm.send() }, onStop = { vm.stop() },
                onCallClick = { if (hasConversation) showCall = true }, onOpenModels = openModelSettings,
                deepThinking = deepThinking, onToggleThinking = vm::toggleDeepThinking,
                onOpenWhispers = onOpenWhispers.takeIf { hasConversation && currentRole != null },
                onRunExperiment = onRunExperiment.takeIf { hasConversation },
                onOpenLocation = { showLocation = true }.takeIf { hasConversation },
                onOpenThoughtLink = { showThoughtLink = true }.takeIf { hasConversation },
                onOpenSpark = { showSpark = true }.takeIf { hasConversation && settingsSnapshot.sparkEnabled },
                quickReplies = if (settingsSnapshot.replyAssistEnabled && !currentRoleDeleted) quickReplies else emptyList(),
                quickRepliesLoading = settingsSnapshot.replyAssistEnabled && quickRepliesLoading,
                onQuickReply = { if (hasConversation) vm.applyQuickReply(it) },
                onRequestQuickReplies = { vm.requestQuickReplies() }.takeIf {
                    hasConversation && ready && settingsSnapshot.replyAssistEnabled && messages.isNotEmpty()
                },
                onDismissQuickReplies = vm::dismissQuickReplies,
            )
        }
        if (canScrollForward) {
            ScrollToBottomButton(
                onClick = { scope.launch { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size) } },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + 12.dp),
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 110.dp, start = 24.dp, end = 24.dp),
        )
    }

    if (showHistory) {
        HistorySheet(
            conversations = conversations,
            currentId = currentId,
            onDismiss = { showHistory = false },
            onSelect = {
                vm.selectConversation(it)
                showHistory = false
            },
            onDelete = { vm.deleteConversation(it) },
            onNewChat = {
                vm.newChat()
                showHistory = false
            },
            onClearCurrent = {
                showHistory = false
                confirmClear = true
            },
            onClearAll = {
                showHistory = false
                confirmClearAll = true
            },
        )
    }

    if (showVoice) {
        VoiceChatSheet(
            vm = vm,
            role = currentRole,
            settingsOnly = true,
            onDismiss = { showVoice = false },
        )
    }

    if (showCall) {
        VoiceCallScreen(
            vm = vm,
            role = currentRole,
            paused = showVoice,
            onEnd = { showCall = false },
            onOpenSettings = { showVoice = true },
            onOpenModels = onOpenCallModels,
        )
    }

    if (imagePreviewPaths.isNotEmpty()) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { imagePreviewPaths = emptyList() },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
                    .clickable { imagePreviewPaths = emptyList() },
                contentAlignment = Alignment.Center,
            ) {
                val pageWidth = maxWidth
                LazyRow(
                    modifier = Modifier.fillMaxSize(),
                    state = rememberLazyListState(initialFirstVisibleItemIndex = imagePreviewIndex.coerceAtLeast(0)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(imagePreviewPaths) { path ->
                        AttachmentFullImage(path = path, modifier = Modifier.width(pageWidth))
                    }
                }
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.clear_current_title),
            body = stringResource(R.string.clear_current_body),
            confirmLabel = stringResource(R.string.clear),
            onConfirm = {
                confirmClear = false
                vm.clearCurrentChat()
            },
            onDismiss = { confirmClear = false },
        )
    }

    if (showSearch) {
        MessageSearchDialog(
            messages = messages,
            onDismiss = { showSearch = false },
            onSelectIndex = { index ->
                showSearch = false
                scope.launch { listState.animateScrollToItem(index + 1) }
            },
        )
    }

    if (showWallpaper) {
        ChatWallpaperDialog(
            selected = settingsSnapshot.chatWallpaper,
            onSelect = { vm.setChatWallpaper(it) },
            onDismiss = { showWallpaper = false },
            avatarStyle = avatarStyle,
            onSelectAvatarStyle = { RoleVoiceTimbreStore.setAvatarStyle(context, it) },
        )
    }

    if (showScheduled) {
        ScheduledMessagesSheet(
            items = scheduledMessages,
            roleName = currentRole?.name?.ifBlank { com.luma.local.domain.Edition.assistantName } ?: com.luma.local.domain.Edition.assistantName,
            onSchedule = { text, at -> vm.scheduleMessage(text, at) },
            onCancel = { vm.cancelScheduledMessage(it) },
            onRetry = { vm.retryScheduledMessage(it) },
            onDismiss = { showScheduled = false },
        )
    }

    if (showLocation) {
        LocationCardDialog(
            onSend = { name, note ->
                vm.sendLocationCard(name, note, null)
                showLocation = false
            },
            onDismiss = { showLocation = false },
        )
    }

    if (showThoughtLink) {
        ThoughtLinkDialog(
            existing = currentId?.let { thoughtLinks[it] },
            defaultTurns = settingsSnapshot.defaultThoughtLinkTurns,
            onSave = { idea, turns ->
                vm.setThoughtLink(idea, turns)
                showThoughtLink = false
            },
            onClear = {
                vm.clearThoughtLink()
                showThoughtLink = false
            },
            onDismiss = { showThoughtLink = false },
        )
    }

    if (showSpark) {
        SparkDialog(
            state = currentId?.let { sparkStates[it] },
            defaultTurns = settingsSnapshot.defaultThoughtLinkTurns,
            onSend = { title, theme, thought, turns ->
                vm.sendSpark(title, theme, thought, turns)
                showSpark = false
            },
            onDismiss = { showSpark = false },
        )
    }

    editingMessage?.let { target ->
        EditMessageDialog(
            initialText = target.content,
            onDismiss = { editingMessage = null },
            onSave = { updated ->
                vm.editOwnMessage(target.id, updated)
                editingMessage = null
            },
        )
    }

    if (confirmClearAll) {
        ConfirmDialog(
            title = stringResource(R.string.delete_all_title),
            body = stringResource(R.string.delete_all_body),
            confirmLabel = stringResource(R.string.delete_all),
            onConfirm = {
                confirmClearAll = false
                vm.clearAllChats()
            },
            onDismiss = { confirmClearAll = false },
        )
    }
}

@Composable
private fun ChatTopBar(
    runtime: ModelRuntimeState, role: Role?, roleDeleted: Boolean = false, cloudActive: Boolean, cloudModelName: String,
    avatarStyle: ChatAvatarStyle = ChatAvatarStyle.WECHAT,
    onBack: () -> Unit, onNewChat: () -> Unit, onHistory: () -> Unit, onSearch: () -> Unit,
    onWallpaper: () -> Unit, onScheduledMessages: () -> Unit = {},
    onSettings: () -> Unit, onOpenModels: () -> Unit, hasConversation: Boolean, onCall: () -> Unit,
) {
    val glass = LocalLiquidGlass.current!!
    var menu by remember { mutableStateOf(false) }
    val roleLabel = if (roleDeleted) stringResource(R.string.role_deleted) else role?.name?.ifBlank { com.luma.local.domain.Edition.assistantName } ?: com.luma.local.domain.Edition.assistantName
    val isWeChat = avatarStyle == ChatAvatarStyle.WECHAT
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = LumaSpace.touch),
        verticalAlignment = if (isWeChat) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(LumaSpace.s),
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .size(LumaSpace.touch)
                .liquidGlass(CircleShape, source = glass.content, elevated = true),
        ) {
            Icon(
                imageVector = IosIcons.Back,
                contentDescription = stringResource(R.string.cd_back),
                tint = glass.foreground,
                modifier = Modifier.size(22.dp),
            )
        }
        if (isWeChat) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = LumaSpace.touch)
                    .liquidGlass(LumaRadius.chip, source = glass.content, dispersion = 1.6f)
                    .clip(LumaRadius.chip)
                    .clickable(onClick = onSettings)
                    .padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = roleLabel,
                    fontSize = 17.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = glass.foreground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(4.dp))
                Icon(IosIcons.Chevron, null, tint = glass.secondary, modifier = Modifier.size(13.dp))
            }
        } else {
            // 还原 iOS 26 iMessage 居中 64dp 悬浮大头像 + 紧贴头像下沿的液态玻璃姓名胶囊
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onSettings),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                RoleAvatar(role?.avatarUri.orEmpty(), roleLabel, size = 64.dp)
                Row(
                    modifier = Modifier
                        .offset(y = (-10).dp)
                        .widthIn(max = 188.dp)
                        .liquidGlass(CircleShape, source = glass.content, dispersion = 1.6f, elevated = true)
                        .clip(CircleShape)
                        .padding(start = 13.dp, end = 9.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = roleLabel,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = glass.foreground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(3.dp))
                    Icon(IosIcons.Chevron, null, tint = glass.secondary, modifier = Modifier.size(11.dp))
                }
            }
        }
        IconButton(
            onClick = onCall,
            enabled = hasConversation,
            modifier = Modifier
                .size(LumaSpace.touch)
                .liquidGlass(
                    CircleShape,
                    source = glass.content,
                    blur = 0.75.dp,
                    tintOpacity = if (glass.dark) 0.68f else 0.60f,
                    elevated = true,
                ),
        ) {
            Icon(
                imageVector = IosIcons.Phone,
                contentDescription = stringResource(R.string.cd_voice_call),
                tint = if (hasConversation) glass.foreground else glass.secondary.copy(alpha = 0.5f),
                modifier = Modifier.size(22.dp),
            )
        }
        Box {
            IconButton(
                onClick = { menu = true },
                modifier = Modifier
                    .size(LumaSpace.touch)
                    .liquidGlass(CircleShape, source = glass.content, elevated = true),
            ) {
                Icon(
                    imageVector = IosIcons.More,
                    contentDescription = stringResource(R.string.cd_more),
                    tint = glass.foreground,
                    modifier = Modifier.size(22.dp),
                )
            }
            LumaDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_new_chat)) },
                    leadingIcon = { Icon(IosIcons.Compose, null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("chat-open-conversations"),
                    onClick = { menu = false; onNewChat() },
                )
                DropdownMenuItem(
                    text = { Text(tr("搜索聊天内容", "Search in chat")) },
                    leadingIcon = { Icon(IosIcons.Search, null, modifier = Modifier.size(18.dp)) },
                    onClick = { menu = false; onSearch() },
                )
                DropdownMenuItem(
                    text = { Text(tr("聊天背景", "Chat wallpaper")) },
                    leadingIcon = { Icon(IosIcons.Photo, null, modifier = Modifier.size(18.dp)) },
                    onClick = { menu = false; onWallpaper() },
                )
                DropdownMenuItem(
                    text = { Text(tr("定时消息", "Scheduled messages")) },
                    leadingIcon = { Icon(IosIcons.Clock, null, modifier = Modifier.size(18.dp)) },
                    onClick = { menu = false; onScheduledMessages() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.menu_history)) },
                    leadingIcon = { Icon(IosIcons.Doc, null, modifier = Modifier.size(18.dp)) },
                    onClick = { menu = false; onHistory() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.menu_role_settings)) },
                    leadingIcon = { Icon(IosIcons.Sliders, null, modifier = Modifier.size(18.dp)) },
                    onClick = { menu = false; onSettings() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.menu_models)) },
                    leadingIcon = { Icon(IosIcons.Models, null, modifier = Modifier.size(18.dp)) },
                    onClick = { menu = false; onOpenModels() },
                )
            }
        }
    }
}

@Composable
fun BrandMark(size: Dp = 38.dp) {
    val colors = Luma.colors
    Box(
        modifier = Modifier
            .size(size)
            .clip(LumaRadius.iconTile)
            .background(
                Brush.linearGradient(
                    listOf(colors.accent, colors.accent),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = IosIcons.Sparkle,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}

@Composable
private fun StatusDot(runtime: ModelRuntimeState, cloudActive: Boolean = false) {
    val colors = Luma.colors
    val baseColor = when {
        cloudActive -> colors.success
        runtime is ModelRuntimeState.Ready -> colors.success
        runtime is ModelRuntimeState.Loading -> colors.warning
        runtime is ModelRuntimeState.Error -> colors.danger
        else -> Luma.colors.textSecondary.copy(alpha = 0.5f)
    }
    val alpha = if (runtime is ModelRuntimeState.Loading) {
        if (rememberReducedMotion()) {
            0.8f
        } else {
            val transition = rememberInfiniteTransition(label = "status")
            val animated by transition.animateFloat(
                initialValue = 0.35f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                label = "statusAlpha",
            )
            animated
        }
    } else {
        1f
    }
    Box(
        modifier = Modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(baseColor.copy(alpha = alpha)),
    )
}

@Composable
private fun runtimeLabel(runtime: ModelRuntimeState): String = when (runtime) {
    is ModelRuntimeState.Ready -> {
        val backend = if (runtime.backend == BackendKind.GPU) "GPU" else "CPU"
        "${runtime.modelName} · ${runtime.engineName} · $backend"
    }

    is ModelRuntimeState.Loading -> stringResource(R.string.rt_loading_short, runtime.modelName)
    is ModelRuntimeState.Error -> stringResource(R.string.rt_error_short, runtime.modelName)
    ModelRuntimeState.NoModel -> stringResource(R.string.rt_no_model)
}

@Composable
private fun RuntimeBanner(
    runtime: ModelRuntimeState,
    onOpenModels: () -> Unit,
    onRetry: () -> Unit,
) {
    val colors = Luma.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 4.dp)
            .lumaGlass(LumaRadius.row)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = IosIcons.Models,
            contentDescription = null,
            tint = when (runtime) {
                is ModelRuntimeState.Error -> colors.danger
                is ModelRuntimeState.Loading -> colors.warning
                else -> colors.accentSoft
            },
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
        Text(
            text = when (runtime) {
                is ModelRuntimeState.Loading -> stringResource(R.string.banner_loading, runtime.modelName)
                is ModelRuntimeState.Error -> stringResource(R.string.banner_error, runtime.modelName)
                else -> stringResource(R.string.banner_no_model)
            },
            style = Luma.type.rowLabel,
            color = Luma.colors.textPrimary,
        )
        val detail = when (runtime) {
            is ModelRuntimeState.Loading -> runtime.detail
            is ModelRuntimeState.Error -> runtime.message
            else -> stringResource(R.string.banner_import_hint)
        }
            Text(
                text = detail,
                style = Luma.type.caption,
                color = Luma.colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (runtime is ModelRuntimeState.Loading) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .clip(LumaRadius.hairline),
                    color = colors.accentSoft,
                    trackColor = colors.cardStroke,
                )
            }
        }
        if (runtime is ModelRuntimeState.Error) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
        TextButton(onClick = onOpenModels) { Text(stringResource(R.string.manage)) }
    }
}

@Composable
private fun WelcomeContent(runtime: ModelRuntimeState, cloudActive: Boolean, onOpenModels: () -> Unit,
    onSuggestion: (String) -> Unit, modifier: Modifier = Modifier) {
    val glass = LocalLiquidGlass.current!!
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 30.dp, vertical = 42.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(34.dp))
        Icon(IosIcons.Chat, null, tint = glass.accent.copy(alpha = 0.65f), modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(22.dp))
        Text(stringResource(R.string.welcome_title), color = glass.foreground, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.welcome_subtitle), color = glass.secondary, fontSize = 15.sp,
            lineHeight = 22.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(26.dp))
        listOf(
            stringResource(R.string.welcome_suggest_1),
            stringResource(R.string.welcome_suggest_2),
            stringResource(R.string.welcome_suggest_3),
        ).forEach { prompt ->
            Text(prompt, color = glass.accent, fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(vertical = 5.dp).readingSurface(LumaRadius.card)
                    .clickable { onSuggestion(prompt) }.padding(horizontal = 18.dp, vertical = 12.dp))
        }
        Spacer(Modifier.height(24.dp))
        if (!cloudActive && runtime !is ModelRuntimeState.Ready) {
            Text(if (runtime is ModelRuntimeState.Loading) stringResource(R.string.welcome_loading) else stringResource(R.string.welcome_add_model),
                color = glass.accent, fontSize = 14.sp,
                modifier = Modifier.clickable(onClick = onOpenModels).padding(12.dp))
        }
        Text(if (cloudActive) stringResource(R.string.privacy_api)
            else stringResource(R.string.privacy_local),
            color = glass.secondary, fontSize = 12.sp, lineHeight = 19.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun HeroOrb() {
    val colors = Luma.colors
    Box(
        modifier = Modifier.size(104.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(104.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            colors.accent.copy(alpha = 0.32f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .size(82.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(colors.accent, colors.accent),
                    ),
                )
                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = IosIcons.Sparkle,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(34.dp),
            )
        }
    }
}

@Composable
private fun FeatureChip(text: String) {
    val colors = Luma.colors
    Box(
        modifier = Modifier
            .clip(LumaRadius.chip)
            .background(Luma.colors.readingSurface.copy(alpha = 0.5f))
            .border(1.dp, colors.cardStroke, LumaRadius.chip)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = text,
            style = Luma.type.overline,
            color = Luma.colors.textSecondary,
        )
    }
}

@Composable
private fun SuggestionCard(
    title: String,
    prompt: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Luma.colors
    Box(
        modifier = modifier
            .heightIn(min = 104.dp)
            .clip(LumaRadius.card)
            .readingSurface(LumaRadius.card)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Column {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accentSoft,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = title,
                style = Luma.type.overline,
                color = Luma.colors.textSecondary.copy(alpha = 0.75f),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = prompt,
                style = Luma.type.caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = Luma.colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MessageList(
    messages: List<MessageEntity>,
    streamingId: Long?,
    streamingText: String,
    streamingThinking: String,
    streamingThinkingProvider: String,
    showProviderThinking: Boolean,
    isGenerating: Boolean,
    routeEvidence: Map<Long, RouteEvidence> = emptyMap(),
    assistantName: String,
    assistantAvatarUri: String = "",
    userName: String = "我",
    userAvatarUri: String = "",
    avatarStyle: ChatAvatarStyle = ChatAvatarStyle.WECHAT,
    onTapAssistantAvatar: () -> Unit = {},
    onCopy: (String) -> Unit,
    onRegenerate: () -> Unit,
    onEdit: (MessageEntity) -> Unit,
    onReact: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
    onImageTap: (List<String>, Int) -> Unit,
    state: androidx.compose.foundation.lazy.LazyListState,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        state = state,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = if (avatarStyle == ChatAvatarStyle.WECHAT) 12.dp else 14.dp,
            end = if (avatarStyle == ChatAvatarStyle.WECHAT) 12.dp else 14.dp,
            top = topInset + 8.dp,
            bottom = bottomInset + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(if (avatarStyle == ChatAvatarStyle.WECHAT) 14.dp else 12.dp),
    ) {
        item(key = "date-heading") {
            val datePattern = tr("M月d日 E", "EEE, MMM d")
            val firstCreatedAt = messages.firstOrNull()?.createdAt
            // 流式生成时整个列表会随 token 重组，日期格式化只在首条消息/语言变化时重算。
            val heading = remember(firstCreatedAt, datePattern) {
                firstCreatedAt?.let { SimpleDateFormat(datePattern, Locale.getDefault()).format(Date(it)) }.orEmpty()
            }
            Text(
                heading,
                color = Luma.colors.textSecondary,
                style = Luma.type.overline,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        }
        val lastAssistantId = messages.lastOrNull { it.role == MessageEntity.ROLE_ASSISTANT }?.id
        items(items = messages, key = { it.id }, contentType = { it.role }) { message ->
            Column(modifier = Modifier.fillMaxWidth()) {
                if (message.id == streamingId) {
                    // Only the live row reads the token flow. Previously every visible row's
                    // lambda closed over `streamingText`, so a 90ms token update invalidated the
                    // whole viewport. Keeping history rows on their immutable entity isolates it.
                    MessageItem(
                        message = message,
                        content = streamingText,
                        thinking = if (showProviderThinking) streamingThinking else "",
                        thinkingProvider = streamingThinkingProvider,
                        isStreaming = true,
                        assistantName = assistantName,
                        assistantAvatarUri = assistantAvatarUri,
                        userName = userName,
                        userAvatarUri = userAvatarUri,
                        avatarStyle = avatarStyle,
                        onTapAssistantAvatar = onTapAssistantAvatar,
                        canRegenerate = false,
                        canEdit = false,
                        onCopy = { onCopy(streamingText) },
                        onRegenerate = onRegenerate,
                        onEdit = { onEdit(message) },
                        onReact = { emoji -> onReact(message.id, emoji) },
                        onDelete = { onDelete(message.id) },
                        onImageTap = onImageTap,
                    )
                } else {
                    MessageItem(
                        message = message,
                        content = message.content,
                        thinking = if (showProviderThinking) message.thinking else "",
                        thinkingProvider = message.thinkingProvider,
                        isStreaming = false,
                        assistantName = assistantName,
                        assistantAvatarUri = assistantAvatarUri,
                        userName = userName,
                        userAvatarUri = userAvatarUri,
                        avatarStyle = avatarStyle,
                        onTapAssistantAvatar = onTapAssistantAvatar,
                        canRegenerate = !isGenerating && message.id == lastAssistantId && message.role == MessageEntity.ROLE_ASSISTANT,
                        canEdit = !isGenerating && message.role == MessageEntity.ROLE_USER && !message.isError,
                        onCopy = { onCopy(message.content) },
                        onRegenerate = onRegenerate,
                        onEdit = { onEdit(message) },
                        onReact = { emoji -> onReact(message.id, emoji) },
                        onDelete = { onDelete(message.id) },
                        onImageTap = onImageTap,
                    )
                }
                if (com.luma.local.domain.Edition.competition) {
                    routeEvidence[message.id]?.let { evidence ->
                        Spacer(Modifier.height(LumaSpace.s))
                        RouteEvidenceCard(evidence = evidence)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageItem(
    message: MessageEntity,
    content: String,
    thinking: String,
    thinkingProvider: String,
    isStreaming: Boolean,
    assistantName: String,
    assistantAvatarUri: String = "",
    userName: String = "我",
    userAvatarUri: String = "",
    avatarStyle: ChatAvatarStyle = ChatAvatarStyle.WECHAT,
    onTapAssistantAvatar: () -> Unit = {},
    canRegenerate: Boolean,
    canEdit: Boolean,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onReact: (String) -> Unit,
    onDelete: () -> Unit,
    onImageTap: (List<String>, Int) -> Unit,
) {
    val glass = LocalLiquidGlass.current!!
    val colors = Luma.colors
    val haptics = LocalHapticFeedback.current
    val isUser = message.role == MessageEntity.ROLE_USER
    val isWeChat = avatarStyle == ChatAvatarStyle.WECHAT
    val showLeftAvatar = !isUser && (isWeChat || avatarStyle == ChatAvatarStyle.CLASSIC)
    val showRightAvatar = isUser && isWeChat
    var menu by remember { mutableStateOf(false) }
    var thinkingExpanded by rememberSaveable(message.id) { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = if (isWeChat) Alignment.Top else Alignment.Bottom,
    ) {
        if (showLeftAvatar) {
            RoleAvatar(
                avatarUri = assistantAvatarUri,
                name = assistantName,
                size = if (isWeChat) 44.dp else 42.dp,
                cornerRadius = if (isWeChat) 7.dp else null,
                modifier = Modifier
                    .padding(end = if (isWeChat) 6.dp else 8.dp)
                    .clickable(onClick = onTapAssistantAvatar),
            )
        }
        Column(
            Modifier.widthIn(max = if (showLeftAvatar || showRightAvatar) 276.dp else 324.dp),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        ) {
            if (!isUser && thinking.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .clip(LumaRadius.row)
                        .readingSurface(LumaRadius.row)
                        .heightIn(min = 44.dp)
                        .clickable { thinkingExpanded = !thinkingExpanded }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = IosIcons.Sparkle,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = thinkingProvider.ifBlank { tr("思考过程", "Thinking") } + if (isStreaming && content.isEmpty()) "…" else "",
                            style = Luma.type.overline,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textSecondary,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (thinkingExpanded) tr("收起", "Hide") else tr("展开", "Show"),
                            style = Luma.type.overline,
                            color = colors.accent,
                        )
                    }
                    if (thinkingExpanded) {
                        Spacer(Modifier.height(6.dp))
                        Box(
                            Modifier
                                .heightIn(max = 200.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                text = thinking,
                                style = Luma.type.caption,
                                color = colors.textSecondary,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            }
            Box {
                val bubbleModifier = if (isWeChat) {
                    val wcShape = remember(isUser) { WeChatBubbleShape(outgoing = isUser) }
                    val wcBg = when {
                        isUser && colors.isDark -> Color(0xFF2B9E4B)
                        isUser -> Color(0xFF95EC69)
                        colors.isDark -> Color(0xFF2C2C2E)
                        else -> Color.White
                    }
                    Modifier
                        .heightIn(min = 44.dp)
                        .clip(wcShape)
                        .background(wcBg)
                        .then(
                            if (!isUser && !colors.isDark) {
                                Modifier.border(0.5.dp, Color.Black.copy(alpha = 0.06f), wcShape)
                            } else Modifier
                        )
                } else {
                    val shape = remember(isUser) { MessageBubbleShape(outgoing = isUser) }
                    if (isUser) Modifier.chatBubbleSurface(shape) else Modifier.readingSurface(shape)
                }
                val wcUserTextColor = if (isWeChat && !colors.isDark) Color(0xFF111111)
                    else if (isWeChat) Color.White
                    else Luma.colors.textPrimary
                val wcAssistantTextColor = if (message.isError) Luma.colors.danger
                    else if (isWeChat && !colors.isDark) Color(0xFF191919)
                    else if (isWeChat) Color(0xFFF2F2F7)
                    else glass.foreground

                val attachmentPaths = message.attachmentPaths()
                Column(
                    bubbleModifier
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                menu = true
                            },
                        )
                        .padding(if (attachmentPaths.isNotEmpty()) 6.dp else 0.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (attachmentPaths.isNotEmpty()) AttachmentBubbleGroup(
                        paths = attachmentPaths,
                        onTap = { index -> onImageTap(attachmentPaths, index) },
                        modifier = Modifier.widthIn(max = 260.dp),
                    )
                    if (content.isNotBlank() && content != "[图片]" || isStreaming || message.isError) {
                        Box(
                            Modifier.padding(
                                start = if (isWeChat && !isUser) 19.dp else if (isWeChat) 13.dp else 17.dp,
                                end = if (isWeChat && isUser) 19.dp else if (isWeChat) 13.dp else 17.dp,
                                top = 10.dp,
                                bottom = 10.dp,
                            )
                        ) {
                            when {
                                content.isEmpty() && isStreaming -> TypingIndicator()
                                content.isEmpty() && message.isError -> Text(stringResource(R.string.empty_generation), color = Luma.colors.danger)
                                isUser -> Text(content, style = Luma.type.body, color = wcUserTextColor)
                                else -> MarkdownContent(content, textColor = wcAssistantTextColor, streaming = isStreaming)
                            }
                        }
                    }
                }
                MessageMenu(
                    expanded = menu,
                    onDismiss = { menu = false },
                    canRegenerate = canRegenerate,
                    canEdit = canEdit,
                    currentReaction = message.reaction,
                    onCopy = { menu = false; onCopy() },
                    onRegenerate = { menu = false; onRegenerate() },
                    onEdit = { menu = false; onEdit() },
                    onReact = { emoji -> menu = false; onReact(emoji) },
                    onDelete = { menu = false; onDelete() },
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            ) {
                if (message.reaction.isNotBlank()) {
                    Text(
                        text = message.reaction,
                        style = Luma.type.caption,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .clip(CircleShape)
                            .background(colors.rowFill)
                            .clickable { onReact("") }
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
                Text(
                    text = if (message.isError) stringResource(R.string.send_failed) else if (!message.isComplete && !isStreaming) stringResource(R.string.stopped_generation)
                    else if (isStreaming) stringResource(R.string.typing, assistantName) else formatClock(message.createdAt),
                    color = if (message.isError) Luma.colors.danger else glass.secondary,
                    style = Luma.type.overline,
                )
            }
        }
        if (showRightAvatar) {
            RoleAvatar(
                avatarUri = userAvatarUri,
                name = userName,
                size = 44.dp,
                cornerRadius = 7.dp,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

@Composable
private fun MessageMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    canRegenerate: Boolean,
    canEdit: Boolean,
    currentReaction: String,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onReact: (String) -> Unit,
    onDelete: () -> Unit,
) {
    LumaDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("❤️", "👍", "😂", "😮", "😢", "🙏").forEach { emoji ->
                val selected = currentReaction == emoji
                Text(
                    text = emoji,
                    fontSize = 18.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) Luma.colors.accentSoft else Color.Transparent)
                        .clickable { onReact(if (selected) "" else emoji) }
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        LumaDivider()
        DropdownMenuItem(
            text = { Text(stringResource(R.string.copy), style = Luma.type.body) },
            leadingIcon = { Icon(IosIcons.Copy, null) },
            onClick = onCopy,
        )
        if (canEdit) {
            DropdownMenuItem(
                text = { Text(tr("编辑消息", "Edit message"), style = Luma.type.body) },
                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                onClick = onEdit,
            )
        }
        if (canRegenerate) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.regenerate), style = Luma.type.body) },
                leadingIcon = { Icon(IosIcons.Refresh, null) },
                onClick = onRegenerate,
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.delete), style = Luma.type.body) },
            leadingIcon = { Icon(IosIcons.Trash, null) },
            onClick = onDelete,
        )
    }
}

@Composable
private fun MessageSearchDialog(
    messages: List<MessageEntity>,
    onDismiss: () -> Unit,
    onSelectIndex: (Int) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val matches = remember(messages, query) {
        val term = query.trim()
        if (term.isEmpty()) emptyList()
        else messages.mapIndexedNotNull { idx, msg ->
            if (msg.content.contains(term, ignoreCase = true)) idx to msg else null
        }.asReversed().take(50)
    }
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("搜索聊天内容", "Search in chat")) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                com.luma.local.ui.components.LumaTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = tr("输入关键词查找历史消息…", "Search messages…"),
                )
                if (query.isNotBlank() && matches.isEmpty()) {
                    Text(tr("没有找到匹配的消息。", "No matching messages found."), style = Luma.type.caption, color = Luma.colors.textSecondary)
                } else {
                    Column(
                        modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        matches.forEach { (idx, msg) ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(LumaRadius.row)
                                    .background(Luma.colors.rowFill)
                                    .clickable { onSelectIndex(idx) }
                                    .padding(10.dp),
                            ) {
                                Text(
                                    text = if (msg.role == MessageEntity.ROLE_USER) tr("我", "Me") else tr("角色", "Role"),
                                    style = Luma.type.overline,
                                    color = Luma.colors.accent,
                                )
                                Text(
                                    text = msg.content,
                                    style = Luma.type.caption,
                                    color = Luma.colors.textPrimary,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("完成", "Done")) }
        },
    )
}

@Composable
private fun EditMessageDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("编辑消息", "Edit message")) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                com.luma.local.ui.components.LumaTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = false,
                    minLines = 3,
                    maxLines = 8,
                )
                Text(
                    tr("修改仅更新本地聊天记录，已生成的 AI 回复不会自动重算。", "Edits update local chat history only; existing AI replies are not regenerated automatically."),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(text) },
                enabled = text.trim().isNotEmpty() && text.length <= 4000,
            ) { Text(tr("保存", "Save")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun TypingIndicator() {
    val colors = Luma.colors
    val reduced = rememberReducedMotion()
    Row(
        modifier = Modifier.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { index ->
            val alpha = if (reduced) {
                0.55f
            } else {
                val transition = rememberInfiniteTransition(label = "typing$index")
                val animated by transition.animateFloat(
                    initialValue = 0.18f,
                    targetValue = 0.95f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 620, delayMillis = index * 140, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "alpha$index",
                )
                abs(animated)
            }
            Box(
                modifier = Modifier
                    .padding(end = 5.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(colors.accentSoft.copy(alpha = alpha)),
            )
        }
    }
}

@Composable
private fun ScrollToBottomButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Luma.colors
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .liquidGlass(CircleShape, elevated = true)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = IosIcons.ArrowDown,
            contentDescription = stringResource(R.string.scroll_to_bottom),
            tint = Luma.colors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun Composer(draft: String, onDraftChange: (String) -> Unit, runtime: ModelRuntimeState,
    ready: Boolean, hasConversation: Boolean, onOpenConversations: () -> Unit,
    cloudActive: Boolean, isGenerating: Boolean, isStopping: Boolean, roleName: String,
    roleDeleted: Boolean,
    pendingAttachments: List<String>, onPickImage: () -> Unit, onPasteClipboard: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSend: () -> Unit, onStop: () -> Unit, onCallClick: () -> Unit, onOpenModels: () -> Unit,
    deepThinking: Boolean, onToggleThinking: () -> Unit, quickReplies: List<String>,
    quickRepliesLoading: Boolean, onQuickReply: (String) -> Unit,
    onRequestQuickReplies: (() -> Unit)? = null,
    onDismissQuickReplies: (() -> Unit)? = null,
    onOpenWhispers: (() -> Unit)? = null,
    /** 竞赛版：在新建会话里运行「任务 × 路由分组」的对照实验。 */
    onRunExperiment: (() -> Unit)? = null,
    onOpenLocation: (() -> Unit)? = null,
    onOpenThoughtLink: (() -> Unit)? = null,
    onOpenSpark: (() -> Unit)? = null,
) {
    val glass = LocalLiquidGlass.current!!
    val colors = Luma.colors
    val blue = colors.accent
    val haptics = LocalHapticFeedback.current
    var showTools by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()
        .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 4.dp)) {
        if (roleDeleted) {
            Text(
                text = tr("角色已删除，历史记录仅可查看；发送已停用。", "Character deleted — history is read-only; sending is disabled."),
                style = Luma.type.caption,
                color = colors.textSecondary,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        if (quickRepliesLoading && !isGenerating) Text(
            stringResource(R.string.quick_replies_loading),
            style = Luma.type.caption,
            color = glass.secondary,
            modifier = Modifier.padding(8.dp),
        )
        if (quickReplies.isNotEmpty() && !isGenerating) Row(Modifier.fillMaxWidth()
            .padding(bottom = 8.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            quickReplies.forEach { reply -> Text(reply, color = if (hasConversation && ready) blue else glass.secondary, style = Luma.type.rowLabel, maxLines = 2,
                modifier = Modifier.widthIn(max = 260.dp).readingSurface(LumaRadius.card)
                    .clickable(enabled = hasConversation && ready) { onQuickReply(reply) }
                    .heightIn(min = 44.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp)) }
            if (onRequestQuickReplies != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .readingSurface(LumaRadius.card)
                        .clickable(enabled = !quickRepliesLoading) { onRequestQuickReplies() }
                        .padding(horizontal = 11.dp, vertical = 10.dp),
                ) {
                    Icon(IosIcons.Refresh, tr("换一组", "More ideas"), tint = glass.secondary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr("换一组", "More ideas"), color = glass.secondary, fontSize = 13.sp)
                }
            }
            if (onDismissQuickReplies != null) {
                IconButton(onClick = onDismissQuickReplies, modifier = Modifier.size(48.dp)) {
                    Icon(IosIcons.Close, tr("收起建议", "Hide suggestions"), tint = glass.secondary, modifier = Modifier.size(16.dp))
                }
            }
        }
        if (pendingAttachments.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 55.dp, bottom = 8.dp)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                pendingAttachments.forEach { path ->
                    Box {
                        AttachmentSquareImage(path, onTap = {}, modifier = Modifier.size(58.dp))
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(44.dp)
                                .clickable(
                                    role = androidx.compose.ui.semantics.Role.Button,
                                    onClick = { onRemoveAttachment(path) },
                                ),
                            contentAlignment = Alignment.TopEnd,
                        ) {
                            Box(
                                Modifier
                                    .padding(top = 3.dp, end = 3.dp)
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(colors.scrim.copy(alpha = 0.62f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    IosIcons.Close,
                                    stringResource(R.string.remove_image),
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                }
                Text(
                    stringResource(R.string.pending_image) + " ${pendingAttachments.size}/$MAX_MESSAGE_ATTACHMENTS",
                    color = glass.secondary, fontSize = 12.sp,
                )
            }
        }
        if (!hasConversation) Text(stringResource(R.string.home_title), color = blue, fontSize = 12.sp,
            modifier = Modifier.padding(start = 56.dp, bottom = 6.dp).clickable(onClick = onOpenConversations))
        else if (!ready) Text(stringResource(R.string.model_not_ready), color = blue, fontSize = 12.sp,
            modifier = Modifier.padding(start = 56.dp, bottom = 6.dp).clickable(onClick = onOpenModels))
        if (deepThinking) Text(
            stringResource(R.string.deep_thinking_on),
            style = Luma.type.overline,
            color = blue,
            modifier = Modifier
                .padding(start = 54.dp, bottom = 6.dp)
                .clip(LumaRadius.chip)
                .background(colors.accentSoft.copy(alpha = 0.34f))
                .clickable(enabled = !isGenerating, onClick = onToggleThinking)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Box {
                IconButton(onClick = { showTools = true }, modifier = Modifier.padding(bottom = 1.dp).size(48.dp)
                    .liquidGlass(CircleShape, source = glass.content, elevated = true)) {
                    Icon(IosIcons.Plus, stringResource(R.string.cd_attachments), tint = glass.foreground, modifier = Modifier.size(20.dp))
                }
                LumaDropdownMenu(
                    expanded = showTools,
                    onDismissRequest = { showTools = false },
                ) {
                    Column(
                        Modifier
                            .width(214.dp)
                            .testTag("chat-glass-tools")
                            .padding(vertical = 4.dp),
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.tools_photo)) },
                            enabled = hasConversation && ready && !isGenerating && !roleDeleted,
                            leadingIcon = { Icon(IosIcons.Photo, null) },
                            onClick = { showTools = false; onPickImage() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.tools_paste_image)) },
                            enabled = hasConversation && ready && !isGenerating && !roleDeleted,
                            leadingIcon = { Icon(IosIcons.Folder, null) },
                            onClick = { showTools = false; onPasteClipboard() },
                        )
                        // 竞赛版隐藏「悄悄话」入口（Edition.whispersEnabled），WhispersScreen 与路由保留。
                        if (com.luma.local.domain.Edition.whispersEnabled) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_whispers)) },
                                enabled = onOpenWhispers != null,
                                leadingIcon = { Icon(IosIcons.Shield, null) },
                                onClick = { showTools = false; onOpenWhispers?.invoke() },
                            )
                        }
                        // 竞赛版：对照实验入口（仅竞赛版显示）。
                        if (com.luma.local.domain.Edition.competition && onRunExperiment != null) {
                            DropdownMenuItem(
                                text = { Text(tr("运行对照实验", "Run controlled experiment")) },
                                enabled = hasConversation && !isGenerating && !roleDeleted,
                                leadingIcon = { Icon(IosIcons.Doc, null) },
                                onClick = { showTools = false; onRunExperiment() },
                            )
                        }
                        if (onRequestQuickReplies != null) {
                            DropdownMenuItem(
                                text = { Text(tr("帮我回复", "Help me reply")) },
                                enabled = hasConversation && ready && !isGenerating && !quickRepliesLoading && !roleDeleted,
                                leadingIcon = { Icon(IosIcons.Sparkle, null) },
                                onClick = { showTools = false; onRequestQuickReplies() },
                            )
                        }
                        if (onOpenLocation != null) {
                            DropdownMenuItem(
                                text = { Text(tr("位置卡片", "Location card")) },
                                enabled = hasConversation && ready && !isGenerating && !roleDeleted,
                                leadingIcon = { Icon(IosIcons.Folder, null) },
                                onClick = { showTools = false; onOpenLocation() },
                            )
                        }
                        if (onOpenThoughtLink != null) {
                            DropdownMenuItem(
                                text = { Text(tr("思维连接", "Thought link")) },
                                enabled = hasConversation && !isGenerating && !roleDeleted,
                                leadingIcon = { Icon(IosIcons.Sparkle, null) },
                                onClick = { showTools = false; onOpenThoughtLink() },
                            )
                        }
                        if (onOpenSpark != null) {
                            DropdownMenuItem(
                                text = { Text(tr("续火花", "Daily spark")) },
                                enabled = hasConversation && ready && !isGenerating && !roleDeleted,
                                leadingIcon = { Icon(Icons.Rounded.Bolt, null) },
                                onClick = { showTools = false; onOpenSpark() },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(if (deepThinking) R.string.thinking_off else R.string.thinking_on)) },
                            enabled = !isGenerating,
                            leadingIcon = { Icon(IosIcons.Sparkle, null) },
                            onClick = { showTools = false; onToggleThinking() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.tools_voice)) },
                            enabled = hasConversation && !roleDeleted,
                            leadingIcon = { Icon(IosIcons.Phone, null) },
                            onClick = { showTools = false; onCallClick() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_models)) },
                            leadingIcon = { Icon(IosIcons.Models, null) },
                            onClick = { showTools = false; onOpenModels() },
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier.weight(1f).liquidGlass(CircleShape, source = glass.content, interactive = false)
                    .padding(start = 14.dp, end = 5.dp, top = 3.dp, bottom = 3.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                BasicTextField(
                    draft, onDraftChange, enabled = hasConversation && !roleDeleted,
                    modifier = Modifier.testTag("chat-draft-input").weight(1f)
                        .heightIn(min = 38.dp, max = 144.dp).padding(vertical = 8.dp),
                    textStyle = Luma.type.body.copy(color = glass.foreground, lineHeight = 21.sp),
                    cursorBrush = SolidColor(blue), maxLines = 6, decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) {
                                Text(stringResource(R.string.input_hint), color = colors.textTertiary,
                                    style = Luma.type.body)
                            }
                            inner()
                        }
                    },
                )
                if (isGenerating || draft.isNotBlank() || pendingAttachments.isNotEmpty()) {
                    val enabled = isGenerating || hasConversation && ready && !roleDeleted
                    val buttonFill = when {
                        isGenerating -> colors.textPrimary
                        enabled -> colors.accent
                        else -> colors.controlTrack
                    }
                    val buttonInk = when {
                        isGenerating -> colors.readingSurface
                        enabled -> colors.onAccent
                        else -> colors.textTertiary
                    }
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (isGenerating) onStop() else onSend()
                            },
                            enabled = enabled,
                            modifier = Modifier.matchParentSize(),
                        ) {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).background(buttonFill),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    if (isGenerating) IosIcons.Stop else IosIcons.ArrowUp,
                                    stringResource(if (isGenerating) R.string.cd_stop else R.string.cd_send),
                                    tint = buttonInk,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (isStopping || cloudActive) {
            Text(
                stringResource(if (isStopping) R.string.footer_stopping else R.string.footer_cloud),
                style = Luma.type.overline,
                color = glass.secondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp).clip(LumaRadius.iconTile)
                    .background(Luma.colors.sceneTop.copy(alpha = 0.94f))
                    .padding(vertical = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistorySheet(
    conversations: List<ConversationEntity>,
    currentId: Long?,
    onDismiss: () -> Unit,
    onSelect: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onNewChat: () -> Unit,
    onClearCurrent: () -> Unit,
    onClearAll: () -> Unit,
) {
    val colors = Luma.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    LumaModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(LumaRadius.hairline)
                    .background(Luma.colors.textSecondary.copy(alpha = 0.3f)),
            )
        },
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.menu_history),
                    style = Luma.type.sectionTitle,
                    color = Luma.colors.textPrimary,
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onNewChat) {
                    Text(stringResource(R.string.hist_new), color = colors.accentSoft)
                }
            }

            if (conversations.isEmpty()) {
                Text(
                    text = stringResource(R.string.hist_empty),
                    style = Luma.type.body,
                    color = Luma.colors.textSecondary,
                    modifier = Modifier.padding(20.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 460.dp)) {
                    items(items = conversations, key = { it.id }) { conversation ->
                        val selected = conversation.id == currentId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .clip(RoundedCornerShape(LumaRadius.sm))
                                .background(
                                    if (selected) colors.userBubble
                                    else Color.Transparent,
                                )
                                .clickable { onSelect(conversation.id) }
                                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (conversation.title == "新对话" || conversation.title == "New chat") {
                                        stringResource(R.string.action_new_chat)
                                    } else {
                                        conversation.title
                                    },
                                    style = Luma.type.body,
                                    color = if (selected) Luma.colors.textPrimary
                                    else Luma.colors.textPrimary.copy(alpha = 0.86f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = formatRelativeTime(conversation.updatedAt),
                                    style = Luma.type.overline,
                                    color = Luma.colors.textSecondary.copy(alpha = 0.65f),
                                )
                            }
                            IconButton(onClick = { onDelete(conversation.id) }) {
                                Icon(
                                    imageVector = IosIcons.Trash,
                                    contentDescription = stringResource(R.string.delete_convo),
                                    tint = Luma.colors.textSecondary.copy(alpha = 0.6f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            LumaDivider(modifier = Modifier.padding(top = LumaSpace.s))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onClearCurrent) {
                    Text(stringResource(R.string.hist_clear_current), color = colors.danger, style = Luma.type.rowLabel)
                }
                TextButton(onClick = onClearAll) {
                    Text(stringResource(R.string.hist_delete_all), color = Luma.colors.textSecondary, style = Luma.type.rowLabel)
                }
            }
        }
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(title, style = Luma.type.sectionTitle, color = Luma.colors.textPrimary)
        },
        text = {
            Text(
                body,
                style = Luma.type.body,
                color = Luma.colors.textSecondary,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = Luma.colors.danger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
fun GradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = Luma.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(LumaRadius.sm))
            .background(
                if (enabled) Brush.linearGradient(listOf(colors.accent, colors.accent))
                else Brush.linearGradient(
                    listOf(
                        Luma.colors.readingSurface,
                        Luma.colors.readingSurface,
                    ),
                ),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) Color.White else Luma.colors.textSecondary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = Luma.type.rowLabel.copy(fontWeight = FontWeight.SemiBold),
            color = if (enabled) Color.White else Luma.colors.textSecondary,
        )
    }
}

// 流式生成时列表随节流后的 token 重组，缓存格式化器与 Date，避免每条消息每次重组都分配。
// 仅 Compose 主线程调用。
private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
private val clockDate = Date()

private fun formatClock(timestamp: Long): String {
    clockDate.time = timestamp
    return clockFormat.format(clockDate)
}

/** 微信经典小尖角聊天气泡（圆角矩形 + 顶部对准 44dp 方头像中心的侧边小三角）。 */
private class WeChatBubbleShape(private val outgoing: Boolean) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ): androidx.compose.ui.graphics.Outline {
        val tailW = with(density) { 6.dp.toPx() }
        val r = with(density) { 6.dp.toPx() }.coerceAtMost(minOf(size.width - tailW, size.height) / 2f)
        val arrowHalf = with(density) { 5.5.dp.toPx() }
        val arrowY = with(density) { 22.dp.toPx() }.coerceIn(r + arrowHalf + 1f, (size.height - r - arrowHalf - 1f).coerceAtLeast(r + arrowHalf + 1f))
        val path = androidx.compose.ui.graphics.Path()
        if (outgoing) {
            val left = 0f
            val right = (size.width - tailW).coerceAtLeast(r * 2f)
            path.moveTo(left + r, 0f)
            path.lineTo(right - r, 0f)
            path.quadraticTo(right, 0f, right, r)
            if (size.height >= (r + arrowHalf) * 2f) {
                path.lineTo(right, arrowY - arrowHalf)
                path.lineTo(size.width, arrowY)
                path.lineTo(right, arrowY + arrowHalf)
            }
            path.lineTo(right, size.height - r)
            path.quadraticTo(right, size.height, right - r, size.height)
            path.lineTo(left + r, size.height)
            path.quadraticTo(left, size.height, left, size.height - r)
            path.lineTo(left, r)
            path.quadraticTo(left, 0f, left + r, 0f)
        } else {
            val left = tailW
            val right = size.width
            path.moveTo(left + r, 0f)
            path.lineTo(right - r, 0f)
            path.quadraticTo(right, 0f, right, r)
            path.lineTo(right, size.height - r)
            path.quadraticTo(right, size.height, right - r, size.height)
            path.lineTo(left + r, size.height)
            path.quadraticTo(left, size.height, left, size.height - r)
            if (size.height >= (r + arrowHalf) * 2f) {
                path.lineTo(left, arrowY + arrowHalf)
                path.lineTo(0f, arrowY)
                path.lineTo(left, arrowY - arrowHalf)
            }
            path.lineTo(left, r)
            path.quadraticTo(left, 0f, left + r, 0f)
        }
        path.close()
        return androidx.compose.ui.graphics.Outline.Generic(path)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduledMessagesSheet(
    items: List<com.luma.local.data.db.ScheduledMessageEntity>,
    roleName: String,
    onSchedule: suspend (String, Long) -> String?,
    onCancel: (Long) -> Unit,
    onRetry: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Luma.colors
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by remember { mutableStateOf("") }
    var atMillis by remember { mutableStateOf(System.currentTimeMillis() + 3_600_000L) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    val timeFormat = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    LumaModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(LumaRadius.hairline)
                    .background(colors.textSecondary.copy(alpha = 0.3f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .heightIn(max = 560.dp),
        ) {
            Text(
                text = tr("发给「$roleName」的定时消息", "Scheduled messages for $roleName"),
                style = Luma.type.sectionTitle,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(10.dp))
            BasicTextField(
                value = text,
                onValueChange = { if (it.length <= 4000) { text = it; error = null } },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp)
                    .clip(LumaRadius.chip)
                    .background(colors.controlTrack)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                textStyle = Luma.type.body.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) {
                            Text(
                                tr("消息内容", "Message"),
                                style = Luma.type.body,
                                color = colors.textTertiary,
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showDatePicker = true }) {
                    Text(tr("发送时间", "Send time"), color = colors.accent)
                }
                Text(
                    text = timeFormat.format(Date(atMillis)),
                    style = Luma.type.body,
                    color = colors.textSecondary,
                )
                TextButton(onClick = {
                    val calendar = java.util.Calendar.getInstance().apply { timeInMillis = atMillis }
                    TimePickerDialog(
                        context,
                        { _, hour, minute ->
                            calendar.set(java.util.Calendar.HOUR_OF_DAY, hour)
                            calendar.set(java.util.Calendar.MINUTE, minute)
                            calendar.set(java.util.Calendar.SECOND, 0)
                            atMillis = calendar.timeInMillis
                        },
                        calendar.get(java.util.Calendar.HOUR_OF_DAY),
                        calendar.get(java.util.Calendar.MINUTE),
                        true,
                    ).show()
                }) {
                    Text(tr("改时间", "Time"), color = colors.accent)
                }
            }
            error?.let {
                Text(it, style = Luma.type.caption, color = colors.danger)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    enabled = !saving && text.isNotBlank(),
                    onClick = {
                        saving = true
                        error = null
                        scope.launch {
                            val failure = onSchedule(text, atMillis)
                            saving = false
                            if (failure == null) text = "" else error = failure
                        }
                    },
                ) {
                    Text(
                        if (saving) tr("正在排程…", "Scheduling…") else tr("加入定时队列", "Add to queue"),
                        color = if (text.isNotBlank() && !saving) colors.accent else colors.textTertiary,
                    )
                }
            }
            HorizontalDivider(color = colors.divider)
            if (items.isEmpty()) {
                Text(
                    tr("还没有定时消息", "No scheduled messages yet"),
                    style = Luma.type.body,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                Column(
                    modifier = Modifier
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    items.forEach { item ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(
                                item.text,
                                style = Luma.type.body,
                                color = colors.textPrimary,
                                maxLines = 3,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${timeFormat.format(Date(item.scheduledAtMillis))} · ${scheduledStatusLabel(item.status)}",
                                    style = Luma.type.caption,
                                    color = colors.textSecondary,
                                )
                                Spacer(Modifier.weight(1f))
                                if (item.status == com.luma.local.data.db.ScheduledMessageEntity.STATUS_PENDING) {
                                    TextButton(onClick = { onCancel(item.id) }) {
                                        Text(tr("取消", "Cancel"), color = colors.danger)
                                    }
                                } else if (item.status == com.luma.local.data.db.ScheduledMessageEntity.STATUS_FAILED) {
                                    TextButton(onClick = { onRetry(item.id) }) {
                                        Text(tr("重新尝试", "Retry"), color = colors.accent)
                                    }
                                }
                            }
                            if (item.status == com.luma.local.data.db.ScheduledMessageEntity.STATUS_FAILED &&
                                item.errorMessage.isNotBlank()
                            ) {
                                Text(item.errorMessage, style = Luma.type.caption, color = colors.danger)
                            }
                        }
                        HorizontalDivider(color = colors.divider)
                    }
                }
            }
            Text(
                tr("应用在前台时会自动处理到期消息；后台发送不保证准点。", "Due messages run while the app is in the foreground; background delivery is not guaranteed."),
                style = Luma.type.caption,
                color = colors.textTertiary,
                modifier = Modifier.padding(vertical = 10.dp),
            )
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = atMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { selected ->
                        val old = java.util.Calendar.getInstance().apply { timeInMillis = atMillis }
                        val next = java.util.Calendar.getInstance().apply {
                            timeInMillis = selected
                            set(java.util.Calendar.HOUR_OF_DAY, old.get(java.util.Calendar.HOUR_OF_DAY))
                            set(java.util.Calendar.MINUTE, old.get(java.util.Calendar.MINUTE))
                            set(java.util.Calendar.SECOND, 0)
                        }
                        atMillis = next.timeInMillis
                    }
                    showDatePicker = false
                }) { Text(tr("确定", "OK")) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text(tr("取消", "Cancel")) }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

private fun scheduledStatusLabel(status: String): String = when (status) {
    com.luma.local.data.db.ScheduledMessageEntity.STATUS_PENDING -> com.luma.local.util.AppLanguage.tr("等待发送", "Pending")
    com.luma.local.data.db.ScheduledMessageEntity.STATUS_SENDING -> com.luma.local.util.AppLanguage.tr("正在发送", "Sending")
    com.luma.local.data.db.ScheduledMessageEntity.STATUS_SENT -> com.luma.local.util.AppLanguage.tr("已发送", "Sent")
    com.luma.local.data.db.ScheduledMessageEntity.STATUS_CANCELLED -> com.luma.local.util.AppLanguage.tr("已取消", "Cancelled")
    else -> com.luma.local.util.AppLanguage.tr("发送失败", "Failed")
}


private data class ClipboardRead(
    val text: String = "",
    val imageUris: List<Uri> = emptyList(),
    val error: String? = null,
)

/** 只在用户点「粘贴」时读取主剪贴板；不注册监听器，也不在后台轮询。 */
private fun readClipboard(context: Context): ClipboardRead = try {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clip = manager?.primaryClip
    if (clip == null || clip.itemCount == 0) {
        ClipboardRead()
    } else {
        val texts = mutableListOf<String>()
        val uris = mutableListOf<Uri>()
        for (index in 0 until clip.itemCount) {
            val item = clip.getItemAt(index)
            val uri = item.uri
            if (uri != null) {
                val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                // 已知图片直接收；mime 未知时也交给拷贝流程，读取失败会走统一提示。
                if (mime == null || mime.startsWith("image/")) uris += uri
                else item.coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)
            } else {
                item.text?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)
                    ?: item.coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)
            }
        }
        ClipboardRead(texts.joinToString("\n"), uris)
    }
} catch (t: Throwable) {
    ClipboardRead(error = t.message?.take(120))
}
