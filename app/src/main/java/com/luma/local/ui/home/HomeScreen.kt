package com.luma.local.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.luma.local.ui.components.LumaAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import com.luma.local.ui.components.LumaModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.R
import com.luma.local.data.db.ConversationSummary
import com.luma.local.data.db.GroupConversationEntity
import com.luma.local.domain.ConversationListGrouping
import com.luma.local.domain.Role
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.ui.chat.ChatViewModel
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LiquidDockMotion
import com.luma.local.ui.components.LiquidGlassScene
import com.luma.local.ui.components.GlassPageContent
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaEmptyState
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.components.dockForegroundColor
import com.luma.local.ui.components.dockOnActivate
import com.luma.local.ui.components.dockTarget
import com.luma.local.ui.components.dockForegroundFeedback
import com.luma.local.ui.components.drawHeaderDivider
import com.luma.local.ui.components.rememberLazyScrolled
import com.luma.local.ui.components.liquidGlass
import com.luma.local.ui.components.LocalLiquidGlass
import com.luma.local.ui.components.rememberLiquidDockState
import com.luma.local.ui.moments.MomentsScreen
import com.luma.local.ui.moments.MomentsViewModel
import com.luma.local.ui.navigation.HomeTab
import com.luma.local.util.formatRelativeTime
import com.luma.local.util.tr
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaMotion
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace

