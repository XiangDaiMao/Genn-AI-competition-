package com.luma.local.ui.modeldetail

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import com.luma.local.ui.components.LumaAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.domain.BackendPreference
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.ModelSettings
import com.luma.local.inference.ModelFormat
import com.luma.local.inference.format
import com.luma.local.ui.components.glassSurface
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.util.formatBytes
import com.luma.local.util.tr
import java.util.Locale
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.lumaGlass
import com.luma.local.ui.components.LumaHeaderBar
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.ui.components.LumaSwitch
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.components.GlassPageContent
import com.luma.local.ui.components.LiquidGlassScene
import com.luma.local.ui.components.rememberScrolled

/**
 * 单个模型专属设置页。
 *
 * 只展示当前推理 SDK 真正支持的开关：GGUF（llama.cpp）固定 CPU 推理，
 * 因此隐藏 GPU 偏好与 Thinking 开关，避免出现无效设置。
 */
@Composable
fun ModelSettingsScreen(
    vm: ModelSettingsViewModel,
    onBack: () -> Unit,
) {
    val model by vm.model.collectAsStateWithLifecycle()
    val global by vm.globalSettings.collectAsStateWithLifecycle()
    val settings by vm.modelSettings.collectAsStateWithLifecycle()

    var editingPrompt by remember { mutableStateOf(false) }

    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。

    val format = model?.format
    val isLiteRt = format == ModelFormat.LITERTLM

    LiquidGlassScene {
    val scrollState = rememberScrollState()
    val scrolled by rememberScrolled(scrollState)
    Box(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
    GlassPageContent(Modifier.fillMaxSize()) {

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)            .padding(top = LumaSpace.headerHSub)
            .padding(bottom = LumaSpace.pageBottom),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LumaSpace.pageH),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val m = model
            val s = settings
            if (m == null || s == null) {
                SectionCard {
                    Text(
                        text = tr("模型配置加载中…", "Loading model settings…"),
                        style = Luma.type.body,
                        color = Luma.colors.textSecondary,
                    )
                }
            } else {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = m.displayName,
                                style = Luma.type.rowLabel,
                                color = Luma.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "${formatBytes(m.sizeBytes)} · ${format?.extension ?: tr("未知格式", "Unknown format")} · ${format?.engineName ?: "-"}",
                                style = Luma.type.overline,
                                color = Luma.colors.textSecondary,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (isLiteRt) {
                            tr(
                                "参数保存在本机数据库，仅对本模型生效，不会影响其它模型。",
                                "Settings are stored locally for this model only and do not affect other models.",
                            )
                        } else {
                            tr(
                                "llama.cpp 引擎固定使用 CPU 推理，且不提供深度思考控制，因此这里只显示真正可用的参数。",
                                "llama.cpp runs on CPU and does not support thinking toggle, so only available parameters are shown.",
                            )
                        },
                        style = Luma.type.overline,
                        color = Luma.colors.textSecondary.copy(alpha = 0.75f),
                        lineHeight = 17.sp,
                    )
                }

                // ---------- 采样参数 ----------
                SectionCard {
                    SectionHeader(
                        title = tr("采样参数", "Sampling Parameters"),
                        icon = IosIcons.Sliders,
                        subtitle = tr("修改后从下一次回复开始生效", "Changes apply starting from the next reply"),
                    )
                    SettingSlider(
                        label = tr("随机性（Temperature）", "Temperature"),
                        hint = tr("越高越有创造力，越低越稳定", "Higher is more creative; lower is more focused"),
                        value = s.temperature,
                        range = 0f..2f,
                        display = String.format(Locale.getDefault(), "%.2f", s.temperature),
                        onCommit = { v -> vm.update { it.copy(temperature = v) } },
                    )
                    SettingSlider(
                        label = tr("核采样（Top-P）", "Top-P"),
                        hint = tr("控制采样候选范围", "Controls cumulative probability cutoff"),
                        value = s.topP,
                        range = 0.05f..1f,
                        display = String.format(Locale.getDefault(), "%.2f", s.topP),
                        onCommit = { v -> vm.update { it.copy(topP = v) } },
                    )
                    SettingSlider(
                        label = tr("候选词数（Top-K）", "Top-K"),
                        hint = tr("每一步保留的候选词数量", "Candidate tokens kept at each step"),
                        value = s.topK.toFloat(),
                        range = 1f..100f,
                        display = s.topK.toString(),
                        onCommit = { v -> vm.update { it.copy(topK = v.toInt().coerceIn(1, 100)) } },
                    )
                    SettingSlider(
                        label = tr("最大输出 Token", "Max Output Tokens"),
                        hint = tr("单次回复的长度上限", "Maximum length of a single reply"),
                        value = s.maxTokens.toFloat(),
                        range = 64f..4096f,
                        display = s.maxTokens.toString(),
                        onCommit = { v ->
                            val rounded = ((v / 64f).toInt() * 64).coerceIn(64, 4096)
                            vm.update { it.copy(maxTokens = rounded) }
                        },
                    )
                }

                // ---------- 上下文 ----------
                SectionCard {
                    val limit = m.maxContextTokens.takeIf { it > 0 } ?: 8192
                    SectionHeader(
                        title = tr("上下文长度", "Context Length"),
                        icon = IosIcons.Models,
                        subtitle = if (m.isDynamicContext) {
                            tr("该模型支持运行时调整，越大越占内存", "Adjustable at runtime; larger values use more RAM")
                        } else {
                            tr("该模型使用固定上下文长度", "This model uses a fixed context window")
                        },
                    )
                    SettingSlider(
                        label = tr("上下文 Token", "Context Tokens"),
                        hint = if (m.isDynamicContext) {
                            tr("建议按可用内存选择，过大可能导致加载失败", "Choose based on free memory; too high may fail to load")
                        } else {
                            tr("固定上下文：${fmtTokens(limit)} tokens", "Fixed context: ${fmtTokens(limit)} tokens")
                        },
                        value = s.contextTokens.coerceAtMost(limit).toFloat(),
                        range = 1024f..limit.coerceAtLeast(2048).toFloat(),
                        display = "${fmtTokens(s.contextTokens.coerceAtMost(limit))} tokens",
                        enabled = m.isDynamicContext,
                        onCommit = { v ->
                            val rounded = ((v / 512).toInt() * 512).coerceIn(1024, limit)
                            vm.update { it.copy(contextTokens = rounded) }
                        },
                    )
                }

                // ---------- 后端与 Thinking（仅 LiteRT-LM 支持） ----------
                if (isLiteRt) {
                    SectionCard {
                        SectionHeader(
                            title = tr("推理后端", "Inference Backend"),
                            icon = IosIcons.Models,
                            subtitle = tr("切换后会自动重新加载模型", "Model reloads automatically after switching"),
                        )
                        Spacer(Modifier.height(12.dp))
                        SegmentedSelector(
                            options = listOf(tr("自动", "Auto"), "CPU", "GPU"),
                            selectedIndex = when (s.backend) {
                                BackendPreference.AUTO -> 0
                                BackendPreference.CPU -> 1
                                BackendPreference.GPU -> 2
                            },
                            onSelect = { index ->
                                vm.update {
                                    it.copy(
                                        backend = when (index) {
                                            0 -> BackendPreference.AUTO
                                            1 -> BackendPreference.CPU
                                            else -> BackendPreference.GPU
                                        },
                                    )
                                }
                            },
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = tr(
                                "自动模式优先尝试 GPU；若设备或驱动不支持，会自动回退到 CPU。",
                                "Auto tries GPU first and falls back to CPU if unsupported.",
                            ),
                            style = Luma.type.overline,
                            color = Luma.colors.textSecondary.copy(alpha = 0.7f),
                            lineHeight = 17.sp,
                        )
                    }

                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tr("深度思考", "Deep Thinking"),
                                    style = Luma.type.rowLabel,
                                    color = Luma.colors.textPrimary,
                                )
                                Text(
                                    text = tr("让模型先输出推理过程，再给出回答；更慢但更严谨", "Outputs reasoning before answering; slower but more thorough"),
                                    style = Luma.type.overline,
                                    color = Luma.colors.textSecondary.copy(alpha = 0.75f),
                                    lineHeight = 16.sp,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            LumaSwitch(
                                checked = s.enableThinking,
                                onCheckedChange = { v -> vm.update { it.copy(enableThinking = v) } },
                            )
                        }
                    }
                }

                // ---------- 系统提示词 ----------
                SectionCard {
                    SectionHeader(
                        title = tr("系统提示词", "System Prompt"),
                        icon = IosIcons.Doc,
                        subtitle = tr("仅用于这个模型；角色提示词在角色模块中单独配置", "Applies to this model only; character prompts are configured per character"),
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(LumaRadius.row)
                            .background(Luma.colors.cardGlassBottom)
                            .border(1.dp, Luma.colors.cardStroke, LumaRadius.row)
                            .clickable { editingPrompt = true }
                            .padding(13.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = s.systemPrompt,
                                style = Luma.type.caption,
                                color = Luma.colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = IosIcons.Chevron,
                                contentDescription = null,
                                tint = Luma.colors.textSecondary.copy(alpha = 0.5f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // ---------- 恢复默认 ----------
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("重置默认配置", "Reset to Defaults"),
                                style = Luma.type.rowLabel,
                                color = Luma.colors.textPrimary,
                            )
                            Text(
                                text = tr("恢复该模型的初始采样参数与系统提示词", "Restore initial sampling parameters and system prompt"),
                                style = Luma.type.overline,
                                color = Luma.colors.textSecondary.copy(alpha = 0.75f),
                            )
                        }
                        TextButton(onClick = vm::resetToDefaults) {
                            Icon(
                                imageVector = IosIcons.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = Luma.colors.accent,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = tr("重置", "Reset"),
                                style = Luma.type.overline,
                                color = Luma.colors.accent,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = tr(
                    "推理参数保存在本机数据库中，切换模型不会相互覆盖。",
                    "Inference settings are saved locally per model and never overwrite each other.",
                ),
                style = Luma.type.overline,
                color = Luma.colors.textSecondary.copy(alpha = 0.5f),
                lineHeight = 17.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            )
        }
    }
    }

        LumaHeaderBar(
            title = model?.displayName ?: tr("模型设置", "Model Settings"),
            onBack = onBack,
            subtitle = tr("该模型专属的推理配置", "Per-model inference settings"),
            scrolled = scrolled,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    val s = settings
    if (editingPrompt && s != null) {
        PromptDialog(
            initial = s.systemPrompt,
            onDismiss = { editingPrompt = false },
            onSave = { text ->
                vm.update { it.copy(systemPrompt = text) }
                editingPrompt = false
            },
        )
    }
    }
}

