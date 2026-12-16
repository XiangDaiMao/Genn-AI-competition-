package com.luma.local.ui.roles

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.luma.local.ui.components.LumaAlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.domain.PromptPreset
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaEmptyState
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 提示词预设编辑器：新建、修改、删除、恢复默认、导入导出。
 * 预设可以被多个角色复用，编辑预设不会影响已保存的角色设定本身。
 */
@Composable
fun PromptEditorScreen(
    vm: PromptEditorViewModel,
    onBack: () -> Unit,
) {
    val presets by vm.presets.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val colors = Luma.colors
    val type = Luma.type

    var editing by remember { mutableStateOf<PromptPreset?>(null) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }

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
                snackbar.showSnackbar(AppLanguage.tr("无法读取所选文件。", "Unable to read the selected file."))
            } else {
                val count = vm.importText(text)
                snackbar.showSnackbar(
                    if (count > 0) AppLanguage.tr("已导入 $count 个预设。", "Imported $count preset(s).")
                    else AppLanguage.tr("文件里没有可导入的预设。", "No importable presets found in file."),
                )
            }
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val text = pendingExport
        pendingExport = null
        if (uri == null || text.isNullOrBlank()) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                    true
                }.getOrDefault(false)
            }
            snackbar.showSnackbar(
                if (ok) AppLanguage.tr("预设已导出。", "Preset exported.")
                else AppLanguage.tr("导出失败，请换一个保存位置。", "Export failed. Try another save location."),
            )
        }
    }

    LumaPageScaffold(
        title = tr("提示词预设", "Prompt Presets"),
        onBack = onBack,
        subtitle = tr("共 ${presets.size} 个 · 可被任意角色引用", "${presets.size} presets · Reusable across characters"),
        scrollable = false,
        snackbarHostState = snackbar,
        contentPadding = PaddingValues(horizontal = LumaSpace.pageH),
        headerActions = {
            LumaHeaderAction(IosIcons.Refresh, tr("恢复默认预设", "Restore default presets")) { confirmRestore = true }
            LumaHeaderAction(IosIcons.Upload, tr("导入预设", "Import presets")) {
                importer.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
            LumaHeaderAction(IosIcons.Plus, tr("新建预设", "New preset")) { editing = PromptPreset() }
        },
    ) {
        Text(
            text = tr(
                "预设会拼接在角色设定之前，支持 {{char}} 与 {{user}} 占位符。",
                "Presets are prepended before character profiles and support {{char}} and {{user}} placeholders.",
            ),
            style = type.caption,
            color = colors.textSecondary,
            modifier = Modifier.padding(bottom = LumaSpace.s),
        )
        if (presets.isEmpty()) {
            LumaEmptyState(
                icon = IosIcons.Doc,
                title = tr("还没有预设", "No presets yet"),
                body = tr("点击右上角 + 新建，或恢复默认。", "Tap + in the top right to create one, or restore defaults."),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                presets.forEach { preset ->
                    PresetCard(
                        preset = preset,
                        onClick = { editing = preset },
                        onExport = {
                            scope.launch {
                                pendingExport = vm.exportText(preset.id)
                                exporter.launch("luma-prompt-${preset.title}.json")
                            }
                        },
                    )
                }
            }
        }
    }

    editing?.let { preset ->
        PresetEditDialog(
            preset = preset,
            onDismiss = { editing = null },
            onSave = { title, content ->
                vm.save(preset.id, title, content)
                editing = null
            },
            onDelete = if (preset.id > 0L) {
                {
                    vm.delete(preset.id)
                    editing = null
                }
            } else {
                null
            },
        )
    }

    if (confirmRestore) {
        LumaAlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text(tr("恢复默认预设？", "Restore default presets?")) },
            text = { Text(tr("内置预设会被恢复为默认内容；你自己创建的预设不会被删除。", "Built-in presets will be reset to defaults. Presets you created will not be deleted.")) },
            confirmButton = {
                TextButton(onClick = {
                    vm.restoreDefaults()
                    confirmRestore = false
                }) { Text(tr("恢复", "Restore"), color = colors.accent) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestore = false }) { Text(tr("取消", "Cancel"), color = colors.textSecondary) }
            },
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
        )
    }
}

@Composable
private fun PresetCard(
    preset: PromptPreset,
    onClick: () -> Unit,
    onExport: () -> Unit,
) {
    val colors = Luma.colors
    val type = Luma.type
    LumaCard(
        onClick = onClick,
        padding = PaddingValues(LumaSpace.l),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = preset.title.ifBlank { tr("未命名预设", "Untitled preset") },
                style = type.cardTitle,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (preset.isBuiltin) {
                LumaChip(text = tr("内置", "Built-in"), enabled = false)
                Spacer(Modifier.width(6.dp))
            }
            Box(
                modifier = Modifier.size(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                LumaHeaderAction(IosIcons.Download, tr("导出预设", "Export preset"), onClick = onExport)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = preset.content.replace('\n', ' ').trim(),
            style = type.caption,
            color = colors.textSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PresetEditDialog(
    preset: PromptPreset,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val colors = Luma.colors
    var title by remember(preset.id) { mutableStateOf(preset.title) }
    var content by remember(preset.id) { mutableStateOf(preset.content) }
    var confirmDelete by remember { mutableStateOf(false) }

    LumaAlertDialog(
        onDismissRequest = onDismiss,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text(if (preset.id > 0L) tr("编辑预设", "Edit Preset") else tr("新建预设", "New Preset")) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
            ) {
                LumaTextField(
                    value = title,
                    onValueChange = { title = it.take(24) },
                    label = tr("名称", "Name"),
                )
                Spacer(Modifier.height(10.dp))
                LumaTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = tr("提示词内容", "Prompt content"),
                    singleLine = false,
                    minLines = 6,
                    maxLines = 14,
                )
            }
        },
        confirmButton = {
            val untitled = tr("未命名预设", "Untitled preset")
            TextButton(
                onClick = { onSave(title.ifBlank { untitled }, content) },
                enabled = content.isNotBlank(),
            ) { Text(tr("保存", "Save"), color = colors.accent) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(tr("删除", "Delete"), color = colors.danger)
                    }
                }
                TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel"), color = colors.textSecondary) }
            }
        },
    )

    if (confirmDelete && onDelete != null) {
        LumaAlertDialog(
            onDismissRequest = { confirmDelete = false },
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(tr("删除预设「${preset.title}」？", "Delete preset \"${preset.title}\"?")) },
            text = { Text(tr("引用这个预设的角色会回退到「不使用预设」。", "Characters using this preset will revert to \"No preset\".")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text(tr("删除", "Delete"), color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(tr("取消", "Cancel"), color = colors.textSecondary) }
            },
        )
    }
}
