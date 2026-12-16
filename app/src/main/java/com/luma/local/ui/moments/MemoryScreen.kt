package com.luma.local.ui.moments

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.data.db.MemoryEntryEntity
import com.luma.local.data.repo.MemoryRepository
import com.luma.local.data.repo.StoryWorld
import com.luma.local.data.repo.WorldRepository
import com.luma.local.domain.MemorySummarySettings
import com.luma.local.domain.MemorySummaryThreshold
import com.luma.local.domain.Role
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaAlertDialog
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaListGroup
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaDropdownMenu
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.components.LumaSwitch
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.AppLanguage
import com.luma.local.util.formatRelativeTime
import com.luma.local.util.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 独立记忆管理页（与 iOS「我的 → 记忆」对齐）：
 * 按当前身份隔离，支持全局 / 角色专属 / 世界观作用域筛选、增删改及跨端 JSON 导入导出。
 */
@Composable
fun MemoryScreen(
    repository: MemoryRepository,
    worldRepository: WorldRepository,
    identityId: Long,
    identityName: String,
    roles: List<Role>,
    summarySettings: MemorySummarySettings = MemorySummarySettings(),
    onUpdateSummarySettings: (MemorySummarySettings) -> Unit = {},
    onBack: () -> Unit,
) {
    val memoriesFlow = remember(repository, identityId) { repository.observe(identityId) }
    val worldsFlow = remember(worldRepository, identityId) { worldRepository.observe(identityId) }
    val memories by memoriesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val worlds by worldsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var editorId by rememberSaveable(identityId) { mutableStateOf<Long?>(null) }
    var scopeFilter by rememberSaveable(identityId) { mutableStateOf("all") }
    var menuOpen by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                }.getOrNull()
            }
            if (raw.isNullOrBlank()) {
                snackbar.showSnackbar(AppLanguage.tr("无法读取所选记忆文件。", "Unable to read the selected memory file."))
            } else {
                val count = withContext(Dispatchers.IO) {
                    runCatching { repository.importJson(identityId, raw, roles, worlds) }.getOrDefault(-1)
                }
                snackbar.showSnackbar(
                    when {
                        count > 0 -> AppLanguage.tr("已导入 $count 条记忆（重复条目已自动跳过）。", "Imported $count memories (duplicates skipped).")
                        count == 0 -> AppLanguage.tr("没有可新增的记忆条目。", "No new memories to import.")
                        else -> AppLanguage.tr("记忆文件格式无效，导入失败。", "Invalid memory file format.")
                    },
                )
            }
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val json = pendingExport
        pendingExport = null
        if (uri == null || json == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                    true
                }.getOrDefault(false)
            }
            snackbar.showSnackbar(
                if (ok) AppLanguage.tr("已导出记忆 JSON（兼容 iOS 端导入）。", "Exported memories JSON (compatible with iOS).")
                else AppLanguage.tr("导出失败，请换一个位置。", "Export failed. Try another location."),
            )
        }
    }

    val activeEditId = editorId
    if (activeEditId != null) {
        val existing = memories.firstOrNull { it.id == activeEditId }
        if (activeEditId == 0L || existing != null) {
            key(activeEditId) {
                MemoryEditor(
                    repository = repository,
                    identityId = identityId,
                    entry = existing,
                    roles = roles,
                    worlds = worlds,
                    onBack = { editorId = null },
                )
            }
        } else {
            BackHandler { editorId = null }
            LumaPageScaffold(title = tr("编辑记忆", "Edit Memory"), onBack = { editorId = null }) {
                Text(tr("正在读取记忆…", "Loading memory…"), color = Luma.colors.textSecondary)
            }
        }
        return
    }

    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    val roleNames = remember(roles) { roles.associate { it.id to it.name } }
    val worldTitles = remember(worlds) { worlds.associate { it.setting.id to it.setting.title } }
    val filtered = remember(memories, scopeFilter) {
        when (scopeFilter) {
            "global" -> memories.filter { it.roleId == null && it.worldId == null }
            "role" -> memories.filter { it.roleId != null }
            "world" -> memories.filter { it.worldId != null }
            else -> memories
        }
    }

    val displayIdentityName = if (identityName == "我" || identityName == "Me") tr("我", "Me") else identityName
    LumaPageScaffold(
        title = tr("记忆", "Memories"),
        subtitle = tr("当前身份：$displayIdentityName · 共 ${memories.size} 条", "Identity: $displayIdentityName · ${memories.size} items"),
        onBack = onBack,
        snackbarHostState = snackbar,
        modifier = Modifier.testTag("memory-page"),
        headerActions = {
            LumaHeaderAction(IosIcons.Plus, tr("新建记忆", "New memory")) { editorId = 0L }
            Box {
                LumaHeaderAction(IosIcons.Transfer, tr("导入与导出", "Import & export")) { menuOpen = true }
                LumaDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(tr("导入 JSON", "Import JSON")) },
                        leadingIcon = { Icon(IosIcons.Upload, null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menuOpen = false
                            importer.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(tr("导出 JSON", "Export JSON")) },
                        leadingIcon = { Icon(IosIcons.Download, null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menuOpen = false
                            scope.launch {
                                pendingExport = withContext(Dispatchers.IO) {
                                    repository.exportJson(identityId, roles, worlds)
                                }
                                exporter.launch("luma-memories.json")
                            }
                        },
                    )
                }
            }
        },
    ) {
        LumaListGroup(padding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                LumaRow(
                    title = tr("自动总结聊天", "Summarize chats automatically"),
                    subtitle = tr(
                        "聊天消息达到阈值时，在后台提炼稳定事实并自动写入记忆（60 秒冷却）",
                        "Extract durable facts in the background once chats reach the threshold (60s cooldown)",
                    ),
                    trailing = {
                        LumaSwitch(
                            checked = summarySettings.enabled,
                            onCheckedChange = { onUpdateSummarySettings(summarySettings.copy(enabled = it)) },
                        )
                    },
                )
                if (summarySettings.enabled) {
                    LumaDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("最短消息长度", "Minimum message length"), style = Luma.type.caption, color = Luma.colors.textSecondary)
                        MemorySummaryThreshold.entries.forEach { option ->
                            LumaChip(
                                text = option.label,
                                selected = summarySettings.threshold == option,
                                onClick = { onUpdateSummarySettings(summarySettings.copy(threshold = option)) },
                            )
                        }
                    }
                    LumaRow(
                        title = tr("允许云端额外总结", "Allow extra cloud summarization"),
                        subtitle = tr("启用后会向当前服务商额外发送消息与相关世界观，可能产生费用。", "Sends the message and relevant story setting to the current provider and may incur costs."),
                        trailing = {
                            LumaSwitch(
                                checked = summarySettings.allowCloud,
                                onCheckedChange = { onUpdateSummarySettings(summarySettings.copy(allowCloud = it)) },
                            )
                        },
                    )
                }
            }
        }

        LumaSectionHeader(tr("独立记忆", "Saved memories"))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaChip(text = tr("全部", "All"), selected = scopeFilter == "all", onClick = { scopeFilter = "all" })
            LumaChip(text = tr("通用", "General"), selected = scopeFilter == "global", onClick = { scopeFilter = "global" })
            LumaChip(text = tr("角色", "Character"), selected = scopeFilter == "role", onClick = { scopeFilter = "role" })
            LumaChip(text = tr("世界观", "World"), selected = scopeFilter == "world", onClick = { scopeFilter = "world" })
        }

        if (filtered.isEmpty()) {
            LumaCard {
                Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                    Text(tr("记录角色与世界观的长期记忆", "Save long-term memories for characters and worlds"), style = Luma.type.cardTitle, color = Luma.colors.textPrimary)
                    Text(
                        tr(
                            "记忆按身份、角色和世界观隔离生效，聊天时会自动注入匹配条目，并支持与 iOS 端 JSON 互通。",
                            "Memories are scoped by identity, character, and world, injected automatically in chat, and exchangeable with iOS via JSON.",
                        ),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                    LumaButton(tr("新建记忆", "New Memory"), { editorId = 0L })
                }
            }
        } else {
            filtered.forEach { entry ->
                val deletedRoleLabel = tr("已删除角色", "Deleted character")
                val archivedWorldLabel = tr("已归档世界观", "Archived world")
                val scopeParts = buildList {
                    entry.roleId?.let { add(tr("角色：${roleNames[it] ?: deletedRoleLabel}", "Character: ${roleNames[it] ?: deletedRoleLabel}")) }
                    entry.worldId?.let { add(tr("世界观：${worldTitles[it] ?: archivedWorldLabel}", "World: ${worldTitles[it] ?: archivedWorldLabel}")) }
                    if (isEmpty()) add(tr("全身份生效", "All chats in identity"))
                }.joinToString(" · ")
                LumaCard(onClick = { editorId = entry.id }) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = entry.title.ifBlank { entry.content.lineSequence().firstOrNull().orEmpty().take(24) },
                                style = Luma.type.rowLabel,
                                fontWeight = FontWeight.SemiBold,
                                color = Luma.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = (if (entry.source == MemoryEntryEntity.SOURCE_AUTO) tr("自动 · ", "Auto · ") else tr("手动 · ", "Manual · ")) + formatRelativeTime(entry.updatedAt),
                                style = Luma.type.overline,
                                color = Luma.colors.textTertiary,
                            )
                        }
                        Text(
                            text = entry.content,
                            style = Luma.type.body,
                            color = Luma.colors.textSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = scopeParts + if (entry.source == MemoryEntryEntity.SOURCE_AUTO) tr(" · 自动总结", " · Auto-summarized") else "",
                            style = Luma.type.overline,
                            color = Luma.colors.accent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryEditor(
    repository: MemoryRepository,
    identityId: Long,
    entry: MemoryEntryEntity?,
    roles: List<Role>,
    worlds: List<StoryWorld>,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf(entry?.title.orEmpty()) }
    var content by rememberSaveable { mutableStateOf(entry?.content.orEmpty()) }
    var selectedRoleId by rememberSaveable { mutableStateOf(entry?.roleId ?: 0L) }
    var selectedWorldId by rememberSaveable { mutableStateOf(entry?.worldId ?: 0L) }
    var localOnly by rememberSaveable { mutableStateOf(entry?.localOnly ?: false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun submit(block: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                block()
                onBack()
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                error = e.message ?: AppLanguage.tr("保存失败，请重试。", "Failed to save. Please try again.")
            } finally {
                busy = false
            }
        }
    }

    BackHandler { if (!busy) onBack() }
    LumaPageScaffold(
        title = if (entry == null) tr("新建记忆", "New Memory") else tr("编辑记忆", "Edit Memory"),
        onBack = { if (!busy) onBack() },
        modifier = Modifier.testTag("memory-editor"),
    ) {
        LumaCard {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.m)) {
                LumaTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = tr(
                        "标题（可选，最多 ${MemoryRepository.MAX_TITLE_LENGTH} 字）",
                        "Title (optional, max ${MemoryRepository.MAX_TITLE_LENGTH} chars)",
                    ),
                    enabled = !busy,
                )
                LumaTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = tr(
                        "记忆内容（${content.trim().length}/${MemoryRepository.MAX_CONTENT_LENGTH}）",
                        "Memory content (${content.trim().length}/${MemoryRepository.MAX_CONTENT_LENGTH})",
                    ),
                    placeholder = tr("例如：我喜欢喝无糖乌龙茶，周末常去海边散步…", "e.g. I prefer unsweetened oolong tea and walk by the sea on weekends…"),
                    enabled = !busy,
                    singleLine = false,
                    minLines = 4,
                    maxLines = 10,
                )
            }
        }

        LumaCard {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                LumaSectionHeader(tr("生效角色", "Character Scope"), subtitle = tr("不选则对当前身份下所有角色生效", "Applies to all characters in this identity if not restricted"))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LumaChip(text = tr("全部角色", "All characters"), selected = selectedRoleId == 0L, onClick = { selectedRoleId = 0L })
                    roles.forEach { role ->
                        LumaChip(
                            text = role.name,
                            selected = selectedRoleId == role.id,
                            onClick = { selectedRoleId = role.id },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                LumaSectionHeader(tr("生效世界观", "Story World Scope"), subtitle = tr("限定世界观后不会串到其他剧情线", "Restricts this memory to a single story world"))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LumaChip(text = tr("不限世界观", "Any world"), selected = selectedWorldId == 0L, onClick = { selectedWorldId = 0L })
                    worlds.forEach { world ->
                        LumaChip(
                            text = world.setting.title,
                            selected = selectedWorldId == world.setting.id,
                            onClick = { selectedWorldId = world.setting.id },
                        )
                    }
                }
            }
        }

        LumaCard {
            LumaRow(
                title = tr("仅存本机，不进云端", "On-device only, never to the cloud"),
                subtitle = tr(
                    "勾选后这条记忆不会出现在任何云端请求中；本地模型仍可正常使用",
                    "When on, this memory never appears in cloud requests; local models still use it",
                ),
                trailing = {
                    LumaSwitch(checked = localOnly, onCheckedChange = { localOnly = it })
                },
                onClick = { localOnly = !localOnly },
            )
        }

        error?.let { Text(it, color = Luma.colors.danger, style = Luma.type.caption) }

        val contentValid = content.trim().isNotEmpty() && content.trim().length <= MemoryRepository.MAX_CONTENT_LENGTH
        val titleValid = title.trim().length <= MemoryRepository.MAX_TITLE_LENGTH
        LumaButton(
            text = tr("保存", "Save"),
            enabled = !busy && contentValid && titleValid,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                submit {
                    withContext(Dispatchers.IO) {
                        repository.save(
                            identityId = identityId,
                            memoryId = entry?.id ?: 0L,
                            title = title,
                            content = content,
                            roleId = selectedRoleId.takeIf { it > 0L },
                            worldId = selectedWorldId.takeIf { it > 0L },
                            localOnly = localOnly,
                        )
                    }
                }
            },
        )
        if (entry != null) {
            LumaButton(
                text = tr("删除记忆", "Delete Memory"),
                enabled = !busy,
                style = LumaButtonStyle.Danger,
                modifier = Modifier.fillMaxWidth(),
                onClick = { confirmDelete = true },
            )
        }
    }

    if (confirmDelete && entry != null) {
        LumaAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(tr("删除这条记忆？", "Delete this memory?")) },
            text = { Text(tr("删除后无法恢复。", "This cannot be undone.")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    submit { withContext(Dispatchers.IO) { repository.delete(identityId, entry.id) } }
                }) { Text(tr("删除", "Delete"), color = Luma.colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}
