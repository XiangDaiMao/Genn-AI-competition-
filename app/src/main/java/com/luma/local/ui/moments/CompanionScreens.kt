package com.luma.local.ui.moments

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.luma.local.ui.components.LumaAlertDialog
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaSwitch
import com.luma.local.domain.StoryWorldPolicy
import com.luma.local.domain.WorldGroup
import com.luma.local.domain.WorldGroupMember
import com.luma.local.domain.WorldRelationship
import com.luma.local.domain.WorldRelationshipKind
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.R
import com.luma.local.data.repo.MomentRepository
import com.luma.local.data.repo.StoryWorld
import com.luma.local.data.repo.WorldRepository
import com.luma.local.domain.Role
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaListGroup
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.LumaSectionHeader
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

@Composable
fun WorldsScreen(
    repository: WorldRepository,
    identityId: Long,
    roles: List<Role>,
    onTransfer: () -> Unit,
    onBack: () -> Unit,
) {
    val worldFlow = remember(repository, identityId) { repository.observe(identityId) }
    val worlds by worldFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var editorId by rememberSaveable(identityId) { mutableStateOf<Long?>(null) }
    val id = editorId
    if (id != null) {
        val existing = worlds.firstOrNull { it.setting.id == id }
        if (id == 0L || existing != null) {
            key(id) {
                WorldEditor(repository, identityId, existing, worlds, roles) { editorId = null }
            }
        } else {
            BackHandler { editorId = null }
            LumaPageScaffold(title = tr("编辑世界观", "Edit Story World"), onBack = { editorId = null }) {
                Text(tr("正在读取世界观…", "Loading story world…"), color = Luma.colors.textSecondary)
            }
        }
        return
    }

    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    val names = roles.associate { it.id to it.name }
    LumaPageScaffold(
        title = stringResource(R.string.story_worlds),
        onBack = onBack,
        modifier = Modifier.testTag("worlds-page"),
        largeTitle = true,
        headerActions = {
            LumaHeaderAction(IosIcons.Plus, tr("新建世界观", "New story world")) { editorId = 0L }
        },
    ) {
        LumaListGroup {
            LumaRow(
                title = tr("新建世界观", "New story world"),
                icon = IosIcons.Plus,
                onClick = { editorId = 0L },
            )
            LumaDivider()
            LumaRow(
                title = tr("导入与导出", "Import & export"),
                icon = IosIcons.Transfer,
                chevron = true,
                onClick = onTransfer,
            )
        }
        if (worlds.isEmpty()) {
            LumaCard {
                Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                    Text(tr("给角色一个共同的故事背景", "Give characters a shared story setting"), style = Luma.type.cardTitle, color = Luma.colors.textPrimary)
                    Text(tr("创建世界观后，选择要加入的角色。角色聊天和动态会使用这份设定。", "Create a story world and add characters to it. Their chats and Moments will share this lore."), color = Luma.colors.textSecondary)
                }
            }
        }
        if (worlds.isNotEmpty()) {
            LumaSectionHeader(tr("世界观列表", "Story worlds"))
        }
        worlds.forEach { world ->
            val members = world.roleIds.mapNotNull(names::get)
            val meta = buildList {
                if (members.isNotEmpty()) add(members.joinToString("、"))
                if (world.relationships.isNotEmpty()) add(tr("${world.relationships.size} 条关系", "${world.relationships.size} relations"))
                if (world.groups.isNotEmpty()) add(tr("${world.groups.size} 个群组", "${world.groups.size} groups"))
            }.joinToString(tr(" ｜ ", " | "))
            LumaListGroup {
                LumaRow(
                    title = world.setting.title,
                    subtitle = world.setting.description.lineSequence().firstOrNull { it.isNotBlank() },
                    trailingText = tr("${members.size} 位角色", "${members.size} characters"),
                    icon = IosIcons.Folder,
                    chevron = true,
                    onClick = { editorId = world.setting.id },
                )
                if (meta.isNotEmpty()) {
                    Text(meta, style = Luma.type.caption, color = Luma.colors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun WorldEditor(
    repository: WorldRepository,
    identityId: Long,
    world: StoryWorld?,
    worlds: List<StoryWorld>,
    roles: List<Role>,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf(world?.setting?.title.orEmpty()) }
    var description by rememberSaveable { mutableStateOf(world?.setting?.description.orEmpty()) }
    var selected by rememberSaveable { mutableStateOf(world?.roleIds.orEmpty().toLongArray()) }
    var relationships by remember(world?.setting?.id) { mutableStateOf(world?.relationships.orEmpty()) }
    var groups by remember(world?.setting?.id) { mutableStateOf(world?.groups.orEmpty()) }
    var showAddRelation by remember { mutableStateOf(false) }
    var showAddGroup by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val membership = remember(worlds) {
        buildMap { worlds.forEach { entry -> entry.roleIds.forEach { put(it, entry.setting.title) } } }
    }
    val roleNames = remember(roles) { roles.associate { it.id to it.name } }
    val memberRoles = remember(roles, selected) { roles.filter { it.id in selected } }

    fun saveChange(action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                action()
                onBack()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: AppLanguage.tr("保存失败，请重试。", "Failed to save. Please try again.")
            } finally {
                busy = false
            }
        }
    }

    BackHandler { if (!busy) onBack() }
    LumaPageScaffold(
        title = if (world == null) tr("新建世界观", "New Story World") else tr("编辑世界观", "Edit Story World"),
        onBack = { if (!busy) onBack() },
        modifier = Modifier.testTag("world-editor"),
    ) {
        LumaCard {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.m)) {
                LumaTextField(
                    title,
                    { title = it },
                    label = tr(
                        "世界观名称（${title.trim().length}/${WorldRepository.MAX_TITLE_LENGTH}）",
                        "World name (${title.trim().length}/${WorldRepository.MAX_TITLE_LENGTH})",
                    ),
                    enabled = !busy,
                )
                if (title.trim().length > WorldRepository.MAX_TITLE_LENGTH) {
                    Text(
                        tr(
                            "名称超出 ${WorldRepository.MAX_TITLE_LENGTH} 字上限，请缩短后再保存。",
                            "Name exceeds the ${WorldRepository.MAX_TITLE_LENGTH}-character limit.",
                        ),
                        style = Luma.type.caption,
                        color = Luma.colors.danger,
                    )
                }
                LumaTextField(
                    description, { description = it },
                    label = tr(
                        "世界设定（${description.trim().length}/${WorldRepository.MAX_DESCRIPTION_LENGTH}）",
                        "World lore (${description.trim().length}/${WorldRepository.MAX_DESCRIPTION_LENGTH})",
                    ),
                    placeholder = tr("时代、地点、规则和共同背景…", "Era, places, rules, and shared lore…"),
                    enabled = !busy, singleLine = false, minLines = 4, maxLines = 12,
                )
                if (description.trim().length > WorldRepository.MAX_DESCRIPTION_LENGTH) {
                    Text(
                        tr(
                            "世界设定超出 ${WorldRepository.MAX_DESCRIPTION_LENGTH} 字上限，请精简后再保存。",
                            "World lore exceeds the ${WorldRepository.MAX_DESCRIPTION_LENGTH}-character limit.",
                        ),
                        style = Luma.type.caption,
                        color = Luma.colors.danger,
                    )
                }
            }
        }
        LumaCard {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.xs)) {
                LumaSectionHeader(tr("加入角色", "Characters"))
                Text(tr("角色加入此世界观后会从原来的世界观移出。", "Adding a character here moves them out of their previous world."), color = Luma.colors.textSecondary, style = Luma.type.caption)
                if (roles.isEmpty()) Text(tr("先在信息页创建角色。", "Create a character in Messages first."), color = Luma.colors.textSecondary)
                roles.forEach { role ->
                    val checked = role.id in selected
                    val previous = membership[role.id]
                    LumaRow(
                        title = role.name,
                        subtitle = previous?.let { tr("当前所属：$it", "Current world: $it") },
                        icon = if (checked) IosIcons.Check else IosIcons.Person,
                        trailingText = if (checked) tr("已选", "Selected") else null,
                        onClick = if (busy) null else {
                            {
                                selected = if (checked) selected.filter { it != role.id }.toLongArray()
                                else selected + role.id
                            }
                        },
                    )
                }
            }
        }
        // ---- 角色关系（对齐 iOS StoryWorldRelations）----
        LumaCard {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LumaSectionHeader(tr("角色关系（${relationships.size}）", "Relationships (${relationships.size})"))
                    LumaButton(
                        text = tr("+ 添加关系", "+ Add"),
                        onClick = { showAddRelation = true },
                        style = LumaButtonStyle.Ghost,
                        enabled = !busy && memberRoles.size >= 2,
                    )
                }
                if (memberRoles.size < 2) {
                    Text(tr("勾选至少 2 位角色加入世界观后，可定义彼此的显式关系。", "Select at least 2 characters to define explicit relationships."), style = Luma.type.caption, color = Luma.colors.textSecondary)
                } else if (relationships.isEmpty()) {
                    Text(tr("尚未设置角色关系；聊天时会自动将这里的关系注入双方上下文。", "No relationships yet. Relationships defined here are injected into chats."), style = Luma.type.caption, color = Luma.colors.textSecondary)
                } else {
                    relationships.forEachIndexed { idx, rel ->
                        if (idx > 0) LumaDivider()
                        val srcName = roleNames[rel.sourceRoleId] ?: "#${rel.sourceRoleId}"
                        val dstName = roleNames[rel.targetRoleId] ?: "#${rel.targetRoleId}"
                        val arrow = if (rel.isBidirectional) "⇄" else "→"
                        LumaRow(
                            title = "$srcName $arrow $dstName · ${rel.displayLabel}",
                            subtitle = rel.note,
                            trailing = {
                                TextButton(onClick = { relationships = relationships.filterNot { it.id == rel.id } }) {
                                    Text(tr("移除", "Remove"), color = Luma.colors.danger)
                                }
                            },
                        )
                    }
                }
            }
        }
        // ---- 世界观群组（对齐 iOS WorldGroup）----
        LumaCard {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LumaSectionHeader(tr("世界观群组（${groups.size}）", "World Groups (${groups.size})"))
                    LumaButton(
                        text = tr("+ 添加群组", "+ Add"),
                        onClick = { showAddGroup = true },
                        style = LumaButtonStyle.Ghost,
                        enabled = !busy && memberRoles.isNotEmpty(),
                    )
                }
                if (groups.isEmpty()) {
                    Text(tr("可为阵营、小队或组织建立群组，记录成员分工与内部关系动态。", "Create groups for factions, teams, or organizations with member roles and dynamics."), style = Luma.type.caption, color = Luma.colors.textSecondary)
                } else {
                    groups.forEachIndexed { idx, group ->
                        if (idx > 0) LumaDivider()
                        val mNames = group.members.mapNotNull { roleNames[it.roleId] }.joinToString(tr("、", ", "))
                        LumaRow(
                            title = tr("${group.name}（${group.members.size} 人）", "${group.name} (${group.members.size})"),
                            subtitle = listOfNotNull(
                                mNames.takeIf { it.isNotBlank() },
                                group.summary.takeIf { it.isNotBlank() },
                                group.internalDynamics?.takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            trailing = {
                                TextButton(onClick = { groups = groups.filterNot { it.id == group.id } }) {
                                    Text(tr("移除", "Remove"), color = Luma.colors.danger)
                                }
                            },
                        )
                    }
                }
            }
        }
        error?.let { Text(it, color = Luma.colors.danger) }
        LumaButton(
            text = tr("保存世界观", "Save Story World"),
            onClick = {
                saveChange {
                    val validIds = roles.map { it.id }.toSet()
                    repository.save(
                        identityId = identityId,
                        worldId = world?.setting?.id ?: 0L,
                        title = title,
                        description = description,
                        roleIds = selected.toSet().intersect(validIds),
                        relationships = relationships,
                        groups = groups,
                    )
                }
            },
            enabled = !busy && title.isNotBlank(),
            loading = busy,
            modifier = Modifier.fillMaxWidth(),
        )
        if (world != null) {
            LumaButton(tr("删除世界观", "Delete Story World"), { confirmDelete = true }, style = LumaButtonStyle.Danger, enabled = !busy)
        }
    }
    if (showAddRelation && memberRoles.size >= 2) {
        AddWorldRelationDialog(
            memberRoles = memberRoles,
            existing = relationships,
            onDismiss = { showAddRelation = false },
            onAdd = { rel ->
                relationships = relationships + rel
                showAddRelation = false
            },
        )
    }
    if (showAddGroup && memberRoles.isNotEmpty()) {
        AddWorldGroupDialog(
            memberRoles = memberRoles,
            existing = groups,
            onDismiss = { showAddGroup = false },
            onAdd = { grp ->
                groups = groups + grp
                showAddGroup = false
            },
        )
    }
    if (confirmDelete && world != null) {
        LumaAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(tr("删除此世界观？", "Delete this story world?")) },
            text = { Text(tr("世界设定会移除，角色和原有聊天会保留。", "The world setting will be removed. Characters and existing chats will remain.")) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    saveChange { repository.delete(identityId, world.setting.id) }
                }) { Text(stringResource(R.string.cloud_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun AddWorldRelationDialog(
    memberRoles: List<Role>,
    existing: List<WorldRelationship>,
    onDismiss: () -> Unit,
    onAdd: (WorldRelationship) -> Unit,
) {
    var sourceId by remember(memberRoles) { mutableStateOf(memberRoles.first().id) }
    var targetId by remember(memberRoles) { mutableStateOf(memberRoles.getOrNull(1)?.id ?: memberRoles.first().id) }
    var kind by remember { mutableStateOf(WorldRelationshipKind.FRIEND) }
    var customLabel by remember { mutableStateOf("") }
    var bidirectional by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }
    val memberIds = remember(memberRoles) { memberRoles.map { it.id }.toSet() }

    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("添加角色关系", "Add Relationship")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("发起角色", "Source character"), style = Luma.type.caption, color = Luma.colors.textSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    memberRoles.forEach { role ->
                        LumaChip(text = role.name, selected = sourceId == role.id, onClick = { sourceId = role.id; validationError = null })
                    }
                }
                Text(tr("目标角色", "Target character"), style = Luma.type.caption, color = Luma.colors.textSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    memberRoles.forEach { role ->
                        LumaChip(text = role.name, selected = targetId == role.id, onClick = { targetId = role.id; validationError = null })
                    }
                }
                Text(tr("关系类型", "Relationship type"), style = Luma.type.caption, color = Luma.colors.textSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WorldRelationshipKind.entries.forEach { option ->
                        LumaChip(text = option.title, selected = kind == option, onClick = { kind = option; validationError = null })
                    }
                }
                if (kind == WorldRelationshipKind.CUSTOM) {
                    LumaTextField(
                        value = customLabel,
                        onValueChange = { customLabel = it.take(24); validationError = null },
                        placeholder = tr("填写自定义关系名（如：青梅竹马）", "Custom label (e.g. Childhood friends)"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(tr("双方互认（双向关系）", "Mutual (bidirectional)"), style = Luma.type.caption, color = Luma.colors.textPrimary)
                    LumaSwitch(checked = bidirectional, onCheckedChange = { bidirectional = it; validationError = null })
                }
                LumaTextField(
                    value = note,
                    onValueChange = { note = it.take(300) },
                    placeholder = tr("关系备注（可选，例如：曾并肩作战但有隔阂）", "Note (optional, e.g. Former allies with lingering tension)"),
                )
                validationError?.let {
                    Text(it, style = Luma.type.caption, color = Luma.colors.danger)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val candidate = StoryWorldPolicy.sanitizedRelationship(
                    WorldRelationship(
                        sourceRoleId = sourceId,
                        targetRoleId = targetId,
                        kind = kind,
                        customLabel = customLabel,
                        isBidirectional = bidirectional,
                        note = note,
                    ),
                )
                val err = StoryWorldPolicy.validateRelationship(candidate, memberIds, existing)
                if (err != null) {
                    validationError = err
                } else {
                    onAdd(candidate)
                }
            }) { Text(tr("添加", "Add")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun AddWorldGroupDialog(
    memberRoles: List<Role>,
    existing: List<WorldGroup>,
    onDismiss: () -> Unit,
    onAdd: (WorldGroup) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var dynamics by remember { mutableStateOf("") }
    var pickedIds by remember(memberRoles) { mutableStateOf(memberRoles.take(2).map { it.id }.toSet()) }
    var validationError by remember { mutableStateOf<String?>(null) }
    val memberIds = remember(memberRoles) { memberRoles.map { it.id }.toSet() }

    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("添加世界观群组", "Add World Group")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LumaTextField(
                    value = name,
                    onValueChange = { name = it.take(40); validationError = null },
                    placeholder = tr("群组名称（如：港口调查小队）", "Group name (e.g. Harbor Watch)"),
                )
                LumaTextField(
                    value = summary,
                    onValueChange = { summary = it.take(600) },
                    placeholder = tr("群组背景简介（可选）", "Group summary (optional)"),
                )
                LumaTextField(
                    value = dynamics,
                    onValueChange = { dynamics = it.take(600) },
                    placeholder = tr("群内协作或冲突动态（可选）", "Internal dynamics or tensions (optional)"),
                )
                Text(tr("选择成员", "Select members"), style = Luma.type.caption, color = Luma.colors.textSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    memberRoles.forEach { role ->
                        val isIn = role.id in pickedIds
                        LumaChip(
                            text = role.name,
                            selected = isIn,
                            onClick = {
                                pickedIds = if (isIn) pickedIds - role.id else pickedIds + role.id
                                validationError = null
                            },
                        )
                    }
                }
                validationError?.let {
                    Text(it, style = Luma.type.caption, color = Luma.colors.danger)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val candidate = StoryWorldPolicy.sanitizedGroup(
                    WorldGroup(
                        name = name,
                        summary = summary,
                        members = pickedIds.map { WorldGroupMember(it) },
                        internalDynamics = dynamics,
                    ),
                )
                val err = StoryWorldPolicy.validateGroup(candidate, memberIds, existing)
                if (err != null) {
                    validationError = err
                } else {
                    onAdd(candidate)
                }
            }) { Text(tr("添加", "Add")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
fun WhispersScreen(
    repository: MomentRepository,
    identityId: Long,
    role: Role,
    cloudEnabled: Boolean,
    onBack: () -> Unit,
) {
    val whisperFlow = remember(repository, identityId, role.id) { repository.observeWhispers(identityId, role.id) }
    val whispers by whisperFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var generating by remember { mutableStateOf(false) }
    var deletingId by remember { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    LumaPageScaffold(
        title = stringResource(R.string.chat_whispers),
        onBack = onBack,
        subtitle = role.name,
        modifier = Modifier.testTag("whispers-page"),
    ) {
        LumaCard {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                Text(tr("只给当前身份看的角色私语", "Private notes visible only to your current identity"), style = Luma.type.cardTitle, color = Luma.colors.textPrimary)
                Text(
                    if (cloudEnabled) tr("悄悄话由此角色配置的云端模型生成。", "Generated using this character's cloud model.")
                    else tr("悄悄话由本地模型生成。", "Generated using the local model."),
                    style = Luma.type.caption,
                    color = Luma.colors.textSecondary,
                )
                LumaButton(
                    text = if (generating) tr("角色正在写…", "Writing…") else tr("让角色写一条", "Generate a whisper"),
                    onClick = {
                        generating = true
                        error = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { repository.generateWhisper(identityId, role.id) }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = failure.message ?: AppLanguage.tr("生成失败，请重试。", "Generation failed. Please try again.")
                            } finally {
                                generating = false
                            }
                        }
                    },
                    enabled = !generating,
                    loading = generating,
                )
                error?.let { Text(it, color = Luma.colors.danger) }
            }
        }
        if (whispers.isEmpty() && !generating) Text(tr("还没有悄悄话。", "No whispers yet."), color = Luma.colors.textSecondary)
        whispers.forEach { whisper ->
            LumaCard {
                Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(role.name, style = Luma.type.rowLabel, color = Luma.colors.textPrimary)
                            Text(formatRelativeTime(whisper.createdAt), style = Luma.type.caption, color = Luma.colors.textSecondary)
                        }
                        LumaHeaderAction(IosIcons.Trash, tr("删除悄悄话", "Delete whisper")) { deletingId = whisper.id }
                    }
                    Text(whisper.content, style = Luma.type.body, color = Luma.colors.textPrimary)
                }
            }
        }
    }
    deletingId?.let { id ->
        LumaAlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text(tr("删除这条悄悄话？", "Delete this whisper?")) },
            confirmButton = {
                TextButton(onClick = {
                    deletingId = null
                    scope.launch {
                        try {
                            repository.deleteWhisper(identityId, role.id, id)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: AppLanguage.tr("删除失败，请重试。", "Failed to delete. Please try again.")
                        }
                    }
                }) { Text(stringResource(R.string.cloud_delete)) }
            },
            dismissButton = { TextButton(onClick = { deletingId = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private data class ReadingCard(
    val titleZh: String,
    val meaningZh: String,
    val titleEn: String,
    val meaningEn: String,
)

private val readingDeck = listOf(
    ReadingCard("愚者", "给新事物一点空间。可以先从代价最小的一步开始。", "The Fool", "Make room for something new. Start with the smallest low-cost step."),
    ReadingCard("魔术师", "盘点已经掌握的资源，用手边的工具做一个小尝试。", "The Magician", "Take stock of what you already have and run a small experiment with the tools at hand."),
    ReadingCard("女祭司", "把直觉写下来，再区分哪些是感受，哪些是已有事实。", "The High Priestess", "Write down your intuition, then separate feelings from established facts."),
    ReadingCard("皇后", "给需要照料的事情安排一点时间，也给自己留出余地。", "The Empress", "Set aside time for what needs care, and leave breathing room for yourself."),
    ReadingCard("皇帝", "确定一条清楚的边界，或给眼前的任务定一个顺序。", "The Emperor", "Define one clear boundary or set a firm order for the tasks in front of you."),
    ReadingCard("教皇", "向有经验的人了解做法，再选适合自己的部分。", "The Hierophant", "Learn from someone experienced, then keep the parts that truly fit you."),
    ReadingCard("恋人", "先想清自己最重视什么，再看哪个选择与它更一致。", "The Lovers", "Clarify what matters most to you first, then see which choice aligns with it."),
    ReadingCard("战车", "方向比速度重要。把注意力收回到一件能完成的事上。", "The Chariot", "Direction matters more than speed. Focus on one concrete thing you can finish."),
    ReadingCard("力量", "遇到阻力时，试试用耐心和具体的小行动来推进。", "Strength", "When facing resistance, move forward with patience and small concrete actions."),
    ReadingCard("隐者", "留一点独处时间，把心里最难回答的那个问题写出来。", "The Hermit", "Take some quiet time alone and write down the hardest question on your mind."),
    ReadingCard("命运之轮", "区分你能影响的事和正在变化的外部条件。", "Wheel of Fortune", "Separate what you can influence from external conditions already shifting."),
    ReadingCard("正义", "在做决定前核对事实，也考虑每个选择的后果。", "Justice", "Check the facts before deciding and weigh the consequences of each option."),
    ReadingCard("倒吊人", "暂时退一步，试着从另一个人的视角看眼前的问题。", "The Hanged Man", "Step back briefly and look at the problem from someone else's perspective."),
    ReadingCard("死神", "想想哪个已经走完的阶段，可以让它有一个清楚的收尾。", "Death", "Notice which chapter has run its course and give it a clean closing."),
    ReadingCard("节制", "找一个能长期坚持的节奏，把过满的日程减一项。", "Temperance", "Find a sustainable rhythm and trim one item from an overloaded schedule."),
    ReadingCard("恶魔", "留意反复消耗你的习惯，先换一个更容易做到的动作。", "The Devil", "Notice habits that drain you repeatedly, and swap in one easier alternative."),
    ReadingCard("高塔", "检查原先的假设。意外发生时，先处理最紧要的事。", "The Tower", "Re-examine old assumptions. When surprises hit, handle what's most urgent first."),
    ReadingCard("星星", "把注意力放回仍有希望和可以逐步恢复的地方。", "The Star", "Bring your focus back to where hope and steady recovery still live."),
    ReadingCard("月亮", "给不确定的信息做个记号，等弄清楚再下结论。", "The Moon", "Flag what is still uncertain and wait for clarity before drawing conclusions."),
    ReadingCard("太阳", "确认一件确实顺利的事，看看它成功用了什么方法。", "The Sun", "Notice one thing going well and study what made it work."),
    ReadingCard("审判", "回顾已经发生的变化，决定你愿意为哪一步负责。", "Judgement", "Reflect on how things have changed and choose the next step you'll own."),
    ReadingCard("世界", "为已经完成的事情画个句号，想好下一段从哪里开始。", "The World", "Celebrate what is complete and decide where your next chapter begins."),
)

@Composable
fun DivinationScreen(onBack: () -> Unit) {
    var topic by rememberSaveable { mutableStateOf("") }
    var result by rememberSaveable { mutableStateOf(intArrayOf()) }
    var drawnTopic by rememberSaveable { mutableStateOf("") }
    val positions = listOf(tr("现状", "Present"), tr("提醒", "Insight"), tr("行动", "Action"))
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    LumaPageScaffold(
        title = stringResource(R.string.divination),
        onBack = onBack,
        modifier = Modifier.testTag("divination-page"),
    ) {
        LumaCard {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.m)) {
                Text(tr("三张牌", "Three-Card Draw"), style = Luma.type.cardTitle, color = Luma.colors.textPrimary)
                Text(tr("在本机随机抽取三张塔罗牌，供娱乐和自我反思。", "Draw three random tarot cards locally for fun and self-reflection."), color = Luma.colors.textSecondary)
                LumaTextField(topic, { topic = it.take(80) }, label = tr("想聊的话题（可选）", "Topic (optional)"))
                LumaButton(
                    text = if (result.isEmpty()) tr("抽三张牌", "Draw 3 Cards") else tr("重新抽牌", "Draw Again"),
                    onClick = {
                        drawnTopic = topic.trim()
                        result = readingDeck.indices.shuffled().take(positions.size).toIntArray()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (drawnTopic.isNotBlank()) Text(drawnTopic, style = Luma.type.sectionTitle, color = Luma.colors.textPrimary)
        result.forEachIndexed { position, index ->
            val card = readingDeck[index]
            LumaCard {
                Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                    Text(positions[position], style = Luma.type.caption, color = Luma.colors.accent)
                    Text(tr(card.titleZh, card.titleEn), style = Luma.type.cardTitle, color = Luma.colors.textPrimary)
                    Text(tr(card.meaningZh, card.meaningEn), style = Luma.type.body, color = Luma.colors.textSecondary)
                }
            }
        }
    }
}
