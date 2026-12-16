package com.luma.local.ui

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.luma.local.di.AppContainer
import com.luma.local.domain.ColorStyle
import com.luma.local.domain.ThemePreference
import com.luma.local.ui.chat.ChatScreen
import com.luma.local.ui.chat.ChatViewModel
import com.luma.local.ui.chat.GroupChatScreen
import com.luma.local.ui.chat.GroupChatViewModel
import com.luma.local.ui.components.LumaBackdrop
import com.luma.local.ui.components.LumaOverlayScene
import com.luma.local.ui.home.HomeScreen
import com.luma.local.ui.home.IdentitiesScreen
import com.luma.local.ui.home.ModelHubScreen
import com.luma.local.ui.home.MyScreen
import com.luma.local.ui.incoming.IncomingCallOverlay
import com.luma.local.ui.incoming.IncomingCallSettingsScreen
import com.luma.local.ui.membership.MembershipScreen
import com.luma.local.ui.membership.MembershipViewModel
import com.luma.local.ui.modeldetail.ModelSettingsScreen
import com.luma.local.ui.modeldetail.ModelSettingsViewModel
import com.luma.local.ui.models.ModelsScreen
import com.luma.local.ui.models.ModelsSection
import com.luma.local.ui.models.ModelsViewModel
import com.luma.local.ui.moments.DivinationScreen
import com.luma.local.ui.moments.MemoryScreen
import com.luma.local.ui.moments.MomentGenerationScreen
import com.luma.local.ui.moments.MomentPromptEditorScreen
import com.luma.local.ui.moments.MomentsViewModel
import com.luma.local.ui.moments.WhispersScreen
import com.luma.local.ui.moments.WorldsScreen
import com.luma.local.ui.navigation.HomeTab
import com.luma.local.ui.navigation.LumaDestination
import com.luma.local.ui.navigation.NavDirection
import com.luma.local.ui.navigation.rememberLumaNavigator
import com.luma.local.ui.roles.PromptEditorScreen
import com.luma.local.ui.roles.PromptEditorViewModel
import com.luma.local.ui.roles.RoleChatSettingsScreen
import com.luma.local.ui.roles.RoleEditScreen
import com.luma.local.ui.roles.RoleEditViewModel
import com.luma.local.ui.roles.RolesScreen
import com.luma.local.ui.roles.RolesViewModel
import com.luma.local.ui.roles.VirtualPhoneScreen
import com.luma.local.ui.roles.VirtualPhoneViewModel
import com.luma.local.ui.voice.VoiceChatSheet
import com.luma.local.ui.settings.ChatMigrationScreen
import com.luma.local.ui.settings.CloudEditorScreen
import com.luma.local.ui.settings.SettingsScreen
import com.luma.local.ui.settings.SettingsSection
import com.luma.local.ui.settings.SettingsViewModel
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaMotion
import com.luma.local.ui.theme.LumaTheme
import com.luma.local.ui.worlds.WorldQrImportScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Material 3 Shared-Axis X 路由转场规范：
 * - Forward（压栈前进）：右侧 28dp 轻位移 + 淡入，原页左移 1/3 + 淡出；
 * - Backward（出栈返回）：反向平滑回归；
 * - Replace（同级替换）：纯 120ms 淡入淡出。
 */
private fun lumaRouteSpec(
    shift: Int,
    direction: NavDirection,
): AnimatedContentTransitionScope<LumaDestination>.() -> ContentTransform = {
    when (direction) {
        NavDirection.Forward -> (
            fadeIn(tween(LumaMotion.slow, easing = LumaMotion.decelerate)) +
                slideInHorizontally(tween(LumaMotion.slow, easing = LumaMotion.decelerate)) { shift } +
                scaleIn(tween(LumaMotion.slow, easing = LumaMotion.decelerate), initialScale = 0.985f)
            ) togetherWith (
            fadeOut(tween(LumaMotion.base, easing = LumaMotion.accelerate)) +
                slideOutHorizontally(tween(LumaMotion.base, easing = LumaMotion.accelerate)) { -shift / 3 }
            )
        NavDirection.Backward -> (
            fadeIn(tween(LumaMotion.base, easing = LumaMotion.decelerate)) +
                slideInHorizontally(tween(LumaMotion.base, easing = LumaMotion.decelerate)) { -shift / 3 }
            ) togetherWith (
            fadeOut(tween(LumaMotion.base, easing = LumaMotion.accelerate)) +
                slideOutHorizontally(tween(LumaMotion.base, easing = LumaMotion.accelerate)) { shift } +
                scaleOut(tween(LumaMotion.base, easing = LumaMotion.accelerate), targetScale = 0.985f)
            )
        NavDirection.Replace -> fadeIn(tween(LumaMotion.fast, easing = LumaMotion.standard)) togetherWith
            fadeOut(tween(LumaMotion.fast, easing = LumaMotion.standard))
    }
}