@Composable
private fun SectionCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lumaGlass(LumaRadius.card)
            .padding(16.dp),
        content = content,
    )
}

@Composable
private fun SectionHeader(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    subtitle: String,
) {
    val colors = Luma.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(LumaRadius.iconTile)
                .background(colors.accent.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = Luma.type.rowLabel,
                color = Luma.colors.textPrimary,
            )
            Text(
                text = subtitle,
                style = Luma.type.overline,
                color = Luma.colors.textSecondary.copy(alpha = 0.8f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SettingSlider(
    label: String,
    hint: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    display: String,
    onCommit: (Float) -> Unit,
    enabled: Boolean = true,
) {
    val colors = Luma.colors
    var local by remember(value, enabled) { mutableFloatStateOf(value.coerceIn(range)) }
    Column(modifier = Modifier.padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = Luma.type.body,
                color = if (enabled) Luma.colors.textPrimary
                else Luma.colors.textSecondary,
            )
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(LumaRadius.iconTile)
                    .background(colors.cardGlassBottom)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = display,
                    style = Luma.type.overline,
                    color = if (enabled) colors.accent
                    else Luma.colors.textSecondary,
                )
            }
        }
        Slider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onCommit(local) },
            valueRange = range,
            enabled = enabled,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.cardStroke,
                disabledThumbColor = Luma.colors.textSecondary.copy(alpha = 0.4f),
                disabledActiveTrackColor = colors.cardStroke,
                disabledInactiveTrackColor = colors.cardStroke,
            ),
        )
        Text(
            text = hint,
            style = Luma.type.overline,
            color = Luma.colors.textSecondary.copy(alpha = 0.6f),
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }
}

