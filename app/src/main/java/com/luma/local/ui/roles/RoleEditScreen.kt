package com.luma.local.ui.roles

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaDropdownMenu
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.components.lumaChrome
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.tr

/**
 * 角色详情/编辑页，结构与 iOS `PersonaEditor` 对齐：
 * 角色名 → 开场白 → 角色照片 → 简介 → 提示词预设 → 人物设定 → 角色专属模型 → 语音通话音色 → 角色生活。
 *
 * 角色设定和模型推理参数完全分开保存——这里只决定"他是谁"，模型参数在模型设置页。
 */
@Composable
fun RoleEditScreen(
    vm: RoleEditViewModel,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
    onOpenPresets: () -> Unit = {},
    onOpenVoiceSettings: (Long) -> Unit = {},
    onOpenVirtualPhone: (Long) -> Unit = {},
) {
    val role by vm.role.collectAsStateWithLifecycle()
    val presets by vm.presets.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val colors = Luma.colors
    val type = Luma.type

    LaunchedEffect(notice) {
        notice?.let { snackbar.showSnackbar(it); vm.consumeNotice() }
    }

    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 角色头像可能在应用重启后仍需可读，尝试申请持久化读权限。
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        vm.update { it.copy(avatarUri = uri.toString()) }
    }

    val current = role
    val save: () -> Unit = {
        if (!busy) vm.save(onSaved)
    }

    LumaPageScaffold(
        title = if ((current?.id ?: 0L) > 0L) tr("编辑角色", "Edit Character") else tr("新建角色", "New Character"),
        onBack = onBack,
        snackbarHostState = snackbar,
        headerActions = {
            LumaHeaderAction(IosIcons.Check, tr("保存", "Save"), onClick = save)
        },
    ) {
        if (current == null) {
            Text(text = tr("正在读取角色…", "Loading character…"), style = type.body, color = colors.textSecondary)
            return@LumaPageScaffold
        }

        // ---------- 角色名 ----------
        LumaTextField(
            value = current.name,
            onValueChange = { text -> vm.update { it.copy(name = text.take(48)) } },
            label = tr("角色名", "Character name"),
            placeholder = tr("例如：林知夏", "e.g. Clara Lin"),
        )

        // ---------- 开场白 ----------
        LumaSectionHeader(title = tr("开场白", "Opening line"))
        MultiField(
            label = tr("新对话中的第一句话", "First line in a new chat"),
            placeholder = tr("进入没有消息的新对话时，角色主动说的开场白；留空则不打招呼。", "Opening message for a new empty chat. Leave blank to skip."),
            value = current.greeting,
            onChange = { vm.update { role -> role.copy(greeting = it) } },
            minLines = 2,
        )

        // ---------- 角色照片 ----------
        LumaSectionHeader(title = tr("角色照片", "Character photo"))
        LumaCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoleAvatar(avatarUri = current.avatarUri, name = current.name, size = 72.dp)
                Spacer(Modifier.width(LumaSpace.l))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = tr("角色头像", "Avatar"), style = type.rowLabel, color = colors.textPrimary)
                    Spacer(Modifier.height(LumaSpace.s))
                    Row(horizontalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                        LumaChip(
                            text = tr("选择照片", "Choose photo"),
                            leadingIcon = IosIcons.Photo,
                            onClick = { avatarPicker.launch(arrayOf("image/*")) },
                        )
                        if (current.avatarUri.isNotBlank()) {
                            LumaChip(
                                text = tr("移除照片", "Remove photo"),
                                onClick = { vm.update { it.copy(avatarUri = "") } },
                            )
                        }
                    }
                }
            }
        }

        // ---------- 简介 ----------
        LumaSectionHeader(title = tr("简介", "Bio"))
        LumaTextField(
            value = current.bio,
            onValueChange = { text -> vm.update { it.copy(bio = text) } },
            label = tr("一句话介绍这个角色", "One-line introduction"),
            placeholder = tr("会显示在角色列表与详情页", "Shown in the role list and details"),
            singleLine = false,
            minLines = 1,
            maxLines = 3,
        )

        // ---------- 提示词预设 ----------
        LumaSectionHeader(title = tr("提示词预设", "Prompt preset"))
        val noPresetLabel = tr("不使用预设", "No preset")
        SelectorField(
            label = tr("提示词预设", "Prompt preset"),
            value = presets.firstOrNull { it.id == current.promptPresetId }?.title ?: noPresetLabel,
            onPick = { id -> vm.update { it.copy(promptPresetId = id) } },
            options = buildList {
                add(SelectorOption(0L, noPresetLabel))
                presets.forEach { add(SelectorOption(it.id, it.title)) }
            },
            selectedId = current.promptPresetId,
        )
        TextButton(onClick = onOpenPresets) {
            Text(tr("管理预设", "Manage presets"), color = colors.accent)
        }
        Text(
            text = tr(
                "预设会拼接在角色设定之前，支持 {{char}} 与 {{user}} 占位符；角色只保存所选预设，不复制文案。",
                "Presets are prepended to the character profile and support {{char}} and {{user}}. Only the selection is saved.",
            ),
            style = type.caption,
            color = colors.textSecondary,
        )

        // ---------- 人物设定 ----------
        LumaSectionHeader(title = tr("人物设定", "Character profile"))
        MultiField(
            label = tr("人物背景", "Background"),
            placeholder = tr("成长经历、身份、所处环境…", "Upbringing, identity, environment…"),
            value = current.background,
            onChange = { vm.update { role -> role.copy(background = it) } },
        )
        MultiField(
            label = tr("性格", "Personality"),
            placeholder = tr("外向还是沉默、在意什么、害怕什么…", "Outgoing or quiet, what they care about or fear…"),
            value = current.personality,
            onChange = { vm.update { role -> role.copy(personality = it) } },
        )
        MultiField(
            label = tr("语言风格", "Speaking style"),
            placeholder = tr("口头禅、句子长短、是否使用表情…", "Catchphrases, sentence length, emoji habits…"),
            value = current.languageStyle,
            onChange = { vm.update { role -> role.copy(languageStyle = it) } },
        )
        MultiField(
            label = tr("人物关系", "Relationships"),
            placeholder = tr("与用户的关系、与其他角色的关系…", "Relationship with you and other characters…"),
            value = current.relationships,
            onChange = { vm.update { role -> role.copy(relationships = it) } },
        )
        MultiField(
            label = tr("世界观", "Worldview"),
            placeholder = tr("所处时代、地点、规则…（可选）", "Era, setting, rules… (optional)"),
            value = current.worldview,
            onChange = { vm.update { role -> role.copy(worldview = it) } },
        )
        MultiField(
            label = tr("补充设定", "Additional instructions"),
            placeholder = tr("追加在角色设定之后的补充规则（可选）", "Additional rules appended after the character profile (optional)"),
            value = current.systemPrompt,
            onChange = { vm.update { role -> role.copy(systemPrompt = it) } },
            minLines = 4,
        )
        MultiField(
            label = tr("角色记忆", "Character memory"),
            placeholder = tr("希望角色始终记得的事，例如「用户怕冷」", "Facts the character should always remember, e.g. \"User dislikes cold weather\""),
            value = current.memory,
            onChange = { vm.update { role -> role.copy(memory = it) } },
            minLines = 3,
        )

        // ---------- 角色专属模型 ----------
        LumaSectionHeader(title = tr("角色专属模型", "Character model"))
        RoleModelSelector(
            role = current, models = models, settings = settings, busy = busy,
            onSelect = vm::selectModel, onSaveProfile = vm::saveCloudProfile,
        )

        // ---------- 语音通话音色 ----------
        if (current.id > 0L) {
            LumaSectionHeader(title = tr("语音通话音色", "Call voice"))
            LumaCard(padding = PaddingValues(0.dp)) {
                LumaRow(
                    title = tr("通话音色定制", "Custom call voice"),
                    icon = IosIcons.Phone,
                    chevron = true,
                    onClick = { onOpenVoiceSettings(current.id) },
                )
            }
        }

        // ---------- 角色生活 ----------
        // 竞赛版隐藏「TA 的手机」入口（Edition.virtualPhoneEnabled），虚拟手机仓库与页面保留。
        if (current.id > 0L && com.luma.local.domain.Edition.virtualPhoneEnabled) {
            LumaSectionHeader(title = tr("角色生活", "Character life"))
            LumaCard(padding = PaddingValues(0.dp)) {
                LumaRow(
                    title = tr("TA 的手机", "Their phone"),
                    icon = IosIcons.Phone,
                    chevron = true,
                    onClick = { onOpenVirtualPhone(current.id) },
                )
            }
        }
    }
}