@Composable
fun LumaRoot(
    container: AppContainer,
    incomingModels: StateFlow<List<Uri>>,
    onIncomingConsumed: () -> Unit,
) {
    val factory = remember(container) { LumaViewModelFactory(container) }
    val chatVm: ChatViewModel = viewModel(factory = factory)
    val groupChatVm: GroupChatViewModel = viewModel(factory = factory)
    val modelsVm: ModelsViewModel = viewModel(factory = factory)
    val settingsVm: SettingsViewModel = viewModel(factory = factory)
    val rolesVm: RolesViewModel = viewModel(factory = factory)
    val promptVm: PromptEditorViewModel = viewModel(factory = factory)
    val momentsVm: MomentsViewModel = viewModel(factory = factory)
    val membershipVm: MembershipViewModel = viewModel(factory = factory)

    val settings by chatVm.settings.collectAsStateWithLifecycle()
    val runtime by chatVm.runtime.collectAsStateWithLifecycle()
    val allRoles by chatVm.roles.collectAsStateWithLifecycle()
    val groupConversations by groupChatVm.conversations.collectAsStateWithLifecycle()

    val dark = when (settings.theme) {
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
    }

    val navigator = rememberLumaNavigator()
    var newRoleSession by rememberSaveable { mutableIntStateOf(0) }
    var newChatRequest by rememberSaveable { mutableIntStateOf(0) }
    var autoStartVoiceCall by rememberSaveable { mutableStateOf(false) }
    var openHistoryRequest by rememberSaveable { mutableLongStateOf(0L) }
    // -1 = 不显示；0 = 内置 Luma 的全局音色设置；>0 = 指定角色音色设置。
    var voiceSettingsRoleId by rememberSaveable { mutableLongStateOf(-1L) }
    val incomingCallState by container.incomingCallRepository.uiState.collectAsStateWithLifecycle()
    val rootScope = rememberCoroutineScope()

    // Android 14/15/16 预测性返回手势（Predictive Back）：
    // 1. 栈内有二级页时，实时响应边缘侧滑进度并缩放/圆角预览返回；
    // 2. 在非起始顶层 Tab（角色/朋友圈/我的）按返回键时，遵循 Google 固定起始页原则回到「信息」；
    // 3. 在干净的「信息」首页按返回键时，交由系统执行原生预测性返回桌面。
    var predictiveProgress by remember { mutableFloatStateOf(0f) }
    var predictiveEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    PredictiveBackHandler(enabled = navigator.canPop) { events: Flow<BackEventCompat> ->
        try {
            events.collect { event ->
                predictiveProgress = event.progress
                predictiveEdge = event.swipeEdge
            }
            predictiveProgress = 0f
            val popped = navigator.current
            if (popped is LumaDestination.RoleEdit && popped.returnToRolePicker) {
                newChatRequest++
            }
            navigator.pop()
        } catch (_: CancellationException) {
            predictiveProgress = 0f
        }
    }

    BackHandler(enabled = !navigator.canPop && navigator.activeTab != HomeTab.Messages) {
        navigator.selectTab(HomeTab.Messages)
    }

    // 聊天页点角色头像/姓名一律进入资料卡；roleId = 0 的内置 Luma 会话也有完整资料卡。
    val openChatRoleSettings = {
        val roleId = chatVm.currentRoleId.value
        navigator.push(
            LumaDestination.RoleChatSettings(
                roleId = roleId,
                conversationId = chatVm.currentConversationId.value ?: 0L,
            ),
        )
    }

    // 从外部「打开 / 分享」进来的模型文件：直接压入模型管理页并开始导入。
    val incoming by incomingModels.collectAsStateWithLifecycle()
    LaunchedEffect(incoming) {
        if (incoming.isEmpty()) return@LaunchedEffect
        navigator.push(LumaDestination.Models(ModelsSection.Manage))
        modelsVm.importModels(incoming)
        onIncomingConsumed()
    }

    val density = LocalDensity.current
    val routeShift = with(density) { 28.dp.roundToPx() }
    val predictiveShiftPx = with(density) { 24.dp.toPx() }
    val smoothBackProgress by animateFloatAsState(
        targetValue = predictiveProgress,
        animationSpec = if (predictiveProgress > 0f) snap() else tween(LumaMotion.fast, easing = LumaMotion.standard),
        label = "predictiveBackProgress",
    )

    LumaTheme(
        darkTheme = dark,
        dynamicColor = settings.colorStyle == ColorStyle.DYNAMIC,
        accentTint = settings.accentTint,
    ) {
        ApplySystemBars(dark = dark)
        Box(Modifier.fillMaxSize()) {
            if (smoothBackProgress > 0.001f) {
                LumaBackdrop()
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Luma.colors.scrim.copy(alpha = 0.24f * (1f - smoothBackProgress))),
                )
            }
            val predictiveModifier = if (smoothBackProgress > 0.001f) {
                val sign = if (predictiveEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
                val corner = (24f * smoothBackProgress).dp
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = 1f - 0.08f * smoothBackProgress
                        scaleX = s
                        scaleY = s
                        translationX = sign * predictiveShiftPx * smoothBackProgress
                    }
                    .clip(RoundedCornerShape(corner))
            } else {
                Modifier.fillMaxSize()
            }

            Box(predictiveModifier) {
                AnimatedContent(
                    targetState = navigator.current,
                    transitionSpec = lumaRouteSpec(routeShift, navigator.lastDirection),
                    contentKey = { LumaDestination.encode(it) },
                    label = "lumaRoute",
                ) { current ->
                    LumaOverlayScene {
                        when (current) {
                            LumaDestination.Home -> HomeScreen(
                                vm = chatVm,
                                runtime = runtime,
                                activeTab = navigator.activeTab,
                                tabReselectSeq = navigator.tabReselectSeq,
                                onSelectTab = { navigator.selectTab(it) },
                                onOpenChat = { navigator.push(LumaDestination.Chat) },
                                onOpenModelHub = { navigator.push(LumaDestination.ModelHub) },
                                onOpenSettings = { navigator.push(LumaDestination.Settings(SettingsSection.Overview)) },
                                onCloudApi = { navigator.push(LumaDestination.Settings(SettingsSection.Cloud)) },
                                onOpenGroupChat = { id ->
                                    groupChatVm.close()
                                    if (id != null) groupChatVm.open(id)
                                    navigator.push(LumaDestination.GroupChat)
                                },
                                groupConversations = groupConversations,
                                momentsVm = momentsVm,
                                onOpenGenerator = { navigator.push(LumaDestination.MomentGenerate(it)) },
                                onOpenMomentsBackup = { navigator.push(LumaDestination.Settings(SettingsSection.Data)) },
                                onOpenDivination = { navigator.push(LumaDestination.Divination) },
                                onCreateRole = { picker ->
                                    newRoleSession++
                                    navigator.push(LumaDestination.RoleEdit(-1L, newRoleSession, picker))
                                },
                                newChatRequest = newChatRequest,
                                onNewChatRequestConsumed = { newChatRequest = 0 },
                                rolesContent = { rolesScrollState ->
                                    RolesScreen(
                                        vm = rolesVm,
                                        onBack = { navigator.selectTab(HomeTab.Messages) },
                                        onEditRole = { id ->
                                            val session = if (id <= 0L) ++newRoleSession else 0
                                            navigator.push(LumaDestination.RoleEdit(id, session, false))
                                        },
                                        onOpenPresets = { navigator.push(LumaDestination.PromptEditor) },
                                        embedded = true,
                                        scrollState = rolesScrollState,
                                    )
                                },
                                myContent = { myScrollState ->
                                    MyScreen(
                                        vm = chatVm,
                                        onSettings = { navigator.push(LumaDestination.Settings(SettingsSection.Overview)) },
                                        onRoles = { navigator.selectTab(HomeTab.Roles) },
                                        onChat = { navigator.selectTab(HomeTab.Messages) },
                                        onMembership = { navigator.push(LumaDestination.Membership) },
                                        onIdentities = { navigator.push(LumaDestination.Identities) },
                                        onWorlds = { navigator.push(LumaDestination.Worlds) },
                                        onImportWorld = { navigator.push(LumaDestination.WorldQrImport) },
                                        onChatMigration = { navigator.push(LumaDestination.ChatMigration) },
                                        onMemory = { navigator.push(LumaDestination.Memory) },
                                        onModels = { navigator.push(LumaDestination.ModelHub) },
                                        onIncomingCalls = { navigator.push(LumaDestination.IncomingCallSettings) },
                                        scrollState = myScrollState,
                                    )
                                },
                            )

                            is LumaDestination.Settings -> SettingsScreen(
                                vm = settingsVm,
                                runtime = runtime,
                                onBack = { navigator.pop() },
                                initialSection = current.section,
                                embedded = false,
                                onFreshCloudChat = { navigator.popToHome(HomeTab.Messages) },
                                onOpenModels = { navigator.push(LumaDestination.Models(ModelsSection.Manage)) },
                                onClearAllChats = chatVm::clearAllChats,
                                onCheckModel = chatVm::checkLocalModel,
                                onOpenMembership = { navigator.push(LumaDestination.Membership) },
                                onOpenCloudEditor = { id -> navigator.push(LumaDestination.CloudEdit(id)) },
                                onOpenSection = { section -> navigator.push(LumaDestination.Settings(section)) },
                            )

                            LumaDestination.Identities -> IdentitiesScreen(
                                vm = chatVm,
                                onBack = { navigator.pop() },
                            )

                            LumaDestination.ModelHub -> ModelHubScreen(
                                cloud = settings.cloud,
                                runtime = runtime,
                                onBack = { navigator.pop() },
                                onDownload = { navigator.push(LumaDestination.Models(ModelsSection.Downloads)) },
                                onLocal = { uris ->
                                    modelsVm.importModels(uris)
                                    navigator.push(LumaDestination.Models(ModelsSection.Manage))
                                },
                                onApi = { navigator.push(LumaDestination.Settings(SettingsSection.Cloud)) },
                                onManage = { navigator.push(LumaDestination.Models(ModelsSection.Manage)) },
                                embedded = false,
                            )

                            is LumaDestination.MomentGenerate -> MomentGenerationScreen(
                                vm = momentsVm,
                                runtime = runtime,
                                momentId = current.momentId,
                                onBack = { navigator.pop() },
                                onModels = { navigator.push(LumaDestination.ModelHub) },
                                onRoles = { navigator.push(LumaDestination.RolesStandalone) },
                                onPromptEditor = { navigator.push(LumaDestination.MomentPromptEditor) },
                                onMembership = { navigator.push(LumaDestination.Membership) },
                            )

                            LumaDestination.Membership -> MembershipScreen(
                                vm = membershipVm,
                                onBack = { navigator.pop() },
                            )

                            is LumaDestination.CloudEdit -> CloudEditorScreen(
                                vm = settingsVm,
                                id = current.connectionId,
                                onBack = { navigator.pop() },
                                onSaved = { navigator.pop() },
                            )

                            LumaDestination.MomentPromptEditor -> MomentPromptEditorScreen(
                                vm = momentsVm,
                                onBack = { navigator.pop() },
                            )

                            LumaDestination.Worlds -> {
                                val identity by chatVm.activeIdentity.collectAsStateWithLifecycle()
                                val roles by chatVm.roles.collectAsStateWithLifecycle()
                                WorldsScreen(
                                    repository = container.worldRepository,
                                    identityId = identity.id,
                                    roles = roles,
                                    onTransfer = { navigator.push(LumaDestination.WorldQrImport) },
                                    onBack = { navigator.pop() },
                                )
                            }

                            LumaDestination.Memory -> {
                                val identity by chatVm.activeIdentity.collectAsStateWithLifecycle()
                                val roles by chatVm.roles.collectAsStateWithLifecycle()
                                MemoryScreen(
                                    repository = container.memoryRepository,
                                    worldRepository = container.worldRepository,
                                    identityId = identity.id,
                                    identityName = identity.name,
                                    roles = roles,
                                    summarySettings = settings.memorySummary,
                                    onUpdateSummarySettings = { next ->
                                        rootScope.launch { container.settingsRepository.setMemorySummarySettings(next) }
                                    },
                                    onBack = { navigator.pop() },
                                )
                            }

                            LumaDestination.Divination -> DivinationScreen(onBack = { navigator.pop() })

                            LumaDestination.GroupChat -> GroupChatScreen(
                                vm = groupChatVm,
                                onBack = { navigator.pop() },
                            )

                            LumaDestination.Whispers -> {
                                val identity by chatVm.activeIdentity.collectAsStateWithLifecycle()
                                val role by chatVm.currentRole.collectAsStateWithLifecycle()
                                val effective by chatVm.effectiveSettings.collectAsStateWithLifecycle()
                                role?.let {
                                    WhispersScreen(container.momentRepository, identity.id, it, effective.cloud.enabled) {
                                        navigator.pop()
                                    }
                                }
                            }

                            LumaDestination.Chat -> ChatScreen(
                                vm = chatVm,
                                onBack = { navigator.pop() },
                                onOpenConversations = { navigator.popToHome(HomeTab.Messages) },
                                onOpenModels = {
                                    if (chatVm.currentRole.value?.id?.let { it > 0L } == true) {
                                        openChatRoleSettings()
                                    } else {
                                        navigator.push(LumaDestination.ModelHub)
                                    }
                                },
                                onOpenSettings = { navigator.push(LumaDestination.Settings(SettingsSection.Overview)) },
                                onOpenCloudSettings = { navigator.push(LumaDestination.Settings(SettingsSection.Cloud)) },
                                onOpenRoleSettings = openChatRoleSettings,
                                onOpenWhispers = { navigator.push(LumaDestination.Whispers) },
                                onRunExperiment = { chatVm.runExperiment() },
                                onOpenCallModels = { navigator.push(LumaDestination.Models(ModelsSection.Manage)) },
                                autoStartCall = autoStartVoiceCall,
                                onAutoStartCallConsumed = { autoStartVoiceCall = false },
                                openHistoryRequest = openHistoryRequest,
                            )

                            LumaDestination.IncomingCallSettings -> {
                                val roles by chatVm.roles.collectAsStateWithLifecycle()
                                IncomingCallSettingsScreen(
                                    repository = container.incomingCallRepository,
                                    settings = settings.incomingCall,
                                    roles = roles,
                                    onBack = { navigator.pop() },
                                )
                            }

                            LumaDestination.WorldQrImport -> {
                                val identity by chatVm.activeIdentity.collectAsStateWithLifecycle()
                                WorldQrImportScreen(
                                    identityId = identity.id,
                                    worldRepo = container.worldRepository,
                                    roleRepo = container.roleRepository,
                                    onBack = { navigator.pop() },
                                )
                            }

                            LumaDestination.ChatMigration -> ChatMigrationScreen(
                                fullBackupRepo = container.fullBackupRepository,
                                chatRepo = container.chatRepository,
                                onBack = { navigator.pop() },
                            )

                            is LumaDestination.RoleChatSettings -> RoleChatSettingsScreen(
                                vm = viewModel(
                                    key = "role-chat-settings-${current.roleId}-${current.conversationId}",
                                    factory = remember(container, current.roleId, current.conversationId) {
                                        LumaViewModelFactory(
                                            container,
                                            roleId = current.roleId,
                                            conversationId = current.conversationId,
                                        )
                                    },
                                ),
                                onBack = { navigator.pop() },
                                onEditRole = { id ->
                                    if (id > 0L) {
                                        navigator.push(LumaDestination.RoleEdit(id, 0, false))
                                    } else {
                                        // 内置 Luma 没有数据库角色行，编辑即创建一份可保存的角色副本。
                                        newRoleSession++
                                        navigator.push(LumaDestination.RoleEdit(-1L, newRoleSession, false))
                                    }
                                },
                                onVoiceSettings = { id -> voiceSettingsRoleId = id },
                                onCall = {
                                    autoStartVoiceCall = true
                                    navigator.pop()
                                },
                                onNewConversation = { id ->
                                    chatVm.newChat(id)
                                    navigator.popToHome(HomeTab.Messages)
                                    navigator.push(LumaDestination.Chat)
                                },
                                onHistory = {
                                    openHistoryRequest++
                                    navigator.pop()
                                },
                                onOpenVirtualPhone = { id -> navigator.push(LumaDestination.VirtualPhone(id)) },
                            )

                            is LumaDestination.VirtualPhone -> {
                                val vm: VirtualPhoneViewModel = viewModel(
                                    key = "virtual-phone-${current.roleId}",
                                    factory = remember(container, current.roleId) {
                                        LumaViewModelFactory(container, roleId = current.roleId)
                                    },
                                )
                                LaunchedEffect(current.roleId) { vm.open(current.roleId) }
                                val allRoles by chatVm.roles.collectAsStateWithLifecycle()
                                VirtualPhoneScreen(
                                    vm = vm,
                                    roleName = allRoles.firstOrNull { it.id == current.roleId }?.name.orEmpty(),
                                    onBack = { navigator.pop() },
                                    onOpenGroupChats = { navigator.push(LumaDestination.GroupChat) },
                                )
                            }

                            is LumaDestination.Models -> ModelsScreen(
                                vm = modelsVm,
                                onBack = { navigator.pop() },
                                initialSection = current.section,
                                onUnload = chatVm::unloadModel,
                                onReload = chatVm::loadSelectedModel,
                                onOpenModelSettings = { id -> navigator.push(LumaDestination.ModelDetail(id)) },
                            )

                            is LumaDestination.ModelDetail -> {
                                val detailVm: ModelSettingsViewModel = viewModel(
                                    key = "model-settings-${current.modelId}",
                                    factory = remember(container, current.modelId) {
                                        LumaViewModelFactory(container, current.modelId)
                                    },
                                )
                                ModelSettingsScreen(
                                    vm = detailVm,
                                    onBack = { navigator.pop() },
                                )
                            }

                            LumaDestination.RolesStandalone -> RolesScreen(
                                vm = rolesVm,
                                onBack = { navigator.pop() },
                                onEditRole = { id ->
                                    val session = if (id <= 0L) ++newRoleSession else 0
                                    navigator.push(LumaDestination.RoleEdit(id, session, false))
                                },
                                onOpenPresets = { navigator.push(LumaDestination.PromptEditor) },
                            )

                            is LumaDestination.RoleEdit -> {
                                val roleEditVm: RoleEditViewModel = viewModel(
                                    key = if (current.roleId <= 0L) "role-new-${current.session}" else "role-edit-${current.roleId}",
                                    factory = remember(container, current.roleId) {
                                        LumaViewModelFactory(container, roleId = current.roleId)
                                    },
                                )
                                RoleEditScreen(
                                    vm = roleEditVm,
                                    onBack = {
                                        if (current.returnToRolePicker) newChatRequest++
                                        navigator.pop()
                                    },
                                    onSaved = {
                                        if (current.returnToRolePicker) newChatRequest++
                                        navigator.pop()
                                    },
                                    onOpenPresets = { navigator.push(LumaDestination.PromptEditor) },
                                    onOpenVoiceSettings = { id -> voiceSettingsRoleId = id },
                                    onOpenVirtualPhone = { id -> navigator.push(LumaDestination.VirtualPhone(id)) },
                                )
                            }

                            LumaDestination.PromptEditor -> PromptEditorScreen(
                                vm = promptVm,
                                onBack = { navigator.pop() },
                            )
                        }
                    }
                }
            }
            if (voiceSettingsRoleId >= 0L) {
                VoiceChatSheet(
                    vm = chatVm,
                    role = allRoles.firstOrNull { it.id == voiceSettingsRoleId },
                    settingsOnly = true,
                    onDismiss = { voiceSettingsRoleId = -1L },
                )
            }
            IncomingCallOverlay(
                state = incomingCallState,
                onAnswer = {
                    rootScope.launch {
                        val roleId = container.incomingCallRepository.answerCurrentCall()
                        if (roleId != null) {
                            chatVm.selectRole(roleId)
                            autoStartVoiceCall = true
                            navigator.popToHome(HomeTab.Messages)
                            navigator.push(LumaDestination.Chat)
                        }
                    }
                },
                onReject = {
                    rootScope.launch { container.incomingCallRepository.rejectCurrentCall() }
                },
            )
        }
    }
}

/** Android 15/16 现代 Edge-to-Edge 系统栏外观同步（无已废弃 statusBarColor/navigationBarColor 调用）。 */
@Composable
private fun ApplySystemBars(dark: Boolean) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity ?: (context as? Activity)

    SideEffect {
        if (activity is ComponentActivity) {
            val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
            activity.enableEdgeToEdge(
                statusBarStyle = style,
                navigationBarStyle = style,
            )
        }
        if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            activity.window.isNavigationBarContrastEnforced = false
        }
    }
}
