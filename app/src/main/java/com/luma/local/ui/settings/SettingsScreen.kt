package com.luma.local.ui.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import com.luma.local.ui.components.LumaAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.BuildConfig
import com.luma.local.R
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.CloudSettings
import com.luma.local.domain.ColorStyle
import com.luma.local.domain.ThemePreference
import com.luma.local.inference.BackendKind
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.ui.components.*
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaElevation
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import java.util.Locale

enum class SettingsSection { Overview, Local, Cloud, Appearance, Voice, Checks, Data, Competition, CompetitionDemo }

/**
 * 设置页。
 *
 * 视觉：v0.9.4 统一设计系统（`LumaPageScaffold` + `LumaCard` + `LumaRow`）。
 * 红线 R1：本页可能作为 Home 壳的嵌入页显示，**不得**自建 `LiquidGlassScene` /
 * `glassPageSource`，也不得读取 `LocalLiquidGlass.current!!`。
 */
@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    runtime: ModelRuntimeState,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
    onClearAllChats: () -> Unit,
    initialSection: SettingsSection = SettingsSection.Overview,
    onFreshCloudChat: () -> Unit = {},
    embedded: Boolean = false,
    onCheckModel: (Long) -> Unit = {},
    onOpenMembership: () -> Unit = {},
    onOpenCloudEditor: (String) -> Unit = {},
    onOpenSection: ((SettingsSection) -> Unit)? = null,
) {
    val identity by vm.activeIdentity.collectAsStateWithLifecycle()
    val allModels by vm.models.collectAsStateWithLifecycle()
    val checks by vm.modelChecks.collectAsStateWithLifecycle()
    val checking by vm.modelChecking.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val selectedModel by vm.selectedModel.collectAsStateWithLifecycle()
    var page by rememberSaveable(initialSection) { mutableStateOf(initialSection) }
    val activeSection = if (onOpenSection != null) initialSection else page
    val openSection: (SettingsSection) -> Unit = { target ->
        if (onOpenSection != null) onOpenSection(target) else page = target
    }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmClearMoments by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> if (uri != null) vm.exportMoments(uri) }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.importMoments(uri) }
    val fullExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> if (uri != null) vm.exportFullBackup(uri) }
    val fullImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.previewFullBackup(uri) }
    val pendingImport by vm.pendingImport.collectAsStateWithLifecycle()
    val dataMessage by vm.dataMessage.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }
    LaunchedEffect(dataMessage) {
        dataMessage?.let {
            snackbarHost.showSnackbar(it)
            vm.clearDataMessage()
        }
    }
    val goBack: () -> Unit = {
        if (onOpenSection != null || page == initialSection) {
            onBack()
        } else {
            page = when (page) {
                SettingsSection.Checks -> SettingsSection.Local
                else -> SettingsSection.Overview
            }
        }
    }
    // 仅在独立本地子页切换时拦截；路由级返回交由 LumaRoot 的 PredictiveBackHandler 处理。
    BackHandler(enabled = onOpenSection == null && page != initialSection, onBack = goBack)

    val title = when (activeSection) {
        SettingsSection.Overview -> stringResource(R.string.nav_settings)
        SettingsSection.Local -> stringResource(R.string.settings_local_models)
        SettingsSection.Cloud -> stringResource(R.string.settings_cloud_models)
        SettingsSection.Appearance -> stringResource(R.string.settings_appearance)
        SettingsSection.Data -> stringResource(R.string.settings_identity_data)
        SettingsSection.Voice -> stringResource(R.string.settings_voice_models)
        SettingsSection.Checks -> stringResource(R.string.settings_capability_checks)
        SettingsSection.Competition -> tr("竞赛功能", "Competition")
        SettingsSection.CompetitionDemo -> tr("三场景演示", "Three-scenario demo")
    }

    LumaPageScaffold(
        title = title,
        onBack = goBack,
        modifier = Modifier.testTag("settings-page"),
        embedded = embedded,
        snackbarHostState = snackbarHost,
        verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap),
    ) {
        when (activeSection) {
            SettingsSection.Overview -> {
                LumaSectionHeader(tr("聊天", "Chat"))
                SettingsGroupCard {
                    LumaRow(
                        title = tr("显示模型思考内容", "Show model thinking"),
                        subtitle = tr("展示 DeepSeek / Claude 等模型返回的思考过程与摘要", "Display reasoning and thinking summaries from DeepSeek, Claude and other models"),
                        trailing = {
                            LumaSwitch(
                                checked = settings.showProviderThinking,
                                onCheckedChange = vm::setShowProviderThinking,
                            )
                        },
                        onClick = { vm.setShowProviderThinking(!settings.showProviderThinking) },
                    )
                }
                LanguageCard()
                LumaSectionHeader(tr("隐私", "Privacy"))
                SettingsGroupCard {
                    LumaRow(
                        title = tr("虚拟手机使用云端模型", "Virtual phone may use the cloud"),
                        subtitle = tr(
                            "默认关闭：短信、备忘、日记、心愿、手机 AI 等虚拟手机语境只在本机生成，绝不发往云端",
                            "Off by default: virtual-phone context (SMS, notes, diary, wishes, phone AI) stays on-device and never goes to the cloud",
                        ),
                        trailing = {
                            LumaSwitch(
                                checked = settings.privacy.allowVirtualPhoneCloud,
                                onCheckedChange = vm::setVirtualPhoneCloudAllowed,
                            )
                        },
                        onClick = {
                            vm.setVirtualPhoneCloudAllowed(!settings.privacy.allowVirtualPhoneCloud)
                        },
                    )
                }
                if (com.luma.local.domain.Edition.competition) {
                    LumaSectionHeader(tr("挑战杯 2027", "Challenge Cup 2027"))
                    SettingsGroupCard {
                        LumaRow(
                            title = tr("端云协同 · 隐私保护 · 智能体", "Edge-cloud · Privacy · Agents"),
                            subtitle = if (settings.edgeCloud.enabled) {
                                tr("已开启 · ${settings.edgeCloud.mode.labelZh}", "On · ${settings.edgeCloud.mode.labelEn}")
                            } else {
                                tr("未开启，当前沿用原版行为", "Off; original behaviour")
                            },
                            icon = IosIcons.Shield,
                            chevron = true,
                            onClick = { openSection(SettingsSection.Competition) },
                        )
                        LumaDivider()
                        LumaRow(
                            title = tr("三场景演示", "Three-scenario demo"),
                            subtitle = tr("离线本地 · 联网云端 · 敏感拦截（模拟演示）", "Offline local · online cloud · sensitive block (simulated)"),
                            icon = IosIcons.Transfer,
                            chevron = true,
                            onClick = { openSection(SettingsSection.CompetitionDemo) },
                        )
                    }
                }
                LumaSectionHeader(tr("模型与设置", "Models"))
                SettingsGroupCard {
                    LumaRow(
                        title = stringResource(R.string.settings_local_models),
                        subtitle = selectedModel?.displayName
                            ?: stringResource(R.string.settings_local_models_sub),
                        icon = IosIcons.Models,
                        chevron = true,
                        onClick = { openSection(SettingsSection.Local) },
                    )
                    LumaDivider()
                    LumaRow(
                        title = stringResource(R.string.settings_cloud_models),
                        subtitle = if (settings.cloud.enabled && settings.cloud.isConfigured) {
                            settings.cloud.statusLabel
                        } else {
                            stringResource(R.string.settings_cloud_models_sub)
                        },
                        icon = IosIcons.Cloud,
                        chevron = true,
                        onClick = { openSection(SettingsSection.Cloud) },
                    )
                }
                SettingsGroupCard {
                    LumaRow(
                        title = stringResource(R.string.settings_appearance),
                        subtitle = stringResource(R.string.settings_appearance_sub),
                        icon = IosIcons.Sliders,
                        chevron = true,
                        onClick = { openSection(SettingsSection.Appearance) },
                    )
                    LumaDivider()
                    LumaRow(
                        title = stringResource(R.string.settings_voice_models),
                        subtitle = stringResource(R.string.settings_voice_models_sub),
                        icon = IosIcons.Doc,
                        chevron = true,
                        onClick = { openSection(SettingsSection.Voice) },
                    )
                    LumaDivider()
                    LumaRow(
                        title = stringResource(R.string.settings_data_backup),
                        subtitle = stringResource(
                            R.string.settings_identity_data_for,
                            if (identity.name == "我" || identity.name == "Me") stringResource(R.string.my_default_name) else identity.name,
                        ),
                        icon = IosIcons.Shield,
                        chevron = true,
                        onClick = { openSection(SettingsSection.Data) },
                    )
                }
                LumaSectionHeader(tr("互动", "Interactions"))
                SettingsGroupCard {
                    LumaRow(
                        title = tr("显示首页占卜入口", "Show tarot on chats home"),
                        subtitle = tr("在「信息」顶栏左上角显示占卜快捷按钮", "Show the tarot shortcut button in the top-left of Messages"),
                        trailing = {
                            LumaSwitch(
                                checked = settings.showHomeDivination,
                                onCheckedChange = vm::setShowHomeDivination,
                            )
                        },
                        onClick = { vm.setShowHomeDivination(!settings.showHomeDivination) },
                    )
                    LumaDivider()
                    LumaRow(
                        title = tr("启用快捷回复建议", "Enable quick reply suggestions"),
                        subtitle = tr("点按建议填入输入框供修改，不自动发送", "Tapping a suggestion fills the draft for editing without auto-sending"),
                        trailing = {
                            LumaSwitch(
                                checked = settings.replyAssistEnabled,
                                onCheckedChange = vm::setReplyAssistEnabled,
                            )
                        },
                        onClick = { vm.setReplyAssistEnabled(!settings.replyAssistEnabled) },
                    )
                    LumaDivider()
                    LumaRow(
                        title = tr("启用「续火花」互动", "Enable \"Daily Spark\""),
                        subtitle = tr("在聊天 + 菜单中开启每日火花与脑控火花", "Enable daily spark and mind-guided spark in the chat + menu"),
                        trailing = {
                            LumaSwitch(
                                checked = settings.sparkEnabled,
                                onCheckedChange = vm::setSparkEnabled,
                            )
                        },
                        onClick = { vm.setSparkEnabled(!settings.sparkEnabled) },
                    )
                    LumaDivider()
                    LumaRow(
                        title = tr("思维连接默认轮数", "Default thought link turns"),
                        subtitle = tr("当前：${settings.defaultThoughtLinkTurns} 轮（1～10 轮）", "Current: ${settings.defaultThoughtLinkTurns} turns (1–10)"),
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LumaChip(
                                    text = "−",
                                    selected = false,
                                    onClick = { vm.setDefaultThoughtLinkTurns(settings.defaultThoughtLinkTurns - 1) },
                                )
                                LumaChip(
                                    text = "+",
                                    selected = false,
                                    onClick = { vm.setDefaultThoughtLinkTurns(settings.defaultThoughtLinkTurns + 1) },
                                )
                            }
                        },
                    )
                    LumaDivider()
                    LumaRow(
                        title = tr("朋友圈角色自动点赞", "Auto role likes on Moments"),
                        subtitle = if (settings.autoRoleLikesEnabled) {
                            tr("发布动态后最多 ${settings.autoRoleLikesMax} 个角色自动点赞", "Up to ${settings.autoRoleLikesMax} roles automatically like new posts")
                        } else {
                            tr("已关闭", "Off")
                        },
                        trailing = {
                            LumaSwitch(
                                checked = settings.autoRoleLikesEnabled,
                                onCheckedChange = vm::setAutoRoleLikesEnabled,
                            )
                        },
                        onClick = { vm.setAutoRoleLikesEnabled(!settings.autoRoleLikesEnabled) },
                    )
                    if (settings.autoRoleLikesEnabled) {
                        LumaDivider()
                        LumaRow(
                            title = tr("单条最多点赞角色数", "Max auto-likes per post"),
                            subtitle = tr("上限 ${settings.autoRoleLikesMax} 个（1～6）", "Up to ${settings.autoRoleLikesMax} roles (1–6)"),
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LumaChip(
                                        text = "−",
                                        selected = false,
                                        onClick = { vm.setAutoRoleLikesMax(settings.autoRoleLikesMax - 1) },
                                    )
                                    LumaChip(
                                        text = "+",
                                        selected = false,
                                        onClick = { vm.setAutoRoleLikesMax(settings.autoRoleLikesMax + 1) },
                                    )
                                }
                            },
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.settings_shared_config_note),
                    style = Luma.type.caption,
                    color = Luma.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = LumaSpace.xs),
                )
            }

            SettingsSection.Local -> {
                LumaCard {
                    LumaSectionHeader(
                        title = stringResource(R.string.settings_local_models),
                        icon = IosIcons.Models,
                        subtitle = run {
                            val name = selectedModel?.displayName
                                ?: stringResource(R.string.no_model_selected)
                            val backend = (runtime as? ModelRuntimeState.Ready)?.backend
                            val backendLabel = when (backend) {
                                BackendKind.GPU -> " · GPU"
                                BackendKind.CPU -> " · CPU"
                                null -> ""
                            }
                            "$name$backendLabel"
                        },
                    )
                    Spacer(Modifier.height(LumaSpace.m))
                    LumaRow(
                        title = stringResource(R.string.menu_models),
                        subtitle = stringResource(R.string.settings_manage_models_sub),
                        chevron = true,
                        onClick = onOpenModels,
                    )
                }

                LumaCard {
                    LumaSectionHeader(
                        title = stringResource(R.string.about),
                        icon = IosIcons.Info,
                        subtitle = stringResource(R.string.about_subtitle),
                    )
                    Spacer(Modifier.height(LumaSpace.xs))
                    AboutRow(
                        label = stringResource(R.string.about_version),
                        // `about_build` 自带括号并含 %1$s，外层不再手写括号，也不加空格
                        //（v0.9.4 修复：`0.9.4 （构建 …）` 里那个半角空格是多余的）。
                        value = BuildConfig.VERSION_NAME +
                            stringResource(R.string.about_build, BuildConfig.BUILD_TIME),
                    )
                    AboutRow(
                        label = stringResource(R.string.about_engine),
                        value = "Google LiteRT-LM / llama.cpp",
                    )
                    AboutRow(
                        label = stringResource(R.string.about_network),
                        value = stringResource(R.string.about_network_value),
                    )
                    AboutRow(
                        label = stringResource(R.string.about_privacy),
                        value = if (settings.cloud.enabled) {
                            stringResource(R.string.about_privacy_cloud)
                        } else {
                            stringResource(R.string.about_privacy_local)
                        },
                    )
                }

                SettingsGroupCard {
                    LumaRow(
                        title = stringResource(R.string.settings_capability_checks),
                        subtitle = stringResource(R.string.settings_capability_checks_sub),
                        icon = IosIcons.Sparkle,
                        chevron = true,
                        onClick = { openSection(SettingsSection.Checks) },
                    )
                }
            }

            SettingsSection.Checks -> {
                LumaCard {
                    Text(
                        text = stringResource(R.string.checks_title),
                        style = Luma.type.cardTitle,
                        color = Luma.colors.textPrimary,
                    )
                    Text(
                        text = stringResource(R.string.checks_intro),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                        lineHeight = 22.sp,
                        modifier = Modifier.padding(top = LumaSpace.s),
                    )
                }
                if (allModels.isEmpty()) {
                    SettingsGroupCard {
                        LumaRow(
                            title = stringResource(R.string.add_local_model),
                            subtitle = stringResource(R.string.add_local_model_sub),
                            icon = IosIcons.Models,
                            chevron = true,
                            onClick = onOpenModels,
                        )
                    }
                }
                allModels.forEach { model ->
                    val result = checks.firstOrNull { it.modelId == model.id }
                    LumaCard {
                        Text(
                            text = model.displayName,
                            style = Luma.type.cardTitle,
                            color = Luma.colors.textPrimary,
                        )
                        Text(
                            text = tr("文件格式：已通过导入校验", "File format: passed import check"),
                            style = Luma.type.caption,
                            color = Luma.colors.textSecondary,
                            modifier = Modifier.padding(top = LumaSpace.s),
                        )
                        Text(
                            text = tr("文字与创作：", "Text & writing: ") + when (result?.status) {
                                "passed" -> tr("链路通过", "Passed")
                                "running" -> if (checking) tr("正在检查…", "Checking…") else tr("上次检查中断，请重试", "Previous check interrupted — retry")
                                "failed" -> tr("未通过", "Failed")
                                else -> tr("待首次加载自检", "Pending first-load check")
                            },
                            style = Luma.type.body,
                            color = Luma.colors.textPrimary,
                            modifier = Modifier.padding(top = LumaSpace.s),
                        )
                        result?.let {
                            Text(
                                text = it.detail,
                                style = Luma.type.overline,
                                color = Luma.colors.textSecondary,
                                lineHeight = 19.sp,
                                modifier = Modifier.padding(top = LumaSpace.xs),
                            )
                        }
                        Text(
                            text = if (model.supportsVision) {
                                tr(
                                    "读图：模型声明支持，但当前文字接口未接通图像输入，暂不可用",
                                    "Vision: declared by model, but image input is not wired up yet",
                                )
                            } else {
                                tr(
                                    "读图：当前模型未声明支持，且本地接口未接通图像输入",
                                    "Vision: not declared by model, and local image input is not wired up",
                                )
                            },
                            style = Luma.type.caption,
                            color = Luma.colors.textSecondary,
                            lineHeight = 21.sp,
                            modifier = Modifier.padding(top = LumaSpace.s),
                        )
                        Text(
                            text = tr(
                                "生图：当前引擎不支持\n语音识别：普通话模型已内置，英语模型可选下载\n语音合成：由系统 TTS 负责",
                                "Image generation: not supported by current engine\nSpeech recognition: Mandarin bundled, English optional\nSpeech synthesis: handled by system TTS",
                            ),
                            style = Luma.type.caption,
                            color = Luma.colors.textSecondary,
                            lineHeight = 21.sp,
                            modifier = Modifier.padding(top = LumaSpace.s),
                        )
                        if (model.supportsAudio) {
                            Text(
                                text = tr(
                                    "模型包含音频能力声明，当前应用未接通该模型的音频输入。",
                                    "This model declares audio capability, which is not connected yet in the app.",
                                ),
                                style = Luma.type.overline,
                                color = Luma.colors.textSecondary,
                                lineHeight = 19.sp,
                                modifier = Modifier.padding(top = LumaSpace.xs),
                            )
                        }
                        LumaButton(
                            text = if (checking) tr("正在检查…", "Checking…") else tr("加载并重新自检", "Load & re-check"),
                            onClick = { onCheckModel(model.id) },
                            modifier = Modifier.padding(top = LumaSpace.s),
                            style = LumaButtonStyle.Ghost,
                            enabled = !checking,
                        )
                    }
                }
            }

            SettingsSection.Cloud -> {
                CloudConnectionsSection(
                    vm = vm,
                    onAdd = { onOpenCloudEditor("") },
                    onEdit = onOpenCloudEditor,
                    onOpenMembership = onOpenMembership,
                )
            }
            SettingsSection.Appearance -> {
                LumaCard {
                    LumaSectionHeader(
                        title = stringResource(R.string.appearance_theme),
                        icon = IosIcons.Sliders,
                        subtitle = stringResource(R.string.appearance_theme_sub),
                    )
                    Spacer(Modifier.height(LumaSpace.m))
                    LumaSegmented(
                        options = listOf(
                            stringResource(R.string.theme_dark),
                            stringResource(R.string.theme_light),
                            stringResource(R.string.theme_system),
                        ),
                        selectedIndex = when (settings.theme) {
                            ThemePreference.DARK -> 0
                            ThemePreference.LIGHT -> 1
                            ThemePreference.SYSTEM -> 2
                        },
                        onSelect = { index ->
                            vm.setTheme(
                                when (index) {
                                    0 -> ThemePreference.DARK
                                    1 -> ThemePreference.LIGHT
                                    else -> ThemePreference.SYSTEM
                                },
                            )
                        },
                    )
                    Spacer(Modifier.height(LumaSpace.l))
                    Text(
                        text = stringResource(R.string.appearance_color_scheme),
                        style = Luma.type.body,
                        color = Luma.colors.textPrimary,
                    )
                    Spacer(Modifier.height(LumaSpace.s))
                    LumaSegmented(
                        options = listOf(
                            stringResource(R.string.color_luma),
                            stringResource(R.string.color_dynamic),
                        ),
                        selectedIndex = when (settings.colorStyle) {
                            ColorStyle.LUMA -> 0
                            ColorStyle.DYNAMIC -> 1
                        },
                        onSelect = { index ->
                            vm.setColorStyle(
                                if (index == 0) ColorStyle.LUMA else ColorStyle.DYNAMIC,
                            )
                        },
                    )
                    Spacer(Modifier.height(LumaSpace.s))
                    Text(
                        text = if (android.os.Build.VERSION.SDK_INT >= 31) {
                            stringResource(R.string.color_dynamic_hint_ok)
                        } else {
                            stringResource(R.string.color_dynamic_hint_old)
                        },
                        style = Luma.type.overline,
                        color = Luma.colors.textSecondary,
                        lineHeight = 17.sp,
                    )
                    if (settings.colorStyle == ColorStyle.LUMA) {
                        Spacer(Modifier.height(LumaSpace.l))
                        Text(
                            text = tr("强调色", "Accent color"),
                            style = Luma.type.body,
                            color = Luma.colors.textPrimary,
                        )
                        Spacer(Modifier.height(LumaSpace.s))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            com.luma.local.domain.AccentTint.entries.forEach { tint ->
                                val tintLabel = when (tint) {
                                    com.luma.local.domain.AccentTint.BLUE -> tr("海蓝", "Ocean Blue")
                                    com.luma.local.domain.AccentTint.PURPLE -> tr("暮紫", "Dusk Purple")
                                    com.luma.local.domain.AccentTint.TEAL -> tr("青碧", "Teal")
                                    com.luma.local.domain.AccentTint.ORANGE -> tr("暖橙", "Warm Orange")
                                }
                                LumaChip(
                                    text = tintLabel,
                                    selected = settings.accentTint == tint,
                                    onClick = { vm.setAccentTint(tint) },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(LumaSpace.l))
                    Text(
                        text = tr("聊天背景预设", "Chat wallpaper presets"),
                        style = Luma.type.body,
                        color = Luma.colors.textPrimary,
                    )
                    Spacer(Modifier.height(LumaSpace.s))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        com.luma.local.domain.ChatWallpaperStyle.entries.forEach { preset ->
                            val presetLabel = when (preset) {
                                com.luma.local.domain.ChatWallpaperStyle.LUMA -> tr("Luma 晨光", "Luma Dawn")
                                com.luma.local.domain.ChatWallpaperStyle.CLASSIC -> tr("经典纯色", "Classic")
                                com.luma.local.domain.ChatWallpaperStyle.DUSK -> tr("暮紫", "Dusk Purple")
                                com.luma.local.domain.ChatWallpaperStyle.OCEAN -> tr("深海", "Ocean")
                                com.luma.local.domain.ChatWallpaperStyle.SUNSET -> tr("落日", "Sunset")
                                com.luma.local.domain.ChatWallpaperStyle.MEADOW -> tr("青草", "Meadow")
                                com.luma.local.domain.ChatWallpaperStyle.GRAPHITE -> tr("石墨", "Graphite")
                            }
                            LumaChip(
                                text = presetLabel,
                                selected = settings.chatWallpaper == preset,
                                onClick = { vm.setChatWallpaper(preset) },
                            )
                        }
                    }
                }
                LumaCard {
                    Text(
                        text = stringResource(R.string.glass_material_note),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                }
            }

            SettingsSection.Voice -> {
                LumaCard {
                    VoiceModelsSection(vm.voiceModels)
                }
            }

            SettingsSection.Competition -> {
                // 竞赛版专属页面；原版即使通过深链进入也不显示内容。
                if (com.luma.local.domain.Edition.competition) CompetitionPanel(vm, settings)
            }
            SettingsSection.CompetitionDemo -> {
                // 竞赛版专属页面；原版即使通过深链进入也不显示内容。
                if (com.luma.local.domain.Edition.competition) CompetitionDemoPanel()
            }
            SettingsSection.Data -> {
                val dataIdentityName = if (identity.name == "我" || identity.name == "Me") {
                    stringResource(R.string.my_default_name)
                } else {
                    identity.name
                }
                LumaCard {
                    LumaSectionHeader(
                        title = stringResource(R.string.data_chat_history),
                        icon = IosIcons.Trash,
                        subtitle = stringResource(R.string.data_identity_scope, dataIdentityName),
                    )
                    Spacer(Modifier.height(LumaSpace.xs))
                    LumaRow(
                        title = stringResource(R.string.data_clear_chats),
                        icon = IosIcons.Trash,
                        danger = true,
                        onClick = { confirmClear = true },
                    )
                }

                LumaCard {
                    LumaSectionHeader(
                        title = tr("全量备份", "Full backup"),
                        icon = IosIcons.Doc,
                        subtitle = tr("导出/恢复全部数据，不含 API Key", "Export or restore all data (excludes API keys)"),
                    )
                    Spacer(Modifier.height(LumaSpace.xs))
                    LumaRow(
                        title = tr("导出全量备份", "Export full backup"),
                        icon = IosIcons.Download,
                        onClick = { fullExportLauncher.launch("luma_full_backup.zip") },
                    )
                    LumaRow(
                        title = tr("导入全量备份", "Import full backup"),
                        icon = IosIcons.Upload,
                        onClick = { fullImportLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
                    )
                }

                LumaCard {
                    LumaSectionHeader(
                        title = stringResource(R.string.data_moments),
                        icon = IosIcons.Doc,
                        subtitle = stringResource(R.string.data_moments_sub),
                    )
                    Spacer(Modifier.height(LumaSpace.xs))
                    LumaRow(
                        title = stringResource(R.string.data_export_moments),
                        icon = IosIcons.Download,
                        onClick = { exportLauncher.launch("luma_moments_backup.zip") },
                    )
                    LumaRow(
                        title = stringResource(R.string.data_import_moments),
                        icon = IosIcons.Upload,
                        onClick = {
                            importLauncher.launch(
                                arrayOf("application/zip", "application/octet-stream"),
                            )
                        },
                    )
                    LumaRow(
                        title = stringResource(R.string.data_clear_moments),
                        icon = IosIcons.Trash,
                        danger = true,
                        onClick = { confirmClearMoments = true },
                    )
                }
            }
        }
    }

    val importPreview = pendingImport?.preview
    if (importPreview != null) {
        val p = importPreview
        LumaAlertDialog(
            onDismissRequest = { vm.cancelPendingImport() },
            title = {
                Text(text = tr("导入全量备份", "Import full backup"), style = Luma.type.cardTitle)
            },
            text = {
                Column {
                    Text(
                        text = tr(
                            "备份版本 ${p.version}：${p.identities} 身份 / ${p.roles} 角色 / ${p.conversations} 会话 / ${p.messages} 消息 / ${p.worlds} 世界观 / ${p.memories} 记忆 / ${p.whispers} 私语 / ${p.groupConversations} 群聊 / ${p.phoneBoxes} 份虚拟手机",
                            "Backup v${p.version}: ${p.identities} identities / ${p.roles} characters / ${p.conversations} chats / ${p.messages} messages / ${p.worlds} worlds / ${p.memories} memories / ${p.whispers} whispers / ${p.groupConversations} groups / ${p.phoneBoxes} virtual phones",
                        ),
                        style = Luma.type.body,
                    )
                    if (p.remapped > 0) {
                        Spacer(Modifier.height(LumaSpace.xs))
                        Text(
                            text = tr(
                                "${p.remapped} 条记录与本地 id 冲突，合并时会自动分配新 id 并改写引用。",
                                "${p.remapped} records collide with local ids; merging assigns new ids and rewrites references.",
                            ),
                            style = Luma.type.body,
                        )
                    }
                    if (p.skipped > 0) {
                        Spacer(Modifier.height(LumaSpace.xs))
                        Text(
                            text = tr(
                                "${p.skipped} 条记录引用缺失，将被跳过（详见导入预检）。",
                                "${p.skipped} records reference missing data and will be skipped.",
                            ),
                            style = Luma.type.body,
                        )
                    }
                    Spacer(Modifier.height(LumaSpace.s))
                    Text(
                        text = tr(
                            "合并：保留现有全部数据，只追加备份内容（推荐）。\n替换：清空现有身份、角色、会话、记忆等核心数据后写入备份，不可撤销。",
                            "Merge: keep everything locally and add the backup (recommended).\nReplace: erase local identities, characters, chats, memories, then write the backup. Cannot be undone.",
                        ),
                        style = Luma.type.body,
                    )
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { vm.confirmImport(com.luma.local.data.backup.BackupImportPlanner.Mode.MERGE) }) {
                        Text(tr("合并导入", "Merge"))
                    }
                    TextButton(onClick = { vm.confirmImport(com.luma.local.data.backup.BackupImportPlanner.Mode.REPLACE) }) {
                        Text(tr("替换全部", "Replace"), color = Luma.colors.danger)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.cancelPendingImport() }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (confirmClearMoments) {
        LumaAlertDialog(
            onDismissRequest = { confirmClearMoments = false },
            title = {
                Text(
                    text = stringResource(R.string.data_clear_moments_confirm),
                    style = Luma.type.cardTitle,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.data_clear_moments_body),
                    style = Luma.type.body,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearMoments = false
                        vm.clearMoments()
                    },
                ) { Text(stringResource(R.string.delete_all), color = Luma.colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearMoments = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (confirmClear) {
        LumaAlertDialog(
            onDismissRequest = { confirmClear = false },
            title = {
                Text(
                    text = stringResource(R.string.data_clear_chats_confirm),
                    style = Luma.type.cardTitle,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.data_clear_chats_body),
                    style = Luma.type.body,
                    color = Luma.colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearAllChats()
                    },
                ) { Text(stringResource(R.string.delete_all), color = Luma.colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// 局部组件：全部为设计系统原语（`LumaCard` / `LumaRow` …）的薄封装，不再自带玻璃实现。
// ---------------------------------------------------------------------------

/** 分组卡：内部由 `LumaRow` + `LumaDivider` 组成，行内自带内边距。 */
@Composable
internal fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    LumaListGroup(
        modifier = modifier,
        padding = PaddingValues(vertical = LumaSpace.xs),
        content = content,
    )
}

/** 内容卡（保留原调用点签名，内部改用 `LumaCard`）。 */
@Composable
private fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    LumaCard(padding = PaddingValues(LumaSpace.cardPad), content = content)
}

/** 卡片小标题（保留原调用点签名，内部改用 `LumaSectionHeader`）。 */
@Composable
private fun SectionHeader(title: String, icon: ImageVector, subtitle: String) {
    LumaSectionHeader(title = title, subtitle = subtitle, icon = icon)
}

/**
 * 关于行：label 与 value 各占 `weight(1f)`，value 允许折两行并右对齐，
 * 修复 v0.9.3 长文本（如「开启云端后…」）与 label 重叠的问题。
 */
@Composable
private fun AboutRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LumaSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = Luma.type.caption,
            color = Luma.colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = Luma.type.overline,
            color = Luma.colors.textPrimary.copy(alpha = 0.9f),
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
    }
}

/** 界面语言：跟随系统 / 中文 / English（Google 官方按应用语言接口）。 */
@Composable
private fun LanguageCard() {
    val context = LocalContext.current
    var langId by rememberSaveable { mutableStateOf(AppLanguage.id(context)) }
    LumaListGroup(padding = PaddingValues(LumaSpace.cardPad)) {
        LumaSectionHeader(
            title = stringResource(R.string.settings_language),
            icon = IosIcons.Doc,
            subtitle = stringResource(R.string.settings_language_sub),
        )
        Spacer(Modifier.height(LumaSpace.m))
        LumaSegmented(
            options = listOf(
                stringResource(R.string.lang_system),
                stringResource(R.string.lang_chinese),
                stringResource(R.string.lang_english),
            ),
            selectedIndex = when (langId) {
                AppLanguage.CHINESE -> 1
                AppLanguage.ENGLISH -> 2
                else -> 0
            },
            onSelect = { index ->
                val target = when (index) {
                    1 -> AppLanguage.CHINESE
                    2 -> AppLanguage.ENGLISH
                    else -> AppLanguage.SYSTEM
                }
                if (target != langId) {
                    langId = target
                    AppLanguage.set(context, target)
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudModelSection(
    cloud: CloudSettings,
    onEnabled: (Boolean) -> Unit,
    onProvider: (CloudProviderKind) -> Unit,
    onBaseUrl: (String) -> Unit,
    onApiKey: (String) -> Unit,
    onModel: (String) -> Unit,
    onFreshChat: () -> Unit,
    onQuickModel: ((CloudProviderKind, String) -> Unit)? = null,
) {
    val colors = Luma.colors
    var revealKey by rememberSaveable(cloud.provider) { mutableStateOf(false) }
    // Keep edits synchronous; older DataStore acknowledgements must not overwrite active typing.
    var draftUrl by remember(cloud.provider) {mutableStateOf(cloud.baseUrl)}
    var draftKey by remember(cloud.provider) {mutableStateOf(cloud.apiKey)}
    var draftModel by remember(cloud.provider) {mutableStateOf(cloud.model)}
    var urlFocused by remember {mutableStateOf(false)}
    var keyFocused by remember {mutableStateOf(false)}
    var modelFocused by remember {mutableStateOf(false)}
    LaunchedEffect(cloud.baseUrl,urlFocused){if(!urlFocused)draftUrl=cloud.baseUrl}
    LaunchedEffect(cloud.apiKey,keyFocused){if(!keyFocused)draftKey=cloud.apiKey}
    LaunchedEffect(cloud.model,modelFocused){if(!modelFocused)draftModel=cloud.model}
    val draftCloud = cloud.copy(baseUrl = draftUrl, apiKey = draftKey, model = draftModel)
    val draftsSaved = draftUrl == cloud.baseUrl && draftKey == cloud.apiKey && draftModel == cloud.model
    SectionCard {
        SectionHeader(
            title = tr("云端模型", "Cloud model"),
            icon = IosIcons.Cloud,
            subtitle = if (cloud.enabled && cloud.isConfigured) {
                cloud.statusLabel
            } else {
                tr("支持 OpenAI Chat Completions 兼容接口与原生 Anthropic Messages", "Chat Completions APIs and native Anthropic Messages")
            },
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tr("启用云端对话", "Enable cloud chat"),
                    style = Luma.type.body,
                    color = Luma.colors.textPrimary,
                )
                Text(
                    text = tr(
                        "开启后使用本页云端模型，失败时明确提示，可手动改用本地",
                        "Uses the cloud model on this page; shows clear errors on failure with manual fallback to local",
                    ),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                    lineHeight = 15.sp,
                )
            }
            LumaSwitch(
                checked = cloud.enabled,
                onCheckedChange = onEnabled,
            )
        }

        if (draftCloud.appUsageIssue != null) {
            Text(
                stringResource(R.string.role_model_plan_restriction),
                style = Luma.type.caption,
                color = Luma.colors.textSecondary,
                modifier = Modifier.padding(top = 14.dp),
            )
        }
        if (cloud.isTestService) {
            Text(
                tr(
                    "当前是验收用模拟服务，只会固定回显，不能用于正常聊天。请选择下方真实服务商并填写密钥。",
                    "A test stub service is active and only echoes fixed replies. Select a real provider below and enter your API key.",
                ),
                style = Luma.type.caption,
                color = Luma.colors.danger,
                modifier = Modifier.padding(top = 14.dp),
            )
        } else if (cloud.enabled && !cloud.isConfigured) {
            Text(
                cloud.configurationIssue.orEmpty(),
                style = Luma.type.caption,
                color = Luma.colors.danger,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        Text(
            tr(
                "各服务商的地址、模型和密钥分别保存，切换后会自动恢复对应配置。",
                "Each provider saves its own URL, model, and key and restores them when switching.",
            ),
            style = Luma.type.caption,
            color = Luma.colors.textSecondary,
            modifier = Modifier.padding(top = 12.dp),
        )
        run {
            Spacer(Modifier.height(14.dp))
            Text(
                text = tr("选择服务商", "Select provider"),
                style = Luma.type.body,
                color = Luma.colors.textPrimary,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CloudProviderKind.entries.forEach { provider ->
                    val selected = provider == cloud.provider
                    Text(
                        text = provider.displayName,
                        style = Luma.type.overline,
                        color = if (selected) Luma.colors.textPrimary
                        else Luma.colors.textSecondary,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(LumaRadius.chip)
                            .background(
                                if (selected) colors.accent.copy(alpha = 0.22f)
                                else colors.cardGlassBottom,
                            )
                            .border(
                                1.dp,
                                if (selected) colors.accent.copy(alpha = 0.6f) else colors.cardStroke,
                                LumaRadius.chip,
                            )
                            .clickable { onProvider(provider) }
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            LumaTextField(
                value = draftUrl,
                onValueChange = { draftUrl = it; onBaseUrl(it) },
                label = tr("服务地址", "Base URL"),
                placeholder = cloud.provider.defaultBaseUrl.ifBlank { "https://…/v1" },
                keyboardType = KeyboardType.Uri,
                modifier = Modifier.fillMaxWidth().onFocusChanged { urlFocused = it.isFocused },
            )
            Spacer(Modifier.height(10.dp))
            LumaTextField(
                value = draftKey,
                onValueChange = { draftKey = it; onApiKey(it) },
                label = tr("API 密钥", "API Key"),
                placeholder = "sk-…",
                keyboardType = KeyboardType.Password,
                capitalization = KeyboardCapitalization.None,
                visualTransformation = if (revealKey) VisualTransformation.None
                else PasswordVisualTransformation(),
                trailing = {
                    TextButton(onClick = { revealKey = !revealKey }) {
                        Text(if (revealKey) tr("隐藏", "Hide") else tr("显示", "Show"))
                    }
                },
                modifier = Modifier.fillMaxWidth().onFocusChanged { keyFocused = it.isFocused },
            )
            if (cloud.provider.appUsageAllowed && cloud.provider.quickModels.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text(stringResource(R.string.role_model_title), style = Luma.type.body, color = Luma.colors.textPrimary)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    cloud.provider.quickModels.forEach { model ->
                        val selected = model == draftCloud.effectiveModel
                        Text(
                            text = model,
                            style = Luma.type.overline,
                            color = if (selected) colors.accent else colors.textSecondary,
                            modifier = Modifier.testTag("cloud-model-$model")
                                .clip(LumaRadius.chip)
                                .background(if (selected) colors.accent.copy(alpha = 0.16f) else colors.cardGlassBottom)
                                .border(1.dp, colors.cardStroke, LumaRadius.chip)
                                .clickable {
                                    draftModel = model
                                    if (onQuickModel != null) onQuickModel(cloud.provider, model) else onModel(model)
                                }
                                .padding(horizontal = 11.dp, vertical = 7.dp),
                        )
                    }
                }
                Text(stringResource(R.string.role_model_model_hint),
                    style = Luma.type.overline, color = colors.textSecondary, lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(10.dp))
            LumaTextField(
                value = draftModel,
                onValueChange = { draftModel = it; onModel(it) },
                label = tr("模型名 / 接入点", "Model / Endpoint"),
                placeholder = cloud.provider.defaultModel.ifBlank { tr("输入模型名称", "Enter model name") },
                keyboardType = KeyboardType.Ascii,
                modifier = Modifier.fillMaxWidth().onFocusChanged { modelFocused = it.isFocused },
            )
            if (cloud.provider.hint.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = cloud.provider.hint,
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                    lineHeight = 15.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = tr(
                    "各厂商预设按官方文档配置；当前尚未用真实密钥逐一验证（待验证）。密钥请仅在本页输入，只保存在本机。",
                    "Provider presets follow official docs and have not been individually tested with live keys. Enter keys only on this page; they stay on-device.",
                ),
                style = Luma.type.overline,
                color = Luma.colors.textSecondary.copy(alpha = 0.65f),
                lineHeight = 15.sp,
            )
            LumaButton(
                text = stringResource(R.string.menu_history),
                onClick = onFreshChat,
                modifier = Modifier.fillMaxWidth(),
                style = LumaButtonStyle.Secondary,
                enabled = cloud.enabled && draftCloud.isConfigured && !draftCloud.isTestService && draftsSaved,
            )
            Text(stringResource(R.string.home_empty_subtitle),fontSize=12.sp,color=Luma.colors.textSecondary)
            if (BuildConfig.DEBUG && cloud.provider.appUsageAllowed) {
                Spacer(Modifier.height(12.dp))
                CloudDebugTester(onBaseUrl = onBaseUrl, onApiKey = onApiKey, onModel = onModel)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = tr(
                    "密钥仅保存在本机 DataStore 中，并只发送至你所配置的 API 服务地址用于鉴权，对话内容也仅发往该地址。请优先使用 HTTPS；自定义 HTTP 仅限可信局域网服务。请勿在普通 API 中填入方舟 Plan 专用密钥。",
                    "Keys are stored locally in unencrypted DataStore and sent only to the configured API endpoint for authentication. Conversation content goes to that endpoint too. Use HTTPS; Custom HTTP is only for a trusted local service. Never enter Ark plan keys for ordinary APIs.",
                ),
                style = Luma.type.overline,
                color = Luma.colors.textSecondary.copy(alpha = 0.6f),
                lineHeight = 15.sp,
            )
    }
        }
}

/** 仅 debug 构建可见：一键写入 mock 服务器各场景配置，走与 UI 完全相同的保存路径。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloudDebugTester(
    onBaseUrl: (String) -> Unit,
    onApiKey: (String) -> Unit,
    onModel: (String) -> Unit,
) {
    val colors = Luma.colors
    val host = "http://10.0.2.2:8099/v1"
    data class Scenario(val label: String, val baseUrl: String, val key: String, val model: String)
    val scenarios = listOf(
        Scenario(tr("基础 mock", "Basic mock"), host, "test-key", "mock-model"),
        Scenario(tr("错误密钥 401", "Invalid key 401"), host, "bad-key", "mock-model"),
        Scenario(tr("模型不存在 404", "Model not found 404"), host, "test-key", "mock-404"),
        Scenario(tr("限流 429", "Rate limit 429"), host, "test-key", "mock-429"),
        Scenario(tr("服务端 500", "Server error 500"), host, "test-key", "mock-500"),
        Scenario(tr("慢速（测停止）", "Slow (test stop)"), host, "test-key", "mock-slow"),
        Scenario(tr("连接超时", "Connection timeout"), "http://10.255.255.1:81/v1", "test-key", "mock-model"),
    )
    Column {
        Text(
            text = tr("测试配置（仅 debug 构建）", "Test presets (debug builds only)"),
            style = Luma.type.overline,
            fontWeight = FontWeight.SemiBold,
            color = colors.accent,
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            scenarios.forEach { s ->
                Text(
                    text = s.label,
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                    modifier = Modifier
                        .clip(LumaRadius.chip)
                        .border(1.dp, colors.cardStroke, LumaRadius.chip)
                        .clickable {
                            onBaseUrl(s.baseUrl)
                            onApiKey(s.key)
                            onModel(s.model)
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

