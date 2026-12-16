package com.luma.local.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luma.local.data.db.GroupConversationEntity
import com.luma.local.data.db.GroupMessageEntity
import com.luma.local.domain.GroupChatPolicy
import com.luma.local.domain.GroupReplyMode
import com.luma.local.ui.components.GlassPageContent
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LiquidGlassScene
import com.luma.local.ui.components.LumaAlertDialog
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaDropdownMenu
import com.luma.local.ui.components.LumaEmptyState
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LumaListGroup
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.components.LocalLiquidGlass
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.components.chatBubbleSurface
import com.luma.local.ui.components.drawHeaderDivider
import com.luma.local.ui.components.liquidGlass
import com.luma.local.ui.components.readingSurface
import com.luma.local.ui.components.rememberLazyScrolled
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.tr

/**
 * 多角色 AI 群聊入口：群列表 + 创建对话框 + 群聊会话。对齐 iOS GroupChatScreen（IOS-QA-28）。
 */
@Composable
fun GroupChatScreen(vm: GroupChatViewModel, onBack: () -> Unit) {
    val activeId by vm.activeId.collectAsState()
    BackHandler(enabled = activeId > 0L) { vm.close() }

    if (activeId > 0L) {
        GroupConversationView(vm, activeId)
    } else {
        GroupListView(vm, onBack)
    }
}

@Composable
private fun GroupListView(vm: GroupChatViewModel, onBack: () -> Unit) {
    val conversations by vm.conversations.collectAsState()
    var showCreate by remember { mutableStateOf(false) }
    LumaPageScaffold(
        title = tr("多角色群聊", "Group Chats"),
        onBack = onBack,
        largeTitle = true,
        headerActions = {
            LumaHeaderAction(
                icon = IosIcons.Plus,
                contentDescription = tr("新建群聊", "New group"),
                onClick = { showCreate = true },
            )
        },
    ) {
        if (conversations.isEmpty()) {
            LumaEmptyState(
                icon = IosIcons.People,
                title = tr("还没有群聊", "No group chats yet"),
                body = tr(
                    "点右上角 + 建一个，让多个角色一起说话。",
                    "Tap + in the top right to let several characters talk together.",
                ),
                actionLabel = tr("新建群聊", "New group"),
                onAction = { showCreate = true },
            )
        } else {
            LumaListGroup(padding = PaddingValues(0.dp)) {
                conversations.forEachIndexed { index, conv ->
                    if (index > 0) {
                        LumaDivider(startInset = 72.dp)
                    }
                    GroupListRow(
                        conv = conv,
                        memberCount = GroupChatRepositoryMembers(conv).size,
                        onClick = { vm.open(conv.id) },
                        onTogglePin = { vm.togglePinned(conv.id, conv.isPinned) },
                        onDelete = { vm.delete(conv.id) {} },
                    )
                }
            }
        }
    }

    if (showCreate) {
        CreateGroupDialog(vm, onDismiss = { showCreate = false })
    }
}

