package com.luma.local.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.luma.local.domain.ChatAvatarStyle
import com.luma.local.domain.ChatWallpaperStyle
import com.luma.local.domain.ConversationSparkState
import com.luma.local.domain.LocationCardPolicy
import com.luma.local.domain.SparkPolicy
import com.luma.local.domain.ThoughtLinkPolicy
import com.luma.local.domain.ThoughtLinkState
import com.luma.local.ui.components.LumaAlertDialog
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.util.tr

/**
 * 聊天背景预设层（与 iOS `ChatWallpaperViews.swift` 的 7 套样式视觉对齐）。
 *
 * 采用与全站 [com.luma.local.ui.components.LumaBackdrop] 相同的「基色渐变 + 三团柔光」画法，
 * 光晕锚点/半径与 iOS `LumaBackdrop` 一致；色值来自 `ChatWallpaperStyle.palette(dark)`，
 * 与 iOS 逐项对齐。LUMA 为默认背景（由场景提供），此处不再重复绘制。
 */
@Composable
internal fun ChatWallpaperOverlay(style: ChatWallpaperStyle, dark: Boolean) {
    if (style == ChatWallpaperStyle.LUMA) return
    val palette = style.palette(dark)
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val w = size.width
            val h = size.height
            val base = Brush.verticalGradient(listOf(Color(palette.baseTop), Color(palette.baseBottom)))
            // 与 iOS 相同的三处光晕锚点 (cx, cy, 半径系数)，半径以短边为基准。
            val anchors = listOf(
                Triple(0.28f, 0.96f, 0.90f),
                Triple(1.00f, 0.58f, 0.86f),
                Triple(0.16f, 0.16f, 0.92f),
            )
            val baseSide = minOf(w, h)
            val glowDraws = palette.glows.mapIndexed { index, argb ->
                val color = Color(argb)
                val opacity = palette.glowOpacity[index].toFloat()
                val a = anchors[index]
                val center = Offset(w * a.first, h * a.second)
                val radius = baseSide * a.third
                val brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.00f to color.copy(alpha = opacity),
                        0.62f to color.copy(alpha = opacity * 0.55f),
                        1.00f to Color.Transparent,
                    ),
                    center = center,
                    radius = radius,
                )
                Triple(brush, center, radius)
            }
            onDrawBehind {
                drawRect(base)
                glowDraws.forEach { (brush, center, radius) ->
                    drawCircle(brush, radius = radius, center = center)
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatWallpaperDialog(
    selected: ChatWallpaperStyle,
    onSelect: (ChatWallpaperStyle) -> Unit,
    onDismiss: () -> Unit,
    avatarStyle: ChatAvatarStyle = ChatAvatarStyle.WECHAT,
    onSelectAvatarStyle: ((ChatAvatarStyle) -> Unit)? = null,
) {
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("聊天外观与背景", "Chat Style & Wallpaper")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onSelectAvatarStyle != null) {
                    Text(
                        tr("头像与气泡样式", "Avatar & Bubble Style"),
                        style = Luma.type.rowLabel,
                        color = Luma.colors.textPrimary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChatAvatarStyle.entries.forEach { style ->
                            LumaChip(
                                text = style.title,
                                selected = style == avatarStyle,
                                onClick = { onSelectAvatarStyle(style) },
                            )
                        }
                    }
                    Text(
                        avatarStyle.subtitle,
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                }
                Text(
                    tr("聊天背景（深浅外观自动适配）", "Chat wallpaper (adapts to light & dark)"),
                    style = Luma.type.rowLabel,
                    color = Luma.colors.textPrimary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChatWallpaperStyle.entries.forEach { preset ->
                        LumaChip(
                            text = preset.title,
                            selected = preset == selected,
                            onClick = { onSelect(preset) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("完成", "Done")) }
        },
    )
}

@Composable
internal fun LocationCardDialog(
    onSend: (name: String, note: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("发送位置卡片", "Send Location Card")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LumaTextField(
                    value = name,
                    onValueChange = { name = it.take(LocationCardPolicy.MAX_NAME_LENGTH) },
                    label = tr("地点名称", "Place name"),
                    placeholder = tr("例如：海边灯塔、老城书店…", "e.g. Seaside Lighthouse, Old Town Bookshop…"),
                )
                LumaTextField(
                    value = note,
                    onValueChange = { note = it.take(LocationCardPolicy.MAX_NOTE_LENGTH) },
                    label = tr("补充说明（可选）", "Note (optional)"),
                    placeholder = tr("天气、氛围或发生的事情…", "Weather, mood, or what is happening…"),
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                Text(
                    tr("自定义位置卡片不会伪造真实经纬度，角色会结合人设与世界观自然回应。", "Custom location cards do not fabricate real GPS coordinates. Characters respond naturally based on persona and world."),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSend(name, note.ifBlank { null }) },
                enabled = name.trim().isNotEmpty(),
            ) { Text(tr("发送", "Send")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel")) }
        },
    )
}

@Composable
internal fun ThoughtLinkDialog(
    existing: ThoughtLinkState?,
    defaultTurns: Int,
    onSave: (idea: String, turns: Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var idea by remember(existing) { mutableStateOf(existing?.idea.orEmpty()) }
    var turns by remember(existing, defaultTurns) {
        mutableIntStateOf(existing?.remainingTurns ?: ThoughtLinkPolicy.clampedTurns(defaultTurns))
    }
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("思维连接", "Thought Link")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LumaTextField(
                    value = idea,
                    onValueChange = { idea = it.take(ThoughtLinkPolicy.MAX_IDEA_LENGTH) },
                    label = tr(
                        "短期念头线索（${idea.trim().length}/${ThoughtLinkPolicy.MAX_IDEA_LENGTH}）",
                        "Short-term thought cue (${idea.trim().length}/${ThoughtLinkPolicy.MAX_IDEA_LENGTH})",
                    ),
                    placeholder = tr("例如：接下来几轮显得有点嘴硬但其实很担心我…", "e.g. Act slightly stubborn for the next few turns while secretly worried about me…"),
                    singleLine = false,
                    minLines = 3,
                    maxLines = 5,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(tr("生效轮数：$turns 轮", "Active turns: $turns"), style = Luma.type.caption, color = Luma.colors.textPrimary, modifier = Modifier.weight(1f))
                    LumaChip(text = "−", selected = false, onClick = { turns = ThoughtLinkPolicy.clampedTurns(turns - 1) })
                    LumaChip(text = "+", selected = false, onClick = { turns = ThoughtLinkPolicy.clampedTurns(turns + 1) })
                }
                Text(
                    tr("仅在回复成功完成时扣减 1 轮，到期自动失效，不会改写角色永久设定。", "Decrements by 1 turn only after a completed reply and expires automatically without changing the permanent persona."),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                )
            }
        },
        confirmButton = {
            Row {
                if (existing != null) {
                    TextButton(onClick = onClear) { Text(tr("退出连接", "Disconnect"), color = Luma.colors.danger) }
                }
                TextButton(
                    onClick = { onSave(idea, turns) },
                    enabled = idea.trim().isNotEmpty(),
                ) { Text(tr("开启", "Enable")) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel")) }
        },
    )
}

@Composable
internal fun SparkDialog(
    state: ConversationSparkState?,
    defaultTurns: Int,
    onSend: (title: String, theme: String, thoughtPrompt: String?, applyTurns: Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val previewStreak = remember(state) { SparkPolicy.previewNextStreak(state) }
    val sparkedToday = remember(state) { SparkPolicy.hasSparkedToday(state) }
    var selectedIdx by remember { mutableIntStateOf(0) }
    var thoughtPrompt by remember { mutableStateOf("") }
    val theme = SparkPolicy.defaultThemes[selectedIdx]

    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("续火花 · 连续第 $previewStreak 天", "Keep Spark · Day $previewStreak streak")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (sparkedToday) tr("今天已经点亮过火花，再发一条会继续互动但天数不重复累加。", "Today's spark is already lit. Sending another continues the interaction without increasing today's streak count.")
                    else tr("发送一条火花，点亮今日连续第 $previewStreak 天互动。", "Send a spark to light up day $previewStreak of your streak."),
                    style = Luma.type.caption,
                    color = Luma.colors.textSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SparkPolicy.defaultThemes.forEachIndexed { idx, item ->
                        LumaChip(
                            text = "${item.emoji} ${item.title}",
                            selected = idx == selectedIdx,
                            onClick = { selectedIdx = idx },
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(LumaRadius.row)
                        .background(Luma.colors.rowFill)
                        .padding(10.dp),
                ) {
                    Text(theme.prompt, style = Luma.type.caption, color = Luma.colors.textPrimary)
                }
                LumaTextField(
                    value = thoughtPrompt,
                    onValueChange = { thoughtPrompt = it.take(ThoughtLinkPolicy.MAX_IDEA_LENGTH) },
                    label = tr("脑控念头（可选，同步挂接 $defaultTurns 轮思维连接）", "Thought cue (optional, attaches a $defaultTurns-turn Thought Link)"),
                    placeholder = tr("留空则为普通续火花…", "Leave empty for a regular spark…"),
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val clean = thoughtPrompt.trim().takeIf { it.isNotEmpty() }
                onSend(theme.title, theme.prompt, clean, if (clean != null) defaultTurns else null)
            }) { Text(tr("发送火花", "Send Spark")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel")) }
        },
    )
}