/** 多行文本字段（走 LumaTextField 令牌外观）。 */
@Composable
private fun MultiField(
    label: String,
    placeholder: String,
    value: String,
    onChange: (String) -> Unit,
    minLines: Int = 3,
) {
    LumaTextField(
        value = value,
        onValueChange = onChange,
        label = label,
        placeholder = placeholder,
        singleLine = false,
        minLines = minLines,
        maxLines = 12,
    )
}

private data class SelectorOption(val id: Long, val label: String)

/** 下拉选择字段：静态玻璃 + 1.5dp 内描边，与 LumaTextField 同构。 */
@Composable
private fun SelectorField(
    label: String,
    value: String,
    options: List<SelectorOption>,
    selectedId: Long,
    onPick: (Long) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val colors = Luma.colors
    val type = Luma.type
    Column {
        Text(text = label, style = type.overline, color = colors.textSecondary)
        Spacer(Modifier.height(LumaSpace.xs))
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .lumaChrome(LumaRadius.field, tintOpacity = 0.88f)
                    .clickable { open = true }
                    .padding(horizontal = LumaSpace.m, vertical = LumaSpace.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = value,
                    style = type.rowLabel,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = IosIcons.ChevronDown,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
            LumaDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = option.label,
                                style = type.rowLabel,
                                color = colors.textPrimary,
                                fontWeight = if (option.id == selectedId) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        onClick = {
                            open = false
                            onPick(option.id)
                        },
                    )
                }
            }
        }
    }
}
