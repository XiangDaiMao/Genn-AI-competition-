package com.luma.local.ui.home

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.R
import com.luma.local.data.db.UserIdentityEntity
import com.luma.local.domain.MembershipLevel
import com.luma.local.ui.chat.ChatViewModel
import com.luma.local.ui.membership.membershipLevelLabel
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaListGroup
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaMotion
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.tr
import kotlinx.coroutines.launch

/** 「我的」：顶层平级页（按 Google Material 3 分组信息架构：身份与会员、AI 伙伴、模型与创作、迁移与设置）。 */
@Composable
fun MyScreen(
    vm: ChatViewModel,
    onSettings: () -> Unit,
    onRoles: () -> Unit,
    onChat: () -> Unit,
    onMembership: () -> Unit = onSettings,
    onIdentities: (() -> Unit)? = null,
    onWorlds: () -> Unit = {},
    onImportWorld: () -> Unit = {},
    onChatMigration: () -> Unit = {},
    onMemory: () -> Unit = {},
    onModels: () -> Unit = {},
    onIncomingCalls: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val identity by vm.activeIdentity.collectAsStateWithLifecycle()
    val identities by vm.allIdentities.collectAsStateWithLifecycle()
    val busy by vm.identityBusy.collectAsStateWithLifecycle()
    val roles by vm.roles.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableIntStateOf(0) }
    var editId by rememberSaveable { mutableStateOf<Long?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var bio by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf<Uri?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { picked = it }
    val colors = Luma.colors
    val type = Luma.type
    val edit: (UserIdentityEntity?) -> Unit = { item ->
        editId = item?.id
        name = item?.name.orEmpty()
        bio = item?.bio.orEmpty()
        picked = null
        error = null
        page = 2
    }
    val goBack: () -> Unit = { page = if (page == 2) 1 else 0 }
    BackHandler(enabled = onIdentities == null && page != 0 && !saving, onBack = goBack)

    LumaPageScaffold(
        title = when (page) {
            1 -> stringResource(R.string.my_identities)
            2 -> if (editId == null) stringResource(R.string.my_new_identity) else stringResource(R.string.my_edit_identity)
            else -> stringResource(R.string.dock_me)
        },
        onBack = if (onIdentities == null && page != 0) goBack else null,
        modifier = Modifier.testTag("my-page"),
        embedded = true,
        scrollState = scrollState,
    ) {
        AnimatedContent(
            targetState = if (onIdentities != null) 0 else page,
            transitionSpec = {
                val forward = targetState > initialState
                val slide = if (forward) 12 else -12
                val enter = fadeIn(tween(LumaMotion.base, easing = LumaMotion.standard)) +
                    slideInHorizontally(tween(LumaMotion.base, easing = LumaMotion.standard)) { slide }
                val exit = fadeOut(tween(LumaMotion.base, easing = LumaMotion.standard)) +
                    slideOutHorizontally(tween(LumaMotion.base, easing = LumaMotion.standard)) { -slide }
                enter togetherWith exit
            },
            label = "myPage",
        ) { current ->
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap)) {
                when (current) {
                    0 -> {
                        val displayIdentityName = if (identity.name == "我" || identity.name == "Me") {
                            stringResource(R.string.my_default_name)
                        } else {
                            identity.name
                        }
                        LumaListGroup {
                            LumaRow(
                                title = displayIdentityName,
                                subtitle = tr("切换身份", "Switch identity"),
                                leading = { RoleAvatar(identity.avatarUri, displayIdentityName, size = 56.dp) },
                                chevron = true,
                                onClick = { if (onIdentities != null) onIdentities() else page = 1 },
                                modifier = Modifier.testTag("my-identity"),
                            )
                            LumaDivider(startInset = 76.dp)
                            // 竞赛版隐藏会员中心入口（Edition.membershipEnabled），会员逻辑与数据保留。
                            if (com.luma.local.domain.Edition.membershipEnabled) {
                                LumaRow(
                                    title = stringResource(R.string.membership_title) + " · " +
                                        membershipLevelLabel(settings.membership.level),
                                    icon = IosIcons.Sparkle,
                                    chevron = true,
                                    onClick = onMembership,
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.my_ai_partners), style = type.caption,
                                    color = colors.textSecondary, modifier = Modifier.weight(1f))
                                TextButton(onClick = onRoles) {
                                    Text(stringResource(R.string.manage_roles), color = colors.accent)
                                }
                            }
                            LumaListGroup {
                                if (roles.isEmpty()) {
                                    Text(
                                        stringResource(R.string.my_no_roles),
                                        color = colors.textSecondary,
                                        style = type.caption,
                                        modifier = Modifier.padding(14.dp),
                                    )
                                } else {
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = 8.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        roles.forEach { role ->
                                            Column(
                                                Modifier.width(80.dp).clip(LumaRadius.row).clickable {
                                                    vm.selectRole(role.id)
                                                    onChat()
                                                }.padding(vertical = 4.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                RoleAvatar(role.avatarUri, role.name, size = 48.dp)
                                                Text(role.name, style = type.caption, color = colors.textPrimary,
                                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        LumaListGroup {
                            LumaRow(
                                title = stringResource(R.string.nav_settings),
                                icon = IosIcons.Sliders,
                                chevron = true,
                                onClick = onSettings,
                            )
                            // 竞赛版隐藏世界观入口；「记忆」属于长期记忆能力，两版均保留。
                            if (com.luma.local.domain.Edition.storyWorldsEnabled) {
                                LumaRow(
                                    title = stringResource(R.string.story_worlds),
                                    icon = IosIcons.Globe,
                                    chevron = true,
                                    onClick = onWorlds,
                                    modifier = Modifier.testTag("my-worlds"),
                                )
                                LumaDivider(startInset = 48.dp)
                                LumaRow(
                                    title = tr("导入世界观", "Import story world"),
                                    icon = IosIcons.QrCode,
                                    chevron = true,
                                    onClick = onImportWorld,
                                    modifier = Modifier.testTag("my-import-world"),
                                )
                            }
                            LumaDivider(startInset = 48.dp)
                            LumaRow(
                                title = tr("聊天记录迁移与备份", "Chat migration & backup"),
                                icon = IosIcons.Transfer,
                                chevron = true,
                                onClick = onChatMigration,
                                modifier = Modifier.testTag("my-chat-migration"),
                            )
                            LumaDivider(startInset = 48.dp)
                            LumaRow(
                                title = tr("记忆", "Memory"),
                                icon = IosIcons.Doc,
                                chevron = true,
                                onClick = onMemory,
                                modifier = Modifier.testTag("my-memory"),
                            )
                        }
                        LumaListGroup {
                            LumaRow(
                                title = stringResource(R.string.dock_models),
                                icon = IosIcons.Models,
                                chevron = true,
                                onClick = onModels,
                                modifier = Modifier.testTag("my-models"),
                            )
                            // 竞赛版隐藏 AI 主动来电入口（Edition.incomingCallsEnabled）。
                            if (com.luma.local.domain.Edition.incomingCallsEnabled) {
                                LumaDivider(startInset = 48.dp)
                                LumaRow(
                                    title = tr("AI 主动来电", "AI incoming calls"),
                                    icon = IosIcons.Phone,
                                    chevron = true,
                                    onClick = onIncomingCalls,
                                    modifier = Modifier.testTag("my-incoming-calls"),
                                )
                            }
                        }
                    }

                    1 -> {
                        Text(
                            text = stringResource(R.string.my_switch_note),
                            style = type.body,
                            color = colors.textSecondary,
                        )
                        IdentityNotice()
                        identities.forEach { item ->
                            val itemDisplayName = if (item.name == "我" || item.name == "Me") {
                                stringResource(R.string.my_default_name)
                            } else {
                                item.name
                            }
                            LumaCard(
                                padding = androidx.compose.foundation.layout.PaddingValues(LumaSpace.xs),
                                onClick = if (busy) null else ({ vm.switchIdentity(item.id) }),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = LumaSpace.xs, vertical = LumaSpace.xs),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RoleAvatar(item.avatarUri, itemDisplayName, size = 46.dp)
                                    Spacer(Modifier.width(LumaSpace.m))
                                    Column(Modifier.weight(1f)) {
                                        Text(text = itemDisplayName, style = type.cardTitle, color = colors.textPrimary)
                                        Spacer(Modifier.height(LumaSpace.xxs))
                                        Text(
                                            text = if (item.id == identity.id) {
                                                stringResource(R.string.my_current_identity)
                                            } else {
                                                stringResource(R.string.my_tap_to_switch)
                                            },
                                            style = type.overline,
                                            color = if (item.id == identity.id) colors.accent else colors.textSecondary,
                                        )
                                    }
                                    LumaButton(
                                        text = stringResource(R.string.edit),
                                        onClick = { edit(item) },
                                        style = LumaButtonStyle.Ghost,
                                        enabled = !busy,
                                    )
                                }
                            }
                        }
                        LumaButton(
                            text = stringResource(R.string.my_new_identity),
                            onClick = { edit(null) },
                            style = LumaButtonStyle.Secondary,
                            enabled = !busy,
                            leadingIcon = IosIcons.Plus,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (busy) {
                            Text(text = stringResource(R.string.my_switching), style = type.caption, color = colors.textSecondary)
                        }
                    }

                    else -> {
                        val old = identities.firstOrNull { it.id == editId }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                RoleAvatar(
                                    avatarUri = picked?.toString() ?: old?.avatarUri.orEmpty(),
                                    name = name.ifBlank { stringResource(R.string.my_default_name) },
                                    size = 84.dp,
                                    modifier = Modifier.padding(LumaSpace.m),
                                )
                                LumaButton(
                                    text = stringResource(R.string.my_pick_avatar),
                                    onClick = { picker.launch("image/*") },
                                    style = LumaButtonStyle.Ghost,
                                    enabled = !saving,
                                )
                            }
                        }
                        LumaTextField(
                            value = name,
                            onValueChange = { name = it.take(32) },
                            label = stringResource(R.string.my_nickname),
                            enabled = !saving,
                        )
                        LumaTextField(
                            value = bio,
                            onValueChange = { bio = it.take(500) },
                            label = stringResource(R.string.my_bio_label),
                            placeholder = stringResource(R.string.my_bio_placeholder),
                            singleLine = false,
                            minLines = 3,
                            maxLines = 6,
                            enabled = !saving,
                            supportingText = stringResource(R.string.my_bio_note),
                        )
                        error?.let {
                            Text(text = it, style = type.caption, color = colors.danger)
                        }
                        LumaButton(
                            text = if (saving) stringResource(R.string.my_saving) else stringResource(R.string.my_save_identity),
                            onClick = {
                                saving = true
                                scope.launch {
                                    runCatching { vm.saveIdentity(editId, name, bio, picked) }
                                        .onSuccess { page = 1 }
                                        .onFailure { error = it.message }
                                    saving = false
                                }
                            },
                            enabled = name.isNotBlank() && !saving,
                            loading = saving,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        IdentityNotice()
                    }
                }
            }
        }
    }
}

/** 独立全屏「对话身份管理」二级页（无底部 Dock 干扰，支持预测性侧滑返回）。 */
@Composable
fun IdentitiesScreen(
    vm: ChatViewModel,
    onBack: () -> Unit,
) {
    val identity by vm.activeIdentity.collectAsStateWithLifecycle()
    val identities by vm.allIdentities.collectAsStateWithLifecycle()
    val busy by vm.identityBusy.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    var editId by rememberSaveable { mutableStateOf<Long?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var bio by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf<Uri?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { picked = it }
    val colors = Luma.colors
    val type = Luma.type
    val openEditor: (UserIdentityEntity?) -> Unit = { item ->
        editId = item?.id
        name = item?.name.orEmpty()
        bio = item?.bio.orEmpty()
        picked = null
        error = null
        editing = true
    }
    val goBack: () -> Unit = {
        if (editing) {
            if (!saving) editing = false
        } else {
            onBack()
        }
    }
    // 仅编辑态拦截返回以退回列表；列表态交由 LumaRoot 的 PredictiveBackHandler 侧滑返回。
    BackHandler(enabled = editing && !saving) { editing = false }

    LumaPageScaffold(
        title = if (!editing) {
            stringResource(R.string.my_identities)
        } else if (editId == null) {
            stringResource(R.string.my_new_identity)
        } else {
            stringResource(R.string.my_edit_identity)
        },
        onBack = goBack,
        modifier = Modifier.testTag("identities-page"),
    ) {
        AnimatedContent(
            targetState = editing,
            transitionSpec = {
                val slide = if (targetState) 16 else -16
                (fadeIn(tween(LumaMotion.base, easing = LumaMotion.standard)) +
                    slideInHorizontally(tween(LumaMotion.base, easing = LumaMotion.standard)) { slide }) togetherWith
                    (fadeOut(tween(LumaMotion.base, easing = LumaMotion.standard)) +
                        slideOutHorizontally(tween(LumaMotion.base, easing = LumaMotion.standard)) { -slide })
            },
            label = "identitiesMode",
        ) { isEditing ->
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap)) {
                if (!isEditing) {
                    Text(
                        text = stringResource(R.string.my_switch_note),
                        style = type.body,
                        color = colors.textSecondary,
                    )
                    IdentityNotice()
                    identities.forEach { item ->
                        val itemDisplayName = if (item.name == "我" || item.name == "Me") {
                            stringResource(R.string.my_default_name)
                        } else {
                            item.name
                        }
                        LumaCard(
                            padding = androidx.compose.foundation.layout.PaddingValues(LumaSpace.xs),
                            onClick = if (busy) null else ({ vm.switchIdentity(item.id) }),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = LumaSpace.xs, vertical = LumaSpace.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RoleAvatar(item.avatarUri, itemDisplayName, size = 46.dp)
                                Spacer(Modifier.width(LumaSpace.m))
                                Column(Modifier.weight(1f)) {
                                    Text(text = itemDisplayName, style = type.cardTitle, color = colors.textPrimary)
                                    Spacer(Modifier.height(LumaSpace.xxs))
                                    Text(
                                        text = if (item.id == identity.id) {
                                            stringResource(R.string.my_current_identity)
                                        } else {
                                            stringResource(R.string.my_tap_to_switch)
                                        },
                                        style = type.overline,
                                        color = if (item.id == identity.id) colors.accent else colors.textSecondary,
                                    )
                                }
                                LumaButton(
                                    text = stringResource(R.string.edit),
                                    onClick = { openEditor(item) },
                                    style = LumaButtonStyle.Ghost,
                                    enabled = !busy,
                                )
                            }
                        }
                    }
                    LumaButton(
                        text = stringResource(R.string.my_new_identity),
                        onClick = { openEditor(null) },
                        style = LumaButtonStyle.Secondary,
                        enabled = !busy,
                        leadingIcon = IosIcons.Plus,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (busy) {
                        Text(text = stringResource(R.string.my_switching), style = type.caption, color = colors.textSecondary)
                    }
                } else {
                    val old = identities.firstOrNull { it.id == editId }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            RoleAvatar(
                                avatarUri = picked?.toString() ?: old?.avatarUri.orEmpty(),
                                name = name.ifBlank { stringResource(R.string.my_default_name) },
                                size = 84.dp,
                                modifier = Modifier.padding(LumaSpace.m),
                            )
                            LumaButton(
                                text = stringResource(R.string.my_pick_avatar),
                                onClick = { picker.launch("image/*") },
                                style = LumaButtonStyle.Ghost,
                                enabled = !saving,
                            )
                        }
                    }
                    LumaTextField(
                        value = name,
                        onValueChange = { name = it.take(32) },
                        label = stringResource(R.string.my_nickname),
                        enabled = !saving,
                    )
                    LumaTextField(
                        value = bio,
                        onValueChange = { bio = it.take(500) },
                        label = stringResource(R.string.my_bio_label),
                        placeholder = stringResource(R.string.my_bio_placeholder),
                        singleLine = false,
                        minLines = 3,
                        maxLines = 6,
                        enabled = !saving,
                        supportingText = stringResource(R.string.my_bio_note),
                    )
                    error?.let {
                        Text(text = it, style = type.caption, color = colors.danger)
                    }
                    LumaButton(
                        text = if (saving) stringResource(R.string.my_saving) else stringResource(R.string.my_save_identity),
                        onClick = {
                            saving = true
                            scope.launch {
                                runCatching { vm.saveIdentity(editId, name, bio, picked) }
                                    .onSuccess { editing = false }
                                    .onFailure { error = it.message }
                                saving = false
                            }
                        },
                        enabled = name.isNotBlank() && !saving,
                        loading = saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    IdentityNotice()
                }
            }
        }
    }
}

/** 身份功能说明：全站共用的一段次级说明文字。 */
@Composable
fun IdentityNotice() {
    Text(
        text = stringResource(R.string.identity_notice),
        style = Luma.type.caption,
        color = Luma.colors.textSecondary,
        modifier = Modifier.fillMaxWidth(),
    )
}
