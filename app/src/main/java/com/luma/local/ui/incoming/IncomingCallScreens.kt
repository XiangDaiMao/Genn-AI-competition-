package com.luma.local.ui.incoming

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.data.repo.IncomingCallRepository
import com.luma.local.domain.IncomingCallMode
import com.luma.local.domain.IncomingCallSettings
import com.luma.local.domain.IncomingCallSource
import com.luma.local.domain.IncomingCallStatus
import com.luma.local.domain.IncomingCallUiState
import com.luma.local.domain.Role
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.components.LumaSwitch
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.ui.theme.rememberReducedMotion
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AI 主动来电设置与计划管理页（1:1 对齐 iOS `IncomingCallSettingsScreen`）。
 */
@Composable
fun IncomingCallSettingsScreen(
    repository: IncomingCallRepository,
    settings: IncomingCallSettings,
    roles: List<Role>,
    onBack: () -> Unit,
) {
    val plans by repository.observePlans().collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<String?>(null) }
    var noteDraft by remember(settings.userNote) { mutableStateOf(settings.userNote) }
    val colors = Luma.colors
    val type = Luma.type
    val roleById = remember(roles) { roles.associateBy { it.id } }
    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    fun save(next: IncomingCallSettings) {
        scope.launch { repository.updateSettings(next) }
    }

    LumaPageScaffold(
        title = tr("AI 主动来电", "AI Incoming Calls"),
        onBack = onBack,
        modifier = Modifier.testTag("incoming-call-settings"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap)) {
            feedback?.let { msg ->
                LumaCard {
                    Text(msg, style = type.caption, color = colors.accent)
                }
            }

            LumaSectionHeader(tr("总开关与模式", "Master Switch & Mode"))
            LumaCard(padding = PaddingValues(LumaSpace.xs)) {
                LumaRow(
                    title = tr("启用 AI 主动来电", "Enable AI incoming calls"),
                    subtitle = tr("允许选定角色在允许时段内向你发起应用内模拟语音来电", "Allow chosen characters to place simulated in-app calls during allowed hours"),
                    icon = IosIcons.Phone,
                    trailing = {
                        LumaSwitch(
                            checked = settings.enabled,
                            onCheckedChange = { on ->
                                val nextMode = if (on && settings.mode == IncomingCallMode.OFF) {
                                    IncomingCallMode.FIXED
                                } else {
                                    settings.mode
                                }
                                save(settings.copy(enabled = on, mode = nextMode))
                            },
                        )
                    },
                )
                LumaDivider()
                LumaRow(
                    title = tr("一键暂停全部主动来电", "Pause all incoming calls"),
                    subtitle = tr("不丢失任何配置与计划，需要安静时随时暂停", "Pause anytime for quiet hours without losing your settings or schedule"),
                    trailing = {
                        LumaSwitch(
                            checked = settings.pausedAll,
                            onCheckedChange = { save(settings.copy(pausedAll = it)) },
                        )
                    },
                )
                LumaDivider()
                Column(Modifier.padding(horizontal = LumaSpace.m, vertical = LumaSpace.s)) {
                    Text(tr("触发模式", "Trigger mode"), style = type.rowLabel, color = colors.textPrimary)
                    Spacer(Modifier.height(LumaSpace.s))
                    Row(horizontalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
                        IncomingCallMode.entries.forEach { mode ->
                            val selected = settings.mode == mode
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) colors.accent else colors.accent.copy(alpha = 0.10f))
                                    .clickable { save(settings.copy(mode = mode, enabled = mode != IncomingCallMode.OFF)) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = mode.displayName,
                                    style = type.caption,
                                    color = if (selected) Color.White else colors.textPrimary,
                                )
                            }
                        }
                    }
                }
            }

            LumaSectionHeader(tr("允许主动来电的角色", "Allowed Characters"))
            LumaCard {
                if (roles.isEmpty()) {
                    Text(tr("请先在「角色」页创建至少一个角色。", "Create at least one character in Roles first."), style = type.caption, color = colors.textSecondary)
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(LumaSpace.s),
                    ) {
                        roles.forEach { role ->
                            val allowed = role.id in settings.allowedRoleIds
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(if (allowed) colors.accent.copy(alpha = 0.16f) else Color.Transparent)
                                    .border(
                                        width = 1.dp,
                                        color = if (allowed) colors.accent else colors.textTertiary.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(20.dp),
                                    )
                                    .clickable {
                                        val next = settings.allowedRoleIds.toMutableSet().apply {
                                            if (!add(role.id)) remove(role.id)
                                        }
                                        save(settings.copy(allowedRoleIds = next))
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                RoleAvatar(role.avatarUri, role.name, size = 24.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = role.name,
                                    style = type.caption,
                                    color = if (allowed) colors.accent else colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(LumaSpace.s))
                    Text(
                        text = if (settings.allowedRoleIds.isEmpty()) {
                            tr("尚未勾选任何角色（默认拦截所有自动来电）。", "No characters selected (all automatic calls blocked by default).")
                        } else {
                            tr("已授权 ${settings.allowedRoleIds.size} 位角色。", "${settings.allowedRoleIds.size} character(s) allowed.")
                        },
                        style = type.overline,
                        color = colors.textSecondary,
                    )
                }
            }

            LumaSectionHeader(tr("时段、免打扰与频控", "Schedule, Quiet Hours & Limits"))
            LumaCard(padding = PaddingValues(LumaSpace.xs)) {
                StepperRow(
                    title = tr("固定来电时间", "Fixed call time"),
                    valueText = "%02d:%02d".format(settings.fixedHour, settings.fixedMinute),
                    onMinus = {
                        val total = ((settings.fixedHour * 60 + settings.fixedMinute) - 30 + 1440) % 1440
                        save(settings.copy(fixedHour = total / 60, fixedMinute = total % 60))
                    },
                    onPlus = {
                        val total = ((settings.fixedHour * 60 + settings.fixedMinute) + 30) % 1440
                        save(settings.copy(fixedHour = total / 60, fixedMinute = total % 60))
                    },
                )
                LumaDivider()
                StepperRow(
                    title = tr("允许时段开始", "Allowed window start"),
                    valueText = IncomingCallSettings.formatMinuteOfDay(settings.allowedStartMinute),
                    onMinus = { save(settings.copy(allowedStartMinute = (settings.allowedStartMinute - 60 + 1440) % 1440)) },
                    onPlus = { save(settings.copy(allowedStartMinute = (settings.allowedStartMinute + 60) % 1440)) },
                )
                LumaDivider()
                StepperRow(
                    title = tr("允许时段结束", "Allowed window end"),
                    valueText = IncomingCallSettings.formatMinuteOfDay(settings.allowedEndMinute),
                    onMinus = { save(settings.copy(allowedEndMinute = (settings.allowedEndMinute - 60 + 1440) % 1440)) },
                    onPlus = { save(settings.copy(allowedEndMinute = (settings.allowedEndMinute + 60) % 1440)) },
                )
                LumaDivider()
                StepperRow(
                    title = tr("免打扰开始", "Quiet hours start"),
                    valueText = IncomingCallSettings.formatMinuteOfDay(settings.quietStartMinute),
                    onMinus = { save(settings.copy(quietStartMinute = (settings.quietStartMinute - 60 + 1440) % 1440)) },
                    onPlus = { save(settings.copy(quietStartMinute = (settings.quietStartMinute + 60) % 1440)) },
                )
                LumaDivider()
                StepperRow(
                    title = tr("免打扰结束", "Quiet hours end"),
                    valueText = IncomingCallSettings.formatMinuteOfDay(settings.quietEndMinute),
                    onMinus = { save(settings.copy(quietEndMinute = (settings.quietEndMinute - 60 + 1440) % 1440)) },
                    onPlus = { save(settings.copy(quietEndMinute = (settings.quietEndMinute + 60) % 1440)) },
                )
                LumaDivider()
                StepperRow(
                    title = tr("每日最多来电次数", "Max calls per day"),
                    valueText = tr("${settings.maxPerDay} 次", "${settings.maxPerDay}"),
                    onMinus = { save(settings.copy(maxPerDay = (settings.maxPerDay - 1).coerceAtLeast(1))) },
                    onPlus = { save(settings.copy(maxPerDay = (settings.maxPerDay + 1).coerceAtMost(10))) },
                )
                LumaDivider()
                StepperRow(
                    title = tr("每周最多来电次数", "Max calls per week"),
                    valueText = tr("${settings.maxPerWeek} 次", "${settings.maxPerWeek}"),
                    onMinus = { save(settings.copy(maxPerWeek = (settings.maxPerWeek - 1).coerceAtLeast(1))) },
                    onPlus = { save(settings.copy(maxPerWeek = (settings.maxPerWeek + 1).coerceAtMost(50))) },
                )
            }

            LumaSectionHeader(tr("备注与快捷测试", "Note & Quick Test"))
            LumaCard {
                LumaTextField(
                    value = noteDraft,
                    onValueChange = {
                        noteDraft = it.take(60)
                        save(settings.copy(userNote = noteDraft))
                    },
                    placeholder = tr("给角色的来电备注（如：晚上加班后打给我）", "Call note for character (e.g. Call me after work tonight)"),
                )
                Spacer(Modifier.height(LumaSpace.m))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LumaSpace.s),
                ) {
                    val primaryRole = roles.firstOrNull { it.id in settings.allowedRoleIds } ?: roles.firstOrNull()
                    LumaButton(
                        text = tr("按固定时间排程", "Schedule Fixed Call"),
                        style = LumaButtonStyle.Primary,
                        enabled = primaryRole != null,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val target = primaryRole ?: return@LumaButton
                            scope.launch {
                                val res = repository.scheduleFixedCall(target.id, noteDraft)
                                feedback = res.fold(
                                    onSuccess = {
                                        val timeStr = timeFmt.format(Date(it.scheduledAtMillis))
                                        AppLanguage.tr("已为「${target.name}」排程：$timeStr", "Scheduled call from ${target.name} at $timeStr")
                                    },
                                    onFailure = { it.message ?: AppLanguage.tr("排程未通过校验", "Schedule did not pass validation") },
                                )
                            }
                        },
                    )
                    LumaButton(
                        text = tr("立即模拟来电", "Test Call Now"),
                        style = LumaButtonStyle.Secondary,
                        enabled = primaryRole != null,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val target = primaryRole ?: return@LumaButton
                            scope.launch {
                                repository.triggerTestCall(target, noteDraft.ifBlank { AppLanguage.tr("想听听你的声音", "Just wanted to hear your voice") })
                            }
                        },
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaSectionHeader(tr("来电计划与记录（${plans.size}）", "Plans & History (${plans.size})"), modifier = Modifier.weight(1f))
                if (plans.any { it.status in IncomingCallStatus.terminal }) {
                    LumaButton(
                        text = tr("清理历史", "Clear history"),
                        style = LumaButtonStyle.Ghost,
                        onClick = { scope.launch { repository.clearHistory() } },
                    )
                }
            }
            if (plans.isEmpty()) {
                LumaCard {
                    Text(
                        tr("暂无来电计划。可先授权角色并点击「按固定时间排程」或「立即模拟来电」。", "No scheduled calls yet. Allow a character and tap Schedule or Test Call."),
                        style = type.caption,
                        color = colors.textSecondary,
                    )
                }
            } else {
                LumaCard(padding = PaddingValues(LumaSpace.xs)) {
                    plans.forEachIndexed { index, plan ->
                        if (index > 0) LumaDivider()
                        val roleName = roleById[plan.roleId]?.name ?: tr("角色 #${plan.roleId}", "Character #${plan.roleId}")
                        LumaRow(
                            title = "$roleName · ${IncomingCallStatus.displayName(plan.status)}",
                            subtitle = "${timeFmt.format(Date(plan.scheduledAtMillis))} · ${IncomingCallSource.displayName(plan.source)}" +
                                if (plan.reason.isNotBlank()) "\n${plan.reason}" else "",
                            trailing = {
                                if (plan.status == IncomingCallStatus.PENDING || plan.status == IncomingCallStatus.RINGING) {
                                    LumaButton(
                                        text = tr("取消", "Cancel"),
                                        style = LumaButtonStyle.Ghost,
                                        onClick = { scope.launch { repository.cancelPlan(plan.planId) } },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepperRow(
    title: String,
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    val colors = Luma.colors
    val type = Luma.type
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LumaSpace.m, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = type.rowLabel, color = colors.textPrimary, modifier = Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.12f))
                    .clickable(onClick = onMinus),
                contentAlignment = Alignment.Center,
            ) { Text("−", style = type.rowLabel, color = colors.accent) }
            Text(
                text = valueText,
                style = type.caption,
                color = colors.textPrimary,
                modifier = Modifier.width(56.dp),
                textAlign = TextAlign.Center,
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.12f))
                    .clickable(onClick = onPlus),
                contentAlignment = Alignment.Center,
            ) { Text("+", style = type.rowLabel, color = colors.accent) }
        }
    }
}