@Composable
private fun SegmentedSelector(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = Luma.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(LumaRadius.row)
            .background(colors.cardGlassBottom)
            .border(1.dp, colors.cardStroke, LumaRadius.row)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val background by animateColorAsState(
                targetValue = if (selected) colors.accent.copy(alpha = 0.22f) else Color.Transparent,
                label = "segmentBackground",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(LumaRadius.iconTile)
                    .background(background)
                    .clickable { onSelect(index) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = Luma.type.rowLabel,
                    color = if (selected) Luma.colors.textPrimary
                    else Luma.colors.textSecondary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun PromptDialog(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("系统提示词", "System Prompt"), style = Luma.type.cardTitle) },
        text = {
            Column {
                LumaTextField(
                    value = text,
                    onValueChange = { if (it.length <= 2000) text = it },
                    singleLine = false,
                    minLines = 6,
                    maxLines = 10,
                    placeholder = tr("描述你希望 Luma 如何回答", "Describe how you'd like Luma to respond"),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { text = LumaSettings.DEFAULT_SYSTEM_PROMPT }) {
                    Text(tr("恢复默认提示词", "Restore default prompt"), color = Luma.colors.accent)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(tr("保存", "Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel")) } },
    )
}

private fun fmtTokens(tokens: Int): String =
    if (tokens >= 1024) "${tokens / 1024}K" else tokens.toString()