@Composable
private fun GroupListRow(
    conv: GroupConversationEntity,
    memberCount: Int,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val colors = Luma.colors
    val type = Luma.type

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoleAvatar(
            avatarUri = "",
            name = conv.title,
            size = 46.dp,
            iosStyle = true,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = conv.title,
                    style = type.cardTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (conv.isPinned) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        IosIcons.Pin,
                        contentDescription = tr("已置顶", "Pinned"),
                        tint = colors.accent,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = tr(
                    "$memberCount 位角色 · ${GroupReplyMode.fromId(conv.replyMode).title}",
                    "$memberCount characters · ${GroupReplyMode.fromId(conv.replyMode).title}",
                ),
                style = type.overline,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            Box(
                modifier = Modifier
                    .size(LumaSpace.touch)
                    .clip(LumaRadius.circle)
                    .clickable(role = androidx.compose.ui.semantics.Role.Button) { menuOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    IosIcons.More,
                    contentDescription = tr("更多操作", "More actions"),
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            LumaDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (conv.isPinned) tr("取消置顶", "Unpin") else tr("置顶", "Pin"),
                            color = colors.textPrimary,
                        )
                    },
                    leadingIcon = {
                        Icon(IosIcons.Pin, null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                    },
                    onClick = { menuOpen = false; onTogglePin() },
                )
                DropdownMenuItem(
                    text = { Text(tr("删除群聊", "Delete group"), color = colors.danger) },
                    leadingIcon = {
                        Icon(IosIcons.Trash, null, tint = colors.danger, modifier = Modifier.size(18.dp))
                    },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}

@Composable
private fun CreateGroupDialog(vm: GroupChatViewModel, onDismiss: () -> Unit) {
    val roles by vm.roles.collectAsState()
    var title by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(GroupReplyMode.SEQUENTIAL) }
    val selected = remember { mutableStateListOf<Long>() }

    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("新建多角色群聊", "New Group Chat"), style = Luma.type.sectionTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                LumaTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = tr("群名（留空自动生成）", "Group name (auto if empty)"),
                    singleLine = true,
                )
                Text(tr("回复模式", "Reply mode"), style = Luma.type.overline, color = Luma.colors.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GroupReplyMode.entries.forEach { m ->
                        LumaChip(text = m.title, selected = mode == m, onClick = { mode = m })
                    }
                }
                Text(
                    tr(
                        "选择成员（${GroupChatPolicy.MIN_MEMBERS}-${GroupChatPolicy.MAX_MEMBERS} 位）",
                        "Select members (${GroupChatPolicy.MIN_MEMBERS}–${GroupChatPolicy.MAX_MEMBERS})",
                    ),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                )
                LazyColumn(
                    Modifier
                        .heightIn(max = 260.dp)
                        .clip(LumaRadius.row)
                        .background(Luma.colors.rowFill)
                        .border(0.75.dp, Luma.colors.cardStroke, LumaRadius.row),
                ) {
                    items(roles, key = { it.id }) { role ->
                        val checked = role.id in selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    if (checked) selected.remove(role.id)
                                    else if (selected.size < GroupChatPolicy.MAX_MEMBERS) selected.add(role.id)
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RoleAvatar(
                                avatarUri = role.avatarUri,
                                name = role.name,
                                size = 30.dp,
                                iosStyle = true,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                role.name.ifBlank { tr("未命名", "Unnamed") },
                                style = Luma.type.rowLabel,
                                color = Luma.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(if (checked) Luma.colors.accent else Luma.colors.controlTrack)
                                    .then(
                                        if (checked) Modifier
                                        else Modifier.border(1.2.dp, Luma.colors.cardStroke, CircleShape),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (checked) {
                                    Icon(
                                        IosIcons.Check,
                                        contentDescription = null,
                                        tint = Luma.colors.onAccent,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val canCreate = selected.size >= GroupChatPolicy.MIN_MEMBERS
            TextButton(
                onClick = { vm.create(title, selected.toList(), mode) { onDismiss() } },
                enabled = canCreate,
            ) {
                Text(
                    tr("创建", "Create"),
                    color = if (canCreate) Luma.colors.accent else Luma.colors.textTertiary,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel"), color = Luma.colors.textSecondary) }
        },
    )
}

@Composable
private fun GroupConversationView(vm: GroupChatViewModel, conversationId: Long) {
    val messages by vm.messages.collectAsState()
    val generating by vm.generating.collectAsState()
    val speaking by vm.speaking.collectAsState()
    val message by vm.message.collectAsState()
    val roles by vm.roles.collectAsState()
    val conversations by vm.conversations.collectAsState()
    val nameMap = roles.associateBy { it.id }
    val conv = conversations.firstOrNull { it.id == conversationId }
    var input by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scrolled by rememberLazyScrolled(listState)
    val density = LocalDensity.current
    var headerHeightPx by remember { mutableIntStateOf(0) }
    var footerHeightPx by remember { mutableIntStateOf(0) }
    val memberNames = remember(conv, nameMap) {
        conv?.let { c ->
            GroupChatRepositoryMembers(c).mapNotNull { nameMap[it]?.name?.takeIf(String::isNotBlank) }.joinToString("、")
        }.orEmpty()
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }
    LaunchedEffect(message) {
        if (message != null) { vm.clearMessage() }
    }

    LiquidGlassScene {
        val glass = LocalLiquidGlass.current
        val colors = Luma.colors
        val headerInset = with(density) { headerHeightPx.toDp() }
        val footerInset = with(density) { footerHeightPx.toDp() }

        // Only the scrolling message body sits inside GlassPageContent so floating glass header
        // and composer sample real messages without self-sampling recursion.
        GlassPageContent(Modifier.fillMaxSize()) {
            if (messages.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = headerInset, bottom = footerInset)
                        .padding(horizontal = LumaSpace.pageH),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LumaEmptyState(
                        icon = IosIcons.People,
                        title = conv?.title ?: tr("多角色群聊", "Group Chat"),
                        body = if (memberNames.isNotBlank()) {
                            tr(
                                "成员：$memberNames\n发一条消息开始对话，输入 @角色名 可指定发言。",
                                "Members: $memberNames\nSend a message to start, or use @name to target a character.",
                            )
                        } else {
                            tr(
                                "发一条消息开始对话，输入 @角色名 可指定某位角色发言。",
                                "Send a message to start, or use @name to target a character.",
                            )
                        },
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = headerInset + 10.dp,
                        bottom = footerInset + 12.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(messages, key = { it.id }) { msg ->
                        GroupMessageBubble(
                            msg,
                            nameMap[msg.personaId]?.name,
                            nameMap[msg.personaId]?.avatarUri.orEmpty(),
                        )
                    }
                }
            }
        }

        // Floating glass header (sibling outside GlassPageContent)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .onSizeChanged { headerHeightPx = it.height }
                .drawBehind { drawHeaderDivider(colors, if (scrolled) 1f else 0f) }
                .then(
                    if (scrolled && glass != null) {
                        Modifier.liquidGlass(
                            shape = RectangleShape,
                            source = glass.content,
                            tintOpacity = if (glass.dark) 0.92f else 0.90f,
                            interactive = false,
                        )
                    } else {
                        Modifier
                    },
                )
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            GroupHeaderIcon(
                icon = IosIcons.Back,
                description = tr("返回", "Back"),
                onClick = { vm.close() },
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    conv?.title ?: tr("群聊", "Group Chat"),
                    style = Luma.type.sectionTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (generating && speaking != null) tr("$speaking 正在发言…", "$speaking is speaking…")
                    else GroupReplyMode.fromId(conv?.replyMode).title,
                    style = Luma.type.overline,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            GroupHeaderIcon(
                icon = IosIcons.Search,
                description = tr("搜索群聊消息", "Search messages"),
                onClick = { showSearch = true },
            )
            Spacer(Modifier.width(8.dp))
            GroupHeaderIcon(
                icon = IosIcons.Sliders,
                description = tr("群聊信息", "Group info"),
                onClick = { showInfo = true },
            )
        }

        // Floating glass composer (sibling outside GlassPageContent)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .imePadding()
                .onSizeChanged { footerHeightPx = it.height },
        ) {
            if (generating) {
                Row(
                    Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = colors.accent,
                        trackColor = colors.cardStroke,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        tr("${speaking ?: "角色"} 正在思考…", "${speaking ?: "Character"} is thinking…"),
                        style = Luma.type.caption,
                        color = colors.textSecondary,
                    )
                }
            }

            GroupComposer(
                value = input,
                onValueChange = { input = it },
                enabled = !generating,
                onSend = { vm.send(input); input = "" },
            )
        }
    }

    if (showSearch) {
        GroupSearchDialog(
            onSearch = { vm.searchMessages(it) },
            nameMap = nameMap,
            onDismiss = { showSearch = false },
        )
    }
    if (showInfo && conv != null) {
        GroupInfoDialog(
            conv = conv,
            roles = roles,
            onSave = { title, memberIds, mode ->
                vm.updateGroup(conv.id, title, memberIds, mode) { showInfo = false }
            },
            onDismiss = { showInfo = false },
        )
    }
}

@Composable
private fun GroupHeaderIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    val glass = LocalLiquidGlass.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .then(
                if (glass != null) {
                    Modifier.liquidGlass(CircleShape, source = glass.content, elevated = true)
                } else {
                    Modifier.background(Luma.colors.rowFill)
                },
            )
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = glass?.foreground ?: Luma.colors.textPrimary,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun GroupMessageBubble(
    msg: GroupMessageEntity,
    personaName: String?,
    personaAvatarUri: String,
) {
    val isUser = msg.senderKind == GroupMessageEntity.SENDER_USER
    val bubbleShape = remember { RoundedCornerShape(LumaRadius.md) }
    val speaker = personaName?.takeIf { it.isNotBlank() }
        ?: msg.speakerName.takeIf { it.isNotBlank() }
        ?: tr("角色", "Character")

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!isUser) {
            RoleAvatar(
                avatarUri = personaAvatarUri,
                name = speaker,
                size = 32.dp,
                iosStyle = true,
            )
            Spacer(Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier.widthIn(max = 286.dp),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        ) {
            if (!isUser) {
                Text(
                    speaker,
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp, bottom = 3.dp),
                )
            }
            Box(
                modifier = Modifier
                    .then(
                        if (isUser) {
                            Modifier.chatBubbleSurface(bubbleShape)
                        } else {
                            Modifier.readingSurface(bubbleShape)
                        },
                    )
                    .padding(horizontal = 13.dp, vertical = 9.dp),
            ) {
                Text(
                    msg.text.ifEmpty { "…" },
                    style = Luma.type.body,
                    color = Luma.colors.textPrimary,
                )
            }
            if (msg.isError) {
                Text(
                    tr("生成失败", "Generation failed"),
                    style = Luma.type.overline,
                    color = Luma.colors.danger,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun GroupComposer(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    onSend: () -> Unit,
) {
    val glass = LocalLiquidGlass.current
    val canSend = value.isNotBlank() && enabled
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(
            Modifier
                .weight(1f)
                .then(
                    if (glass != null) {
                        Modifier.liquidGlass(LumaRadius.chip, source = glass.content, interactive = false)
                    } else {
                        Modifier.readingSurface(LumaRadius.chip)
                    },
                )
                .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp, max = 120.dp)
                    .padding(vertical = 11.dp),
                textStyle = Luma.type.body.copy(
                    color = glass?.foreground ?: Luma.colors.textPrimary,
                    lineHeight = 21.sp,
                ),
                cursorBrush = SolidColor(Luma.colors.accent),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                tr("发消息，@角色名 可指定发言", "Message (@name to target a character)"),
                                style = Luma.type.body,
                                color = Luma.colors.textTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            Box(
                modifier = Modifier
                    .size(LumaSpace.touch)
                    .clip(CircleShape)
                    .clickable(enabled = canSend, role = androidx.compose.ui.semantics.Role.Button, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (canSend) Luma.colors.accent else Luma.colors.controlTrack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        IosIcons.ArrowUp,
                        contentDescription = tr("发送", "Send"),
                        tint = if (canSend) Luma.colors.onAccent else Luma.colors.textTertiary,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

/** 从会话实体里解析成员 id（UI 侧轻量读取）。 */
private fun GroupChatRepositoryMembers(conv: GroupConversationEntity): List<Long> =
    conv.memberIds.split(',').mapNotNull { it.trim().toLongOrNull() }

/** 群聊信息：群名、回复模式、成员管理（对齐 iOS 群聊信息 + 成员管理）。 */
@Composable
private fun GroupInfoDialog(
    conv: GroupConversationEntity,
    roles: List<com.luma.local.domain.Role>,
    onSave: (String, List<Long>, GroupReplyMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf(conv.title) }
    var mode by remember { mutableStateOf(GroupReplyMode.fromId(conv.replyMode)) }
    val selected = remember {
        mutableStateListOf<Long>().apply { addAll(GroupChatRepositoryMembers(conv)) }
    }
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("群聊信息", "Group info"), style = Luma.type.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(LumaSpace.s),
            ) {
                LumaTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = tr("群聊名称", "Group name"),
                    singleLine = true,
                )
                Text(tr("回复模式", "Reply mode"), style = Luma.type.overline, color = Luma.colors.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GroupReplyMode.entries.forEach { option ->
                        LumaChip(text = option.title, selected = mode == option, onClick = { mode = option })
                    }
                }
                Text(
                    tr(
                        "成员（${selected.size} 位，${GroupChatPolicy.MIN_MEMBERS}-${GroupChatPolicy.MAX_MEMBERS} 位）",
                        "Members (${selected.size}, ${GroupChatPolicy.MIN_MEMBERS}–${GroupChatPolicy.MAX_MEMBERS})",
                    ),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                )
                LazyColumn(
                    Modifier
                        .heightIn(max = 240.dp)
                        .clip(LumaRadius.row)
                        .background(Luma.colors.rowFill)
                        .border(0.75.dp, Luma.colors.cardStroke, LumaRadius.row),
                ) {
                    items(roles, key = { it.id }) { role ->
                        val checked = selected.contains(role.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    if (checked) selected.remove(role.id)
                                    else if (selected.size < GroupChatPolicy.MAX_MEMBERS) selected.add(role.id)
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RoleAvatar(
                                avatarUri = role.avatarUri,
                                name = role.name,
                                size = 30.dp,
                                iosStyle = true,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                role.name.ifBlank { tr("未命名", "Unnamed") },
                                style = Luma.type.rowLabel,
                                color = Luma.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(if (checked) Luma.colors.accent else Luma.colors.controlTrack)
                                    .then(
                                        if (checked) Modifier
                                        else Modifier.border(1.2.dp, Luma.colors.cardStroke, CircleShape),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (checked) {
                                    Icon(
                                        IosIcons.Check,
                                        contentDescription = null,
                                        tint = Luma.colors.onAccent,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val canSave = selected.size >= GroupChatPolicy.MIN_MEMBERS
            TextButton(
                onClick = { onSave(title, selected.toList(), mode) },
                enabled = canSave,
            ) {
                Text(
                    tr("保存", "Save"),
                    color = if (canSave) Luma.colors.accent else Luma.colors.textTertiary,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel"), color = Luma.colors.textSecondary) }
        },
    )
}

/** 群聊消息搜索：输入关键字过滤当前群聊的历史消息。 */
@Composable
private fun GroupSearchDialog(
    onSearch: (String) -> List<GroupMessageEntity>,
    nameMap: Map<Long, com.luma.local.domain.Role>,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val results = onSearch(query)
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("搜索群聊消息", "Search messages"), style = Luma.type.sectionTitle) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(LumaSpace.s),
            ) {
                LumaTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = tr("输入文字查找群聊中的历史消息", "Type to search history"),
                    singleLine = true,
                )
                if (query.isNotBlank()) {
                    Text(
                        tr("${results.size} 条结果", "${results.size} results"),
                        style = Luma.type.overline,
                        color = Luma.colors.textSecondary,
                    )
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(results, key = { it.id }) { msg ->
                            val speaker = if (msg.senderKind == GroupMessageEntity.SENDER_USER) {
                                tr("我", "Me")
                            } else {
                                nameMap[msg.personaId]?.name ?: msg.speakerName
                            }
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                            ) {
                                Text(speaker, style = Luma.type.overline, color = Luma.colors.accent)
                                Spacer(Modifier.height(2.dp))
                                Text(msg.text, style = Luma.type.caption, color = Luma.colors.textPrimary)
                            }
                        }
                    }
                } else {
                    Text(
                        tr("输入文字查找群聊中的历史消息。", "Type to search the group history."),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(tr("关闭", "Close"), color = Luma.colors.accent) }
        },
    )
}