/**
 * 全屏 AI 主动来电响铃浮层（对齐 iOS `IncomingCallOverlayView`）。
 */
@Composable
fun IncomingCallOverlay(
    state: IncomingCallUiState,
    onAnswer: () -> Unit,
    onReject: () -> Unit,
) {
    if (!state.isRinging) return
    val scale = if (rememberReducedMotion()) {
        1f
    } else {
        val pulse = rememberInfiniteTransition(label = "ringPulse")
        val animated by pulse.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.18f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "ringScale",
        )
        animated
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("incoming-call-overlay")
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xF00B1020),
                        Color(0xF511182C),
                        Color(0xFA060912),
                    ),
                ),
            )
            .clickable(enabled = false) {}
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 32.dp, vertical = 48.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(top = 44.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                color = Color.White.copy(alpha = 0.12f),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(
                    text = if (state.isPreview) tr("模拟来电测试", "Simulated Incoming Call") else tr("AI 主动语音来电", "AI Voice Call"),
                    color = Color.White.copy(alpha = 0.85f),
                    style = Luma.type.caption,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.height(32.dp))
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(136.dp)
                        .scale(scale)
                        .clip(CircleShape)
                        .background(Luma.colors.accent.copy(alpha = 0.24f)),
                )
                RoleAvatar(state.avatarUri, state.roleName, size = 108.dp)
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = state.roleName.ifBlank { tr("AI 伙伴", "AI Companion") },
                style = Luma.type.pageTitle.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.reason.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = tr("「${state.reason}」", "\"${state.reason}\""),
                    style = Luma.type.body,
                    color = Color.White.copy(alpha = 0.78f),
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(bottom = 28.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF3B30))
                        .clickable(onClick = onReject),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = IosIcons.Phone,
                        contentDescription = tr("拒接", "Decline"),
                        tint = Color.White,
                        modifier = Modifier
                            .size(30.dp)
                            .rotate(135f),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(tr("拒接", "Decline"), style = Luma.type.caption, color = Color.White.copy(alpha = 0.85f))
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF34C759))
                        .clickable(onClick = onAnswer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = IosIcons.Phone,
                        contentDescription = tr("接听", "Accept"),
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(tr("接听", "Accept"), style = Luma.type.caption, color = Color.White.copy(alpha = 0.85f))
            }
        }
    }
}
