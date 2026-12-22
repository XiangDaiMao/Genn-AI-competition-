package com.luma.local.ui.moments

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import com.luma.local.ui.components.LumaAlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.R
import com.luma.local.domain.Edition
import com.luma.local.domain.MembershipController
import com.luma.local.domain.MomentCommentPolicy
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.components.LumaSurface
import com.luma.local.ui.components.LumaSwitch
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaElevation
import com.luma.local.ui.theme.LumaSpace

/**
 * 朋友圈生成页（独立 route）。
 *
 * v0.9.4 起不再自建 `LiquidGlassScene` / `glassPageSource`（红线 R1），
 * 全部表面改为静态玻璃 [LumaCard]。
 *
 * v0.10.0 会员分层（G3/US5/US6）：
 * - 进入页面（仅发动态模式）由 `LaunchedEffect` 触发一次 VM 的自动生成判定；
 * - 会员卡：自动生成开关（FREE 置灰 + 会员角标 + 点击弹升级引导，非静默）；
 * - PRO 卡：自定义提示词入口（非 PRO 置灰 + 引导）；
 * - 未配置云端 API 引导卡（会员自动生成不回落本地模型，直达 ModelHub）。
 */
@Composable
fun MomentGenerationScreen(
    vm: MomentsViewModel,
    runtime: ModelRuntimeState,
    momentId: Long?,
    onBack: () -> Unit,
    onModels: () -> Unit,
    onRoles: () -> Unit,
    onPromptEditor: () -> Unit = {},
    onMembership: () -> Unit = {},
) {
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    val identity by vm.activeIdentity.collectAsStateWithLifecycle()
    val roles by vm.roles.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val generating by vm.generating.collectAsStateWithLifecycle()
    val commentBatch by vm.commentBatch.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val feed by vm.feed.collectAsStateWithLifecycle()
    var selected by rememberSaveable(momentId) { mutableStateOf(longArrayOf()) }
    var result by rememberSaveable(momentId) { mutableStateOf<String?>(null) }
    LaunchedEffect(message) { if (message != null) { result = message; vm.clearMessage() } }
    // 会员自动生成：进页触发一次（VM 内部做五条件 + 防抖判定，评论模式不触发）。
    LaunchedEffect(momentId) { vm.onGenerationScreenEntered(momentId == null) }
    var upgradeDialog by remember { mutableStateOf(false) }
    val colors = Luma.colors
    val type = Luma.type
    val cloud = settings.cloud
    val level = settings.membership.level
    val cloudAvailable = cloud.enabled && cloud.isConfigured && !cloud.isTestService
    val modelReady = if (cloud.enabled) cloud.isConfigured && !cloud.isTestService else runtime is ModelRuntimeState.Ready
    val target = feed.firstOrNull { it.moment.id == momentId }
    // 评论模式下候选角色必须落在该动态的可见范围内（only_me 不可评论，selected 仅指定角色）。
    val pickableRoles = if (momentId == null) {
        roles
    } else {
        target?.moment?.let { moment ->
            MomentCommentPolicy.commentableRoles(
                roles = roles,
                authorRoleId = moment.roleId,
                visibility = moment.visibility,
                visibleRoleIdsCsv = moment.visibleRoleIds,
                targetRoleId = moment.targetRoleId,
            )
        } ?: emptyList()
    }
    val ids = selected.filter { id -> pickableRoles.any { it.id == id } }
    val batch = commentBatch?.takeIf { it.momentId == momentId }
    val busy = if (momentId == null) generating else (batch?.running == true)

    LumaPageScaffold(
        title = if (momentId == null) stringResource(R.string.gen_title_post) else stringResource(R.string.gen_title_comment),
        onBack = onBack,
        modifier = Modifier.testTag("moment-generation"),
        scrollable = false,
    ) {
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = LumaSpace.s),
            verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap),
        ) {
            item {
                Column {
                    val displayIdentityName = if (identity.name == "我" || identity.name == "Me") {
                        stringResource(R.string.my_default_name)
                    } else {
                        identity.name
                    }
                    Text(
                        text = stringResource(R.string.gen_as_identity, displayIdentityName),
                        style = type.cardTitle,
                        color = colors.textPrimary,
                    )
                    com.luma.local.ui.home.IdentityNotice()
                }
            }
            item {
                LumaCard {
                    Text(text = stringResource(R.string.gen_model_used), style = type.caption, color = colors.textSecondary)
                    Spacer(Modifier.height(LumaSpace.xs))
                    Text(
                        text = if (cloud.enabled) cloud.statusLabel else when (runtime) {
                            is ModelRuntimeState.Ready -> stringResource(R.string.status_local, runtime.modelName)
                            else -> stringResource(R.string.gen_no_model)
                        },
                        style = type.cardTitle,
                        color = colors.textPrimary,
                    )
                    if (!modelReady) {
                        Spacer(Modifier.height(LumaSpace.s))
                        Text(
                            text = if (cloud.isTestService && cloud.enabled) {
                                stringResource(R.string.gen_need_config_mock)
                            } else {
                                stringResource(R.string.gen_need_config)
                            },
                            style = type.caption,
                            color = colors.textSecondary,
                        )
                        LumaButton(
                            text = stringResource(R.string.gen_open_model_config),
                            onClick = onModels,
                            style = LumaButtonStyle.Ghost,
                            modifier = Modifier.padding(top = LumaSpace.xxs),
                        )
                    }
                }
            }
            if (momentId == null) {
                // ---- 会员引导卡：未配置云端 API 时不回落本地模型（US5）----
                if (!cloudAvailable) {
                    item {
                        LumaCard(surface = LumaSurface.Accent) {
                            Text(
                                text = stringResource(R.string.moment_cloud_guide_title),
                                style = type.cardTitle,
                                color = colors.textPrimary,
                            )
                            Spacer(Modifier.height(LumaSpace.xs))
                            Text(
                                text = stringResource(R.string.moment_cloud_guide_body),
                                style = type.caption,
                                color = colors.textSecondary,
                            )
                            LumaButton(
                                text = stringResource(R.string.moment_cloud_guide_action),
                                onClick = onModels,
                                style = LumaButtonStyle.Ghost,
                                modifier = Modifier.padding(top = LumaSpace.xxs),
                            )
                        }
                    }
                }
                // ---- 会员卡：自动生成开关（FREE 置灰 + 升级引导）----
                item {
                    val autoAllowed = MembershipController.canAutoMoment(level)
                    LumaCard(modifier = Modifier.testTag("moment-member-card")) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (!autoAllowed) {
                                        Modifier.clickable { upgradeDialog = true }
                                    } else {
                                        Modifier
                                    },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.moment_auto_row) +
                                        if (!autoAllowed) stringResource(R.string.moment_auto_member_badge) else "",
                                    style = type.body,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = stringResource(
                                        if (autoAllowed) R.string.moment_auto_sub_enabled else R.string.moment_auto_sub_locked,
                                    ),
                                    style = type.caption,
                                    color = colors.textSecondary,
                                )
                            }
                            Spacer(Modifier.width(LumaSpace.s))
                            LumaSwitch(
                                checked = settings.momentAutoGenerate,
                                onCheckedChange = { vm.setMomentAutoGenerate(it) },
                                enabled = autoAllowed,
                            )
                        }
                    }
                }
                // ---- PRO 卡：自定义提示词入口 ----
                item {
                    val promptAllowed = MembershipController.canMomentPrompt(level)
                    LumaCard(modifier = Modifier.testTag("moment-pro-card")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.moment_pro_row),
                                    style = type.body,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = stringResource(
                                        if (promptAllowed) R.string.moment_pro_sub_enabled else R.string.moment_pro_locked_sub,
                                    ),
                                    style = type.caption,
                                    color = colors.textSecondary,
                                )
                            }
                            Spacer(Modifier.width(LumaSpace.s))
                            LumaChip(
                                text = stringResource(R.string.moment_pro_chip),
                                enabled = promptAllowed,
                                onClick = {
                                    if (promptAllowed) onPromptEditor() else upgradeDialog = true
                                },
                                leadingIcon = IosIcons.Compose,
                            )
                        }
                    }
                }
            }
            if (momentId != null) {
                item {
                    Text(
                        text = target?.let {
                            stringResource(R.string.gen_replying_to, it.authorName, it.moment.content)
                        } ?: stringResource(R.string.gen_moment_gone),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = type.caption,
                        color = colors.textSecondary,
                    )
                }
            }
            item {
                Column {
                    LumaSectionHeader(
                        title = if (momentId == null) {
                            stringResource(R.string.gen_pick_roles_post)
                        } else {
                            stringResource(R.string.gen_pick_roles_comment)
                        },
                    )
                    Spacer(Modifier.height(LumaSpace.xs))
                    Text(
                        text = if (momentId == null) {
                            stringResource(R.string.gen_post_note)
                        } else {
                            stringResource(R.string.gen_comment_multi_note)
                        },
                        style = type.caption,
                        color = colors.textSecondary,
                    )
                    if (momentId != null) {
                        Spacer(Modifier.height(LumaSpace.s))
                        // 小屏（320dp）上“已选 N 人 + 两个操作 chip”同排会挤压换行，
                        // 改为计数单独一行、操作 chip 另起一行。
                        Text(
                            text = stringResource(R.string.gen_selected_count, ids.size),
                            style = type.caption,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(LumaSpace.xs))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LumaChip(
                                text = stringResource(R.string.gen_select_all),
                                enabled = !busy && pickableRoles.isNotEmpty(),
                                onClick = { selected = pickableRoles.map { it.id }.toLongArray() },
                            )
                            Spacer(Modifier.width(LumaSpace.xs))
                            LumaChip(
                                text = stringResource(R.string.gen_clear_selection),
                                enabled = !busy && ids.isNotEmpty(),
                                onClick = { selected = longArrayOf() },
                            )
                        }
                    }
                }
            }
            if (roles.isEmpty()) {
                item {
                    Column {
                        Text(text = stringResource(R.string.gen_no_roles), style = type.body, color = colors.textSecondary)
                        LumaButton(
                            text = stringResource(R.string.gen_create_role),
                            onClick = onRoles,
                            style = LumaButtonStyle.Ghost,
                        )
                    }
                }
            } else if (momentId != null && pickableRoles.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.gen_no_commentable_roles),
                        style = type.body,
                        color = colors.textSecondary,
                    )
                }
            }
            items(pickableRoles, key = { it.id }) { role ->
                val checked = role.id in ids
                val toggle = {
                    // 评论模式也是真正的多选：每个角色各自生成一条独立评论。
                    selected = (if (checked) ids - role.id else ids + role.id).toLongArray()
                }
                LumaCard(
                    surface = LumaSurface.Solid,
                    elevation = LumaElevation.inline,
                    padding = PaddingValues(LumaSpace.m),
                    modifier = Modifier.toggleable(
                        value = checked,
                        enabled = !busy,
                        role = Role.Checkbox,
                    ) { toggle() },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RoleAvatar(role.avatarUri, role.name, size = 46.dp)
                        Spacer(Modifier.width(LumaSpace.m))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = role.name,
                                style = type.cardTitle,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(LumaSpace.xs))
                            Text(
                                text = role.personality.ifBlank { stringResource(R.string.gen_personality_default) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = type.caption,
                                color = colors.textSecondary,
                            )
                        }
                        Spacer(Modifier.width(LumaSpace.s))
                        LumaSwitch(checked = checked, onCheckedChange = { toggle() }, enabled = !busy)
                    }
                }
            }
            // 多角色评论批量进度：完成度、失败数、取消与单独重试。
            batch?.let { progress ->
                item {
                    LumaCard(modifier = Modifier.testTag("comment-batch-progress")) {
                        val fraction = if (progress.total > 0) {
                            progress.completed.toFloat() / progress.total.toFloat()
                        } else 0f
                        Text(
                            text = stringResource(
                                R.string.gen_comment_progress,
                                progress.completed,
                                progress.total,
                            ),
                            style = type.cardTitle,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(LumaSpace.xs))
                        LinearProgressIndicator(
                            progress = { fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(LumaSpace.xs))
                        Text(
                            text = stringResource(
                                if (progress.failedCount > 0) R.string.gen_comment_failed_count else R.string.gen_comment_succeeded_count,
                                if (progress.failedCount > 0) progress.failedCount else progress.succeeded,
                            ),
                            style = type.caption,
                            color = if (progress.failedCount > 0) colors.danger else colors.textSecondary,
                        )
                        Row(Modifier.padding(top = LumaSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                            if (progress.running) {
                                LumaChip(
                                    text = stringResource(R.string.gen_cancel_generating),
                                    onClick = { vm.cancelCommentBatch() },
                                )
                            } else if (progress.failedCount > 0) {
                                LumaChip(
                                    text = stringResource(R.string.gen_retry_failed),
                                    onClick = { vm.retryFailedComments() },
                                    leadingIcon = IosIcons.Refresh,
                                )
                            }
                        }
                    }
                }
            }
            result?.let { text ->
                item {
                    Text(text = text, style = type.body, color = colors.textPrimary)
                }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = LumaSpace.s),
        ) {
            LumaButton(
                text = if (busy) {
                    stringResource(R.string.gen_generating)
                } else if (momentId == null) {
                    stringResource(R.string.gen_publish_posts, ids.size)
                } else if (ids.size > 1) {
                    stringResource(R.string.gen_generate_comments_count, ids.size)
                } else {
                    stringResource(R.string.gen_publish_comment)
                },
                onClick = {
                    result = null
                    if (momentId == null) {
                        vm.generateMoments(ids)
                    } else {
                        vm.generateComments(momentId, ids)
                    }
                },
                enabled = modelReady && ids.isNotEmpty() && !busy && (momentId == null || target != null),
                loading = busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("generate-publish"),
            )
            LumaButton(
                text = stringResource(R.string.gen_back_to_moments),
                onClick = onBack,
                style = LumaButtonStyle.Ghost,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    // 升级引导（非静默）：会员卡 / PRO 入口点击时弹出。
    // 竞赛版隐藏会员体系（Edition.membershipEnabled），升级引导与入口同样关门禁，避免跳进已隐藏的会员页。
    if (Edition.membershipEnabled && upgradeDialog) {
        LumaAlertDialog(
            onDismissRequest = { upgradeDialog = false },
            title = { Text(text = stringResource(R.string.membership_upgrade_title), style = type.cardTitle) },
            text = { Text(text = stringResource(R.string.membership_upgrade_note), style = type.body) },
            confirmButton = {
                TextButton(onClick = { upgradeDialog = false; onMembership() }) {
                    Text(stringResource(R.string.membership_go_upgrade), color = colors.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { upgradeDialog = false }) { Text(stringResource(R.string.membership_later)) }
            },
        )
    }
}