/**
 * 顶层主容器（Google Material 3 Navigation Bar 架构 + Tier A 真液态玻璃折射）：
 *
 * - 底部悬浮 Liquid Glass Dock 严格仅服务 4 个平级顶层页（信息 / 角色 / 朋友圈 / 我的）；
 * - 切换 Tab 采用 160ms 平滑淡入淡出并保留各 Tab 滚动状态，重复点按当前 Tab 平滑回顶；
 * - 所有二级/详情页均通过 `LumaNavigator` 独立压栈全屏展示，隐藏底栏并支持 Android 预测性返回。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    vm: ChatViewModel,
    runtime: ModelRuntimeState,
    activeTab: HomeTab,
    tabReselectSeq: Int,
    onSelectTab: (HomeTab) -> Unit,
    onOpenChat: () -> Unit,
    onOpenModelHub: () -> Unit,
    onOpenSettings: () -> Unit,
    onCloudApi: () -> Unit,
    onOpenGroupChat: (Long?) -> Unit,
    groupConversations: List<GroupConversationEntity> = emptyList(),
    momentsVm: MomentsViewModel,
    onOpenGenerator: (Long?) -> Unit,
    onOpenMomentsBackup: () -> Unit,
    onOpenDivination: () -> Unit = {},
    rolesContent: @Composable (androidx.compose.foundation.ScrollState) -> Unit,
    myContent: @Composable (androidx.compose.foundation.ScrollState) -> Unit,
    onCreateRole: (Boolean) -> Unit = {},
    newChatRequest: Int = 0,
    onNewChatRequestConsumed: () -> Unit = {},
) {
    val summaries by vm.summaries.collectAsStateWithLifecycle()
    val roles by vm.roles.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val roleMap = remember(roles) { roles.associateBy { it.id } }
    val cloud = settings.cloud.enabled && settings.cloud.isConfigured
    val snackbar = remember { SnackbarHostState() }
    var actionTarget by remember { mutableStateOf<ConversationSummary?>(null) }
    var pendingDelete by remember { mutableStateOf<ConversationSummary?>(null) }
    var roleFilter by rememberSaveable { mutableStateOf(0L) }
    var query by rememberSaveable { mutableStateOf("") }
    var headerPixels by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val colors = Luma.colors
    val type = Luma.type

    // 保留 4 个顶层 Tab 的独立滚动状态（Google Navigation 多 Tab 状态保持规范）。
    val messagesListState = rememberLazyListState()
    val rolesScrollState = rememberScrollState()
    val momentsListState = rememberLazyListState()
    val myScrollState = rememberScrollState()
    val scrolled by rememberLazyScrolled(messagesListState)

    LaunchedEffect(tabReselectSeq) {
        if (tabReselectSeq == 0) return@LaunchedEffect
        when (activeTab) {
            HomeTab.Messages -> if (messagesListState.firstVisibleItemIndex > 0 || messagesListState.firstVisibleItemScrollOffset > 0) {
                messagesListState.animateScrollToItem(0)
            }
            HomeTab.Roles -> if (rolesScrollState.value > 0) rolesScrollState.animateScrollTo(0)
            HomeTab.Moments -> if (momentsListState.firstVisibleItemIndex > 0 || momentsListState.firstVisibleItemScrollOffset > 0) {
                momentsListState.animateScrollToItem(0)
            }
            HomeTab.Me -> if (myScrollState.value > 0) myScrollState.animateScrollTo(0)
        }
    }

    val visible = remember(summaries, roleMap, roleFilter, query) {
        summaries.filter { item ->
            (roleFilter <= 0L || item.roleId == roleFilter) && (
                query.isBlank() ||
                    listOf(item.title, item.preview.orEmpty(), roleMap[item.roleId]?.name.orEmpty())
                        .any { it.contains(query, true) }
                )
        }
    }
    // 与 iOS ConversationListScreen 一致：置顶（会话 + 群聊）优先，未置顶群聊单独分组，
    // 其余普通会话沿用原有 updatedAt 排序。群聊筛选按成员是否包含所选角色。
    val visibleGroups = remember(groupConversations, roleMap, roleFilter, query) {
        ConversationListGrouping.filterGroups(
            groups = groupConversations,
            memberNames = roleMap.mapValues { it.value.name },
            roleFilter = roleFilter,
            query = query,
        )
    }
    val sections = remember(visible, visibleGroups) {
        ConversationListGrouping.sections(visible, visibleGroups)
    }
    val pinnedGroups = sections.pinnedGroups
    val regularGroups = sections.regularGroups
    val pinnedConversations = sections.pinnedConversations
    val regularConversations = sections.regularConversations
    val listEmpty = sections.isEmpty
    var showCreateMenu by remember { mutableStateOf(false) }
    var showNewChat by rememberSaveable { mutableStateOf(false) }
    var newChatRoleId by rememberSaveable { mutableStateOf(0L) }
    val openNewChat = {
        focus.clearFocus()
        newChatRoleId = roleFilter.takeIf { id -> roles.any { it.id == id } } ?: 0L
        showNewChat = true
    }
    LaunchedEffect(newChatRequest) { if (newChatRequest > 0) { showNewChat = true; onNewChatRequestConsumed() } }

    val dockState = rememberLiquidDockState()
    LaunchedEffect(activeTab) {
        dockState.selectedIndex = activeTab.dockIndex
        dockState.activeIndex = activeTab.dockIndex
    }
    LaunchedEffect(Unit) { vm.notices.collect { snackbar.showSnackbar(it) } }

    // 在首页「信息」激活搜索或角色筛选时，首次按返回先清空筛选，再交给系统退出。
    BackHandler(enabled = activeTab == HomeTab.Messages && (query.isNotEmpty() || roleFilter > 0L)) {
        focus.clearFocus()
        query = ""
        roleFilter = 0L
    }

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // iOS hides the tab bar while the search field owns the keyboard; keeping a floating
    // Dock above the IME would cover the conversation list and compete with typing.
    val imeVisible = WindowInsets.isImeVisible
    LiquidGlassScene {
        val headerInset = with(density) { headerPixels.toDp() }
        GlassPageContent(Modifier.fillMaxSize()) {
            Crossfade(
                targetState = activeTab,
                animationSpec = tween(durationMillis = LumaMotion.base, easing = LumaMotion.standard),
                label = "homeTab",
            ) { tab ->
                when (tab) {
                    HomeTab.Me -> myContent(myScrollState)
                    HomeTab.Roles -> rolesContent(rolesScrollState)
                    HomeTab.Moments -> Box(Modifier.fillMaxSize().testTag("moments-feed")) {
                        MomentsScreen(
                            vm = momentsVm,
                            onBack = { onSelectTab(HomeTab.Messages) },
                            embedded = true,
                            onOpenGenerator = onOpenGenerator,
                            onOpenBackup = onOpenMomentsBackup,
                            onOpenDivination = onOpenDivination,
                            listState = momentsListState,
                        )
                    }
                    HomeTab.Messages -> if (listEmpty) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = headerInset, bottom = LumaSpace.dockClearance + navBarBottom),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            LumaEmptyState(
                                icon = IosIcons.Chat,
                                title = if (query.isNotBlank()) {
                                    stringResource(R.string.search_no_results)
                                } else {
                                    stringResource(R.string.home_empty_title)
                                },
                                body = if (query.isNotBlank()) {
                                    stringResource(R.string.search_try_other)
                                } else {
                                    stringResource(R.string.home_empty_subtitle)
                                },
                                actionLabel = if (!cloud && runtime !is ModelRuntimeState.Ready && query.isBlank()) {
                                    stringResource(R.string.add_model)
                                } else {
                                    null
                                },
                                onAction = onOpenModelHub,
                            )
                        }
                    } else {
                        val pinnedCount = pinnedGroups.size + pinnedConversations.size
                        Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize().widthIn(max = 720.dp),
                                state = messagesListState,
                                contentPadding = PaddingValues(
                                    top = headerInset + LumaSpace.xs,
                                    bottom = LumaSpace.dockClearance + navBarBottom,
                                ),
                            ) {
                                if (pinnedCount > 0) {
                                    item(key = "section-pinned") {
                                        ConversationSectionHeader(tr("置顶会话", "Pinned chats"))
                                    }
                                    itemsIndexed(pinnedGroups, key = { _, it -> "group-${it.id}" }) { idx, group ->
                                        val isLast = idx == pinnedCount - 1
                                        GroupConversationRow(
                                            group = group,
                                            memberNames = group.memberIds.split(',')
                                                .mapNotNull { it.trim().toLongOrNull() }
                                                .mapNotNull { roleMap[it]?.name }
                                                .joinToString("、"),
                                            isFirst = idx == 0,
                                            isLast = isLast,
                                            onClick = { onOpenGroupChat(group.id) },
                                        )
                                    }
                                    itemsIndexed(pinnedConversations, key = { _, it -> "conversation-${it.id}" }) { idx, item ->
                                        val pos = pinnedGroups.size + idx
                                        ConversationRow(
                                            summary = item,
                                            role = roleMap[item.roleId],
                                            isFirst = pos == 0,
                                            isLast = pos == pinnedCount - 1,
                                            onClick = { vm.selectConversation(item.id); onOpenChat() },
                                            onLongClick = { actionTarget = item },
                                        )
                                    }
                                    item(key = "section-pinned-spacer") { Spacer(Modifier.height(LumaSpace.m)) }
                                }
                                if (regularGroups.isNotEmpty()) {
                                    item(key = "section-groups") {
                                        ConversationSectionHeader(tr("多角色群聊", "Group chats"))
                                    }
                                    itemsIndexed(regularGroups, key = { _, it -> "group-${it.id}" }) { idx, group ->
                                        GroupConversationRow(
                                            group = group,
                                            memberNames = group.memberIds.split(',')
                                                .mapNotNull { it.trim().toLongOrNull() }
                                                .mapNotNull { roleMap[it]?.name }
                                                .joinToString("、"),
                                            isFirst = idx == 0,
                                            isLast = idx == regularGroups.lastIndex,
                                            onClick = { onOpenGroupChat(group.id) },
                                        )
                                    }
                                    if (regularConversations.isNotEmpty()) {
                                        item(key = "section-groups-spacer") { Spacer(Modifier.height(LumaSpace.m)) }
                                    }
                                }
                                if (regularConversations.isNotEmpty() && (pinnedCount > 0 || regularGroups.isNotEmpty())) {
                                    item(key = "section-regular") {
                                        ConversationSectionHeader(tr("全部对话", "All chats"))
                                    }
                                }
                                itemsIndexed(regularConversations, key = { _, it -> "conversation-${it.id}" }) { idx, item ->
                                    ConversationRow(
                                        summary = item,
                                        role = roleMap[item.roleId],
                                        isFirst = idx == 0,
                                        isLast = idx == regularConversations.lastIndex,
                                        onClick = { vm.selectConversation(item.id); onOpenChat() },
                                        onLongClick = { actionTarget = item },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (activeTab == HomeTab.Messages) {
            HomeHeader(
                scrolled = scrolled,
                roleFilter = roleFilter,
                onRoleFilter = { roleFilter = it },
                roles = roles,
                settings = settings,
                runtime = runtime,
                query = query,
                onQuery = { query = it },
                onOpenRoles = { onSelectTab(HomeTab.Roles) },
                onOpenSettings = onOpenSettings,
                onOpenDivination = onOpenDivination,
                onNewChat = { showCreateMenu = true },
                onNewGroup = { onOpenGroupChat(null) },
                onStatusClick = { if (settings.cloud.enabled) onCloudApi() else onOpenModelHub() },
                onSize = { headerPixels = it },
            )
        }
        AnimatedVisibility(
            visible = !imeVisible,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = LumaSpace.pageH, vertical = 6.dp),
            enter = fadeIn(tween(LumaMotion.base, easing = LumaMotion.decelerate)),
            exit = fadeOut(tween(LumaMotion.fast, easing = LumaMotion.accelerate)),
            label = "homeDockIme",
        ) {
            LiquidDockMotion(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .height(62.dp)
                    .testTag("home-dock"),
                state = dockState,
                onSelectIndex = { idx ->
                    focus.clearFocus()
                    showNewChat = false
                    onSelectTab(HomeTab.fromIndex(idx))
                },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .selectableGroup()
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DockAction(
                        index = HomeTab.Messages.dockIndex,
                        selected = activeTab == HomeTab.Messages,
                        icon = IosIcons.Chat,
                        label = stringResource(R.string.home_title),
                        onClick = { focus.clearFocus(); showNewChat = false; onSelectTab(HomeTab.Messages) },
                        modifier = Modifier.weight(1f).testTag("dock-conversations"),
                    )
                    DockAction(
                        index = HomeTab.Roles.dockIndex,
                        selected = activeTab == HomeTab.Roles,
                        icon = IosIcons.Person,
                        label = stringResource(R.string.nav_roles),
                        onClick = { focus.clearFocus(); onSelectTab(HomeTab.Roles) },
                        modifier = Modifier.weight(1f).testTag("dock-roles"),
                    )
                    // 竞赛版隐藏朋友圈入口；MomentsScreen 与路由保留（Edition.momentsEnabled）。
                    if (HomeTab.Moments.visible) {
                        DockAction(
                            index = HomeTab.Moments.dockIndex,
                            selected = activeTab == HomeTab.Moments,
                            icon = IosIcons.Photo,
                            label = stringResource(R.string.dock_moments),
                            onClick = { focus.clearFocus(); onSelectTab(HomeTab.Moments) },
                            modifier = Modifier.weight(1f).testTag("dock-moments"),
                        )
                    }
                    DockAction(
                        index = HomeTab.Me.dockIndex,
                        selected = activeTab == HomeTab.Me,
                        icon = IosIcons.PersonCircle,
                        label = stringResource(R.string.dock_me),
                        onClick = { focus.clearFocus(); onSelectTab(HomeTab.Me) },
                        modifier = Modifier.weight(1f).testTag("dock-me"),
                    )
                }
            }
        }
        SnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 104.dp, start = LumaSpace.xl, end = LumaSpace.xl),
        )
    }
    if (showCreateMenu) {
        LumaAlertDialog(onDismissRequest={showCreateMenu=false},title={Text(stringResource(R.string.create_menu_title))},
            text={Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                com.luma.local.ui.components.LumaButton(stringResource(R.string.action_new_role),{showCreateMenu=false;onCreateRole(false)},modifier=Modifier.fillMaxWidth(),style=com.luma.local.ui.components.LumaButtonStyle.Secondary)
                com.luma.local.ui.components.LumaButton(stringResource(R.string.action_new_chat),{showCreateMenu=false;openNewChat()},modifier=Modifier.fillMaxWidth(),style=com.luma.local.ui.components.LumaButtonStyle.Secondary)
            }},confirmButton={},dismissButton={TextButton(onClick={showCreateMenu=false}){Text(stringResource(R.string.cancel))}})
    }
    if (showNewChat) {
        NewChatSheet(
            roles = roles,
            onCreateRole = {showNewChat=false;onCreateRole(true)},
            selectedRoleId = newChatRoleId,
            onRoleSelect = { newChatRoleId = it },
            onDismiss = { showNewChat = false },
            onConfirm = {
                showNewChat = false
                vm.newChat(newChatRoleId)
                onOpenChat()
            },
        )
    }
    actionTarget?.let { target ->
        val displayTitle = if (target.title == "新对话") tr("新对话", "New chat") else target.title
        LumaAlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text(displayTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    com.luma.local.ui.components.LumaButton(
                        text = if (target.isPinned) tr("取消置顶", "Unpin conversation") else tr("置顶会话", "Pin conversation"),
                        onClick = {
                            vm.toggleConversationPinned(target.id, target.isPinned)
                            actionTarget = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        style = com.luma.local.ui.components.LumaButtonStyle.Secondary,
                    )
                    com.luma.local.ui.components.LumaButton(
                        text = if (target.isUnread) tr("标为已读", "Mark as read") else tr("标为未读", "Mark as unread"),
                        onClick = {
                            vm.toggleConversationUnread(target.id, target.isUnread)
                            actionTarget = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        style = com.luma.local.ui.components.LumaButtonStyle.Secondary,
                    )
                    com.luma.local.ui.components.LumaButton(
                        text = stringResource(R.string.delete),
                        onClick = {
                            actionTarget = null
                            pendingDelete = target
                        },
                        modifier = Modifier.fillMaxWidth(),
                        style = com.luma.local.ui.components.LumaButtonStyle.Danger,
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { actionTarget = null }) {
                    Text(stringResource(R.string.cancel), color = colors.textSecondary)
                }
            },
        )
    }
    pendingDelete?.let { target ->
        val displayTitle = if (target.title == "新对话") tr("新对话", "New chat") else target.title
        LumaAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.delete_convo_title)) },
            text = { Text(stringResource(R.string.delete_convo_body, displayTitle)) },
            confirmButton = {
                TextButton(onClick = { vm.deleteConversation(target.id); pendingDelete = null }) {
                    Text(stringResource(R.string.delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.cancel), color = colors.textSecondary)
                }
            },
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewChatSheet(
    roles: List<Role>,
    onCreateRole: () -> Unit,
    selectedRoleId: Long,
    onRoleSelect: (Long) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    LumaModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("home-new-chat-sheet"),
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(LumaSpace.pageH),
            verticalArrangement = Arrangement.spacedBy(LumaSpace.m),
        ) {
            Text(stringResource(R.string.action_new_chat), style = Luma.type.sectionTitle, color = Luma.colors.textPrimary)
            Text(stringResource(R.string.nav_roles), style = Luma.type.caption, color = Luma.colors.textSecondary)
            com.luma.local.ui.components.LumaButton(stringResource(R.string.action_new_role),onCreateRole,modifier=Modifier.fillMaxWidth(),style=com.luma.local.ui.components.LumaButtonStyle.Secondary)
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 320.dp).testTag("home-new-chat-roles"),
                verticalArrangement = Arrangement.spacedBy(LumaSpace.s),
            ) {
                item {
                    LumaChip(
                        text = com.luma.local.domain.Edition.assistantName,
                        selected = selectedRoleId == 0L,
                        onClick = { onRoleSelect(0L) },
                    )
                }
                items(roles, key = { it.id }) { role ->
                    LumaChip(
                        text = role.name, selected = selectedRoleId == role.id, onClick = { onRoleSelect(role.id) },
                        modifier = Modifier.testTag("home-new-chat-role-${role.id}"),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("home-new-chat-cancel")) {
                    Text(stringResource(R.string.cancel), color = Luma.colors.textSecondary)
                }
                val canConfirm = selectedRoleId == 0L || roles.any { it.id == selectedRoleId }
                TextButton(
                    onClick = onConfirm,
                    enabled = canConfirm,
                    modifier = Modifier.testTag("home-new-chat-confirm"),
                ) {
                    Text(
                        stringResource(R.string.action_new_chat),
                        color = if (canConfirm) Luma.colors.accent else Luma.colors.textTertiary,
                    )
                }
            }
        }
    }
}

/** 首页自绘头部：不走 LumaPageScaffold，但共用令牌与遮罩规则（§3.3 / §7.4）。 */
@Composable
private fun HomeHeader(
    scrolled: Boolean,
    roleFilter: Long,
    onRoleFilter: (Long) -> Unit,
    roles: List<Role>,
    settings: com.luma.local.domain.LumaSettings,
    runtime: ModelRuntimeState,
    query: String,
    onQuery: (String) -> Unit,
    onOpenRoles: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDivination: () -> Unit,
    onNewChat: () -> Unit,
    onNewGroup: () -> Unit,
    onStatusClick: () -> Unit,
    onSize: (Int) -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val colors = Luma.colors
    val type = Luma.type
    val focus = LocalFocusManager.current
    // Large-title collapse: 26sp at rest, 19sp once the list moves. The height stays fixed so
    // the list's top inset never jumps; only the glyphs settle.
    val titleSize by animateFloatAsState(
        targetValue = if (scrolled) 19f else 26f,
        animationSpec = tween(LumaMotion.base, easing = LumaMotion.standard),
        label = "homeTitleSize",
    )
    var searchFocused by remember { mutableStateOf(false) }
    val searchBorder by animateColorAsState(
        targetValue = if (searchFocused) colors.accent.copy(alpha = 0.65f) else colors.cardStroke,
        animationSpec = tween(LumaMotion.base, easing = LumaMotion.standard),
        label = "homeSearchBorder",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind { drawHeaderDivider(colors, if (scrolled) 1f else 0f) }
            .onSizeChanged { onSize(it.height) }
            .statusBarsPadding()
            .then(if (scrolled && glass != null) Modifier.liquidGlass(
                shape = androidx.compose.ui.graphics.RectangleShape,
                source = glass.content, tintOpacity = if (glass.dark) 0.94f else 0.91f,
                interactive = false,
            ) else Modifier)
            .padding(horizontal = LumaSpace.pageH)
            .padding(top = LumaSpace.xs),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = LumaSpace.headerH),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (settings.showHomeDivination && com.luma.local.domain.Edition.divinationEnabled) {
                LumaHeaderAction(
                    icon = IosIcons.Sparkle,
                    contentDescription = stringResource(R.string.divination),
                    modifier = Modifier.testTag("home-divination-glass"),
                    onClick = onOpenDivination,
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(
                stringResource(R.string.home_title),
                style = type.pageTitle.copy(
                    fontSize = titleSize.sp,
                    lineHeight = (titleSize * 1.18f).sp,
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (com.luma.local.domain.Edition.groupChatEnabled &&
                    roles.size >= com.luma.local.domain.GroupChatPolicy.MIN_MEMBERS
                ) {
                    LumaHeaderAction(IosIcons.People, tr("新建群聊", "New group chat"), onClick = onNewGroup)
                }
                LumaHeaderAction(
                    IosIcons.Compose,
                    stringResource(R.string.action_new_chat),
                    modifier = Modifier.testTag("home-compose-glass"),
                    onClick = onNewChat,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 44.dp)
                .testTag("home-search-glass")
                .clip(LumaRadius.chip)
                .background(colors.readingSurface.copy(alpha = if (colors.isDark) 0.58f else 0.78f))
                .border(0.8.dp, searchBorder, LumaRadius.chip)
                .padding(start = LumaSpace.l, end = if (query.isNotEmpty()) LumaSpace.xs else LumaSpace.l, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = IosIcons.Search,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LumaSpace.s))
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { searchFocused = it.isFocused },
                textStyle = type.body.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.search_hint),
                                style = type.body,
                                color = colors.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                val clearInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(LumaSpace.touch)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = clearInteraction,
                            indication = ripple(bounded = true, color = colors.accent),
                            role = SemanticsRole.Button,
                            onClick = { onQuery("") },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = IosIcons.Close,
                        contentDescription = stringResource(R.string.clear),
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val statusInteraction = remember { MutableInteractionSource() }
        Row(
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 40.dp)
                .clip(LumaRadius.row)
                .background(colors.readingSurface.copy(alpha = if (colors.isDark) 0.44f else 0.58f))
                .clickable(
                    interactionSource = statusInteraction,
                    indication = ripple(color = colors.accent),
                    role = SemanticsRole.Button,
                    onClick = onStatusClick,
                )
                .padding(horizontal = LumaSpace.m, vertical = LumaSpace.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val dotColor = when {
                settings.cloud.enabled && settings.cloud.isTestService -> colors.warning
                settings.cloud.enabled -> colors.accent
                runtime is ModelRuntimeState.Ready -> colors.success
                else -> colors.textSecondary
            }
            // iOS 信息页该行是 sparkle + 文字（Apple Intelligence），造型上统一用 sparkle。
            Icon(
                imageVector = IosIcons.Sparkle,
                contentDescription = null,
                tint = dotColor,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (settings.cloud.enabled) {
                    settings.cloud.statusLabel
                } else {
                    when (runtime) {
                        is ModelRuntimeState.Ready -> stringResource(R.string.status_local, runtime.modelName)
                        is ModelRuntimeState.Loading -> stringResource(R.string.status_loading, runtime.modelName)
                        is ModelRuntimeState.Error -> stringResource(R.string.status_model_error)
                        else -> stringResource(R.string.status_add_model)
                    }
                },
                style = type.overline,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = IosIcons.Chevron,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(12.dp),
            )
        }
        if (roles.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                LumaChip(
                    text = stringResource(R.string.filter_all),
                    selected = roleFilter <= 0L,
                    onClick = { onRoleFilter(0L) },
                )
                roles.forEach { role ->
                    LumaChip(
                        text = role.name,
                        selected = roleFilter == role.id,
                        onClick = { onRoleFilter(role.id) },
                    )
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
        }
    }
}

private fun conversationCardShape(isFirst: Boolean, isLast: Boolean) = RoundedCornerShape(
    topStart = if (isFirst) LumaRadius.md else 0.dp,
    topEnd = if (isFirst) LumaRadius.md else 0.dp,
    bottomStart = if (isLast) LumaRadius.md else 0.dp,
    bottomEnd = if (isLast) LumaRadius.md else 0.dp,
)

@Composable
private fun ConversationSectionHeader(title: String) {
    val colors = Luma.colors
    val type = Luma.type
    Text(
        text = title,
        style = type.overline,
        color = colors.textSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { heading() }
            .padding(start = LumaSpace.pageH + 4.dp, end = LumaSpace.pageH, top = 6.dp, bottom = 6.dp),
    )
}

@Composable
private fun GroupConversationRow(
    group: GroupConversationEntity,
    memberNames: String,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
) {
    val colors = Luma.colors
    val type = Luma.type
    val shape = conversationCardShape(isFirst, isLast)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = LumaSpace.pageH)
            .clip(shape)
            .background(colors.readingSurface.copy(alpha = if (colors.isDark) 0.73f else 0.80f)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .testTag("group-conversation-${group.id}")
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoleAvatar(
                avatarUri = "",
                name = group.title,
                size = 46.dp,
                iosStyle = true,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = group.title,
                        style = type.cardTitle,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (group.isPinned) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = IosIcons.Pin,
                            contentDescription = tr("已置顶", "Pinned"),
                            tint = colors.accent,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                    Spacer(Modifier.width(LumaSpace.s))
                    Text(
                        text = formatRelativeTime(group.updatedAt),
                        style = type.overline,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = memberNames.ifBlank { tr("多角色群聊", "Group chat") },
                    style = type.rowLabel,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!isLast) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 72.dp)
                    .height(0.5.dp)
                    .background(colors.divider),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    summary: ConversationSummary,
    role: Role?,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = Luma.colors
    val type = Luma.type
    val haptics = LocalHapticFeedback.current
    val shape = conversationCardShape(isFirst, isLast)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = LumaSpace.pageH)
            .clip(shape)
            .background(colors.readingSurface.copy(alpha = if (colors.isDark) 0.73f else 0.80f)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongClick()
                    },
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val roleDeleted = summary.roleId > 0L && role == null
            val displayTitle = when {
                roleDeleted -> tr("角色已删除", "Character deleted")
                summary.title == "新对话" || summary.title == "New chat" -> stringResource(R.string.action_new_chat)
                else -> summary.title
            }
            RoleAvatar(
                avatarUri = role?.avatarUri.orEmpty(),
                name = role?.name ?: displayTitle,
                size = 46.dp,
                iosStyle = true,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (summary.isUnread) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(colors.accent))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = displayTitle,
                        style = type.cardTitle,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (summary.isPinned) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = IosIcons.Pin,
                            contentDescription = tr("已置顶", "Pinned"),
                            tint = colors.accent,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                    Spacer(Modifier.width(LumaSpace.s))
                    Text(
                        text = formatRelativeTime(summary.updatedAt),
                        style = type.overline,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = summary.preview?.replace('\n', ' ')?.trim().orEmpty()
                        .ifBlank { stringResource(R.string.convo_start_hint) },
                    style = type.rowLabel,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!isLast) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 72.dp)
                    .height(0.5.dp)
                    .background(colors.divider),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DockAction(
    index: Int,
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val foreground by animateColorAsState(
        targetValue = dockForegroundColor(index),
        animationSpec = tween(LumaMotion.base, easing = LumaMotion.standard),
        label = "dockTint$index",
    )
    // Do NOT apply extra scale/ripple on the dockTarget node itself: LiquidDockMotion owns the
    // refractive glass lens geometry (`dockTarget`) and foreground feedback (`dockForegroundFeedback`).
    // Scaling the target shifted measured bounds and caused the selected lens to clip the dock border.
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .height(50.dp)
            .dockTarget(index)
            .clip(LumaRadius.chip)
            .semantics {
                this.selected = selected
                this.role = SemanticsRole.Tab
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = dockOnActivate(index, onClick),
                onLongClick = onLongClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = foreground,
            modifier = Modifier.size(21.dp).dockForegroundFeedback(index),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = Luma.type.overline,
            color = foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.dockForegroundFeedback(index),
        )
    }
}
