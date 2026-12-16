package com.luma.local.ui.settings

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import com.luma.local.ui.components.LumaAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.R
import com.luma.local.domain.CloudConnection
import com.luma.local.domain.MembershipController
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.LumaSwitch
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace

/**
 * API 服务管理页（v0.10.0 重制，G1/US1/US2/US8）。
 *
 * - 空状态：整卡可点击的大引导卡（点击任意空白处 → 添加页）；
 * - 列表态：配置卡（当前使用徽章 / 降级锁定半透明 + 锁徽章 / 使用·编辑·删除）；
 * - 底部「添加配置」按钮 + 卡片区外留白点击 = 新建入口（与整卡同一回调）；
 * - FREE 已有 1 个配置时入口拦截 → 升级引导卡（「去开通」直达会员中心），
 *   取消不留任何半成品数据；存储层兜底见 `SettingsRepository.saveConnection`。
 * - 判定全部走 [MembershipController]，本页不做等级 if。
 */
@Composable
fun CloudConnectionsSection(
    vm: SettingsViewModel,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onOpenMembership: () -> Unit,
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val colors = Luma.colors
    val type = Luma.type
    var deleting by remember { mutableStateOf<CloudConnection?>(null) }
    var upgrade by remember { mutableStateOf(false) }
    val level = settings.membership.level
    val tryAdd: () -> Unit = {
        if (MembershipController.canAddApi(level, settings.cloudConnections.size)) onAdd() else upgrade = true
    }

    Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap)) {
        // 云端总开关（独立卡，不参与“空白处添加”热区）
        LumaCard {
            LumaRow(
                title = stringResource(R.string.cloud_enable),
                subtitle = stringResource(R.string.cloud_enable_note),
                icon = IosIcons.Cloud,
                trailing = {
                    LumaSwitch(
                        checked = settings.cloud.enabled,
                        onCheckedChange = { enabled ->
                            vm.setCloudEnabled(enabled)
                            if (enabled && settings.cloudConnections.isEmpty()) onAdd()
                        },
                    )
                },
            )
        }

        // 配置区 + 留白点击 = 新建入口（子级卡片/按钮各自消费点击，空白处落到这里）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { tryAdd() },
            verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap),
        ) {
            if (settings.cloudConnections.isEmpty()) {
                // 空状态：整卡即点击热区（US1）
                LumaCard(onClick = tryAdd, padding = PaddingValues(LumaSpace.cardPad)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().testTag("cloud-empty"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = IosIcons.Cloud,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(40.dp),
                        )
                        Spacer(Modifier.height(LumaSpace.m))
                        Text(
                            text = stringResource(R.string.cloud_empty_title),
                            style = type.cardTitle,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(LumaSpace.xs))
                        Text(
                            text = stringResource(R.string.cloud_empty_body),
                            style = type.caption,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.cloud_saved_configs),
                    style = type.sectionTitle,
                    color = colors.textPrimary,
                )
                settings.cloudConnections.forEach { connection ->
                    val locked = MembershipController.isConnectionLocked(
                        level, settings.cloudConnections, connection.id,
                    )
                    val active = connection.id == settings.activeCloudConnectionId
                    LumaCard(
                        modifier = if (locked) Modifier.alpha(0.55f) else Modifier,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = connection.name,
                                    style = type.cardTitle,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = when {
                                        locked -> stringResource(R.string.cloud_locked)
                                        active -> stringResource(R.string.cloud_current)
                                        else -> ""
                                    },
                                    color = if (locked) colors.textSecondary else colors.accent,
                                    style = type.caption,
                                )
                            }
                            Text(
                                text = "${connection.config.provider.displayName} · ${connection.config.effectiveModel}",
                                style = type.caption,
                                color = colors.textSecondary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                LumaButton(
                                    text = stringResource(if (active) R.string.cloud_current else R.string.cloud_use),
                                    onClick = { vm.selectConnection(connection.id) },
                                    style = LumaButtonStyle.Ghost,
                                    enabled = !locked,
                                )
                                LumaButton(
                                    text = stringResource(R.string.cloud_edit),
                                    onClick = { onEdit(connection.id) },
                                    style = LumaButtonStyle.Ghost,
                                    enabled = !locked,
                                )
                                LumaButton(
                                    text = stringResource(R.string.cloud_delete),
                                    onClick = { deleting = connection },
                                    style = LumaButtonStyle.Danger,
                                )
                            }
                        }
                    }
                }
            }

            LumaButton(
                text = stringResource(R.string.cloud_new_config),
                onClick = tryAdd,
                modifier = Modifier.fillMaxWidth().testTag("cloud-new-config"),
                leadingIcon = IosIcons.Plus,
            )
            Text(
                text = stringResource(R.string.cloud_free_limit),
                style = type.caption,
                color = colors.textSecondary,
            )

            // 升级引导卡（US2）：取消不留任何半成品数据
            if (upgrade) {
                LumaCard {
                    Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                        Text(
                            text = stringResource(R.string.membership_free_limit_card),
                            style = type.body,
                            color = colors.textPrimary,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LumaButton(
                                text = stringResource(R.string.membership_go_upgrade),
                                onClick = {
                                    upgrade = false
                                    onOpenMembership()
                                },
                                modifier = Modifier.weight(1f).testTag("cloud-upgrade"),
                            )
                            Spacer(Modifier.width(LumaSpace.s))
                            LumaButton(
                                text = stringResource(R.string.membership_later),
                                onClick = { upgrade = false },
                                style = LumaButtonStyle.Ghost,
                            )
                        }
                    }
                }
            }
        }
    }

    deleting?.let { c ->
        LumaAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.cloud_delete_title)) },
            text = { Text(stringResource(R.string.cloud_delete_note)) },
            confirmButton = {
                TextButton(onClick = { vm.deleteConnection(c.id); deleting = null }) {
                    Text(stringResource(R.string.cloud_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
