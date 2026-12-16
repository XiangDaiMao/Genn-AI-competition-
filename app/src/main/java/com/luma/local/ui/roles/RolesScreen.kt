package com.luma.local.ui.roles

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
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
import com.luma.local.ui.components.LumaDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.domain.Role
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaListGroup
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaEmptyState
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 角色管理页：创建、编辑、复制、删除、导入导出本地角色。
 *
 * 头部动作从 5 个收敛为 3 个：新建 + 提示词预设 + 溢出菜单（导入 / 导出）。
 */
@Composable
fun RolesScreen(
    vm: RolesViewModel,
    onBack: () -> Unit,
    onEditRole: (Long) -> Unit,
    onOpenPresets: () -> Unit,
    embedded: Boolean = false,
    scrollState: ScrollState = rememberScrollState(),
) {
    val roles by vm.roles.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val colors = Luma.colors

    var pendingDelete by remember { mutableStateOf<Role?>(null) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var showingQr by remember { mutableStateOf(false) }

    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                snackbar.showSnackbar(AppLanguage.tr("无法读取所选文件。", "Could not read the selected file."))
            } else {
                val count = vm.importText(text)
                snackbar.showSnackbar(
                    if (count > 0) AppLanguage.tr("已导入 $count 个角色。", "Imported $count roles.")
                    else AppLanguage.tr("文件里没有可导入的角色。", "No importable roles found in the file."),
                )
            }
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val text = pendingExport
        pendingExport = null
        if (uri == null || text == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                    true
                }.getOrDefault(false)
            }
            snackbar.showSnackbar(
                if (ok) AppLanguage.tr("角色配置已导出。", "Role profile exported.")
                else AppLanguage.tr("导出失败，请换一个保存位置。", "Export failed. Try another save location."),
            )
        }
    }

    LumaPageScaffold(
        title = tr("角色", "Roles"),
        onBack = if (embedded) null else onBack,
        embedded = embedded,
        scrollable = true,
        snackbarHostState = snackbar,
        scrollState = scrollState,
        contentPadding = PaddingValues(horizontal = LumaSpace.pageH),
        headerActions = {
            Box {
                LumaHeaderAction(IosIcons.Transfer, tr("导入与导出", "Import & export")) { menuOpen = true }
                LumaDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(tr("导入 JSON", "Import JSON"), color = colors.textPrimary) },
                        leadingIcon = {
                            Icon(IosIcons.Upload, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                        },
                        onClick = {
                            menuOpen = false
                            importer.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(tr("导出全部 JSON", "Export all JSON"), color = colors.textPrimary) },
                        leadingIcon = {
                            Icon(IosIcons.Download, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                        },
                        onClick = {
                            menuOpen = false
                            scope.launch {
                                pendingExport = vm.exportAllText()
                                exporter.launch("luma-roles.json")
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(tr("提示词预设", "Prompt presets"), color = colors.textPrimary) },
                        leadingIcon = { Icon(IosIcons.Doc, contentDescription = null, tint = colors.textSecondary) },
                        onClick = { menuOpen = false; onOpenPresets() },
                    )
                }
            }
            LumaHeaderAction(IosIcons.QrCode, tr("角色二维码", "Character QR code")) { showingQr = true }
            LumaHeaderAction(IosIcons.Plus, tr("新建角色", "New role")) { onEditRole(-1L) }
        },
    ) {
        if (roles.isEmpty()) {
            LumaEmptyState(
                icon = IosIcons.Person,
                title = tr("还没有角色", "No roles yet"),
                body = tr(
                    "点击右上角 + 创建角色，例如「温柔的朋友」「严肃的历史老师」。",
                    "Tap + in the top right to create a role, such as \"Gentle Friend\" or \"History Teacher\".",
                ),
                actionLabel = tr("新建角色", "New role"),
                onAction = { onEditRole(-1L) },
            )
        } else {
            LumaListGroup {
                roles.forEachIndexed { index, role ->
                    if (index > 0) LumaDivider(startInset = 78.dp)
                    val modelName = models.firstOrNull { it.id == role.defaultModelId }?.displayName
                    RoleCard(
                        role = role,
                        modelName = modelName,
                        onClick = { onEditRole(role.id) },
                        onDuplicate = { vm.duplicate(role.id) },
                        onExport = {
                            scope.launch {
                                pendingExport = vm.exportText(role.id)
                                exporter.launch("luma-role-${role.name}.json")
                            }
                        },
                        onDelete = { pendingDelete = role },
                    )
                }
            }
        }
    }

    if (showingQr) {
        RoleQrTransferSheet(roles, vm::exportText, vm::importText, onDismiss = { showingQr = false })
    }

    pendingDelete?.let { target ->
        LumaAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(tr("删除角色「${target.name}」？", "Delete role \"${target.name}\"?")) },
            text = {
                Text(
                    tr(
                        "角色设定会被删除，但它名下的聊天记录会保留为普通对话，不会丢失。",
                        "The role profile will be removed, while its existing chats remain saved as regular conversations.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(target.id)
                    pendingDelete = null
                }) { Text(tr("删除", "Delete"), color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(tr("取消", "Cancel"), color = colors.textSecondary) }
            },
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RoleCard(
    role: Role,
    modelName: String?,
    onClick: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val colors = Luma.colors
    val type = Luma.type
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
            .padding(start = 14.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoleAvatar(avatarUri = role.avatarUri, name = role.name, size = 54.dp, iosStyle = true)
        Spacer(Modifier.width(LumaSpace.m))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = role.name.ifBlank { tr("未命名角色", "Unnamed role") },
                style = type.cardTitle,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(LumaSpace.xs))
            val defaultModelText = if (modelName != null) {
                tr("默认模型 · $modelName", "Default model · $modelName")
            } else {
                tr("跟随当前回复来源", "Follow current reply source")
            }
            val presetSuffix = if (role.promptPresetId > 0L) tr(" · 已绑定预设", " · Preset linked") else ""
            Text(
                text = defaultModelText + presetSuffix,
                style = type.overline,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val summary = role.bio.ifBlank { role.systemPrompt }.ifBlank { role.background }.replace('\n', ' ').trim()
            if (summary.isNotBlank()) {
                Spacer(Modifier.height(LumaSpace.xs))
                Text(
                    text = summary,
                    style = type.caption,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            Box(
                modifier = Modifier
                    .size(LumaSpace.touch)
                    .clip(LumaRadius.circle)
                    .clickable(
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClick = { menuOpen = true },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = IosIcons.More,
                    contentDescription = tr("更多操作", "More actions"),
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            LumaDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(tr("复制角色", "Duplicate role"), color = colors.textPrimary) },
                    leadingIcon = {
                        Icon(IosIcons.Copy, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                    },
                    onClick = { menuOpen = false; onDuplicate() },
                )
                DropdownMenuItem(
                    text = { Text(tr("导出配置", "Export profile"), color = colors.textPrimary) },
                    leadingIcon = {
                        Icon(IosIcons.Download, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                    },
                    onClick = { menuOpen = false; onExport() },
                )
                DropdownMenuItem(
                    text = { Text(tr("删除角色", "Delete role"), color = colors.danger) },
                    leadingIcon = {
                        Icon(IosIcons.Trash, contentDescription = null, tint = colors.danger, modifier = Modifier.size(20.dp))
                    },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}
