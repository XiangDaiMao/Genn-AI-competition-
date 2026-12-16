package com.luma.local.ui.membership

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.R
import com.luma.local.domain.MembershipController
import com.luma.local.domain.MembershipLevel
import com.luma.local.domain.RedeemResult
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.components.LumaSegmented
import com.luma.local.ui.components.LumaSwitch
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace
import kotlinx.coroutines.launch

/** 等级 → 徽章文案（纯展示；全站「我的」/设置入口/会员中心共用）。 */
@Composable
fun membershipLevelLabel(level: MembershipLevel): String = stringResource(
    when (level) {
        MembershipLevel.FREE -> R.string.membership_level_free
        MembershipLevel.MEMBER -> R.string.membership_level_member
        MembershipLevel.PRO -> R.string.membership_level_pro
    },
)

/**
 * 会员中心（depth=1 路由）。
 *
 * 结构：等级徽章卡 → 权益对比卡 → 兑换码卡（成功/无效/已使用三态）→
 * 朋友圈自动生成开关 → 模拟等级切换（标注「本地模拟」）。
 * 全部权限能力值由 [MembershipController] 提供，本页只做渲染。
 */
@Composable
fun MembershipScreen(vm: MembershipViewModel, onBack: () -> Unit) {
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    val settings by vm.settings.collectAsStateWithLifecycle()
    val level = settings.membership.level
    val colors = Luma.colors
    val type = Luma.type
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf("") }
    var redeemResult by remember { mutableStateOf<RedeemResult?>(null) }
    var redeeming by remember { mutableStateOf(false) }

    LumaPageScaffold(
        title = stringResource(R.string.membership_title),
        onBack = onBack,
        modifier = Modifier.testTag("membership-page"),
        verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap),
    ) {
        // ---- 等级徽章卡 ----
        LumaCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = membershipLevelLabel(level),
                    style = type.nameTitle,
                    color = colors.accent,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(LumaSpace.xs))
                Text(
                    text = stringResource(R.string.membership_badge_sub),
                    style = type.caption,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }

        // ---- 权益对比卡（三列：普通 / 会员 / PRO，当前等级列高亮）----
        LumaCard {
            LumaSectionHeader(
                title = stringResource(R.string.membership_benefit_title),
                icon = IosIcons.Sparkle,
            )
            Spacer(Modifier.height(LumaSpace.s))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1.4f))
                MembershipLevel.entries.forEach { column ->
                    Text(
                        text = membershipLevelLabel(column),
                        style = type.pill,
                        color = if (column == level) colors.accent else colors.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(LumaSpace.xs))
            BenefitRow(stringResource(R.string.membership_benefit_api), "1", "1", "∞", level)
            BenefitRow(stringResource(R.string.membership_benefit_default), "✓", "✓", "✓", level)
            BenefitRow(stringResource(R.string.membership_benefit_auto), "—", "✓", "✓", level)
            BenefitRow(stringResource(R.string.membership_benefit_prompt), "—", "—", "✓", level)
        }

        // ---- 兑换码卡（US3/US4 三态反馈）----
        LumaCard {
            LumaSectionHeader(
                title = stringResource(R.string.membership_redeem_title),
                icon = IosIcons.Doc,
            )
            Spacer(Modifier.height(LumaSpace.s))
            LumaTextField(
                value = code,
                onValueChange = { code = it.take(24); redeemResult = null },
                label = stringResource(R.string.membership_redeem_hint),
                placeholder = "LUMA-XXXX-XXXX-XXXX",
                singleLine = true,
                capitalization = KeyboardCapitalization.Characters,
                keyboardType = KeyboardType.Ascii,
                autoCorrectEnabled = false,
            )
            redeemResult?.let { result ->
                Spacer(Modifier.height(LumaSpace.xs))
                when (result) {
                    is RedeemResult.Success -> Text(
                        text = stringResource(R.string.redeem_success),
                        style = type.caption,
                        color = colors.success,
                    )
                    is RedeemResult.Invalid -> Text(
                        text = stringResource(R.string.redeem_invalid),
                        style = type.caption,
                        color = colors.danger,
                    )
                    is RedeemResult.AlreadyUsed -> Text(
                        text = stringResource(R.string.redeem_used),
                        style = type.caption,
                        color = colors.danger,
                    )
                }
            }
            Spacer(Modifier.height(LumaSpace.s))
            LumaButton(
                text = stringResource(R.string.membership_redeem_action),
                onClick = {
                    redeeming = true
                    scope.launch {
                        redeemResult = runCatching { vm.redeem(code) }.getOrDefault(RedeemResult.Invalid)
                        if (redeemResult is RedeemResult.Success) code = ""
                        redeeming = false
                    }
                },
                enabled = code.isNotBlank() && !redeeming,
                loading = redeeming,
                modifier = Modifier.fillMaxWidth().testTag("membership-redeem"),
            )
            Spacer(Modifier.height(LumaSpace.xs))
            Text(
                text = stringResource(R.string.membership_redeem_note),
                style = type.overline,
                color = colors.textSecondary,
            )
        }

        // ---- 朋友圈自动生成开关（与生成页会员卡同源）----
        LumaCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.membership_auto_title),
                        style = type.body,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = stringResource(R.string.membership_auto_sub),
                        style = type.caption,
                        color = colors.textSecondary,
                    )
                }
                Spacer(Modifier.width(LumaSpace.s))
                LumaSwitch(
                    checked = settings.momentAutoGenerate,
                    onCheckedChange = { vm.setMomentAutoGenerate(it) },
                    enabled = MembershipController.canAutoMoment(level),
                )
            }
        }

        // ---- 模拟等级切换（调试入口，标注本地模拟）----
        LumaCard {
            LumaSectionHeader(
                title = stringResource(R.string.membership_debug_title),
                subtitle = stringResource(R.string.membership_debug_note),
                icon = IosIcons.Sliders,
            )
            Spacer(Modifier.height(LumaSpace.m))
            LumaSegmented(
                options = MembershipLevel.entries.map { membershipLevelLabel(it) },
                selectedIndex = level.ordinal,
                onSelect = { index -> vm.setDebugLevel(MembershipLevel.entries[index]) },
            )
        }
    }
}

/** 权益对比表的一行：label + 三列能力值，当前等级列 accent 高亮。 */
@Composable
private fun BenefitRow(label: String, free: String, member: String, pro: String, current: MembershipLevel) {
    val colors = Luma.colors
    val type = Luma.type
    val values = listOf(free, member, pro)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LumaSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = type.rowLabel,
            color = colors.textPrimary,
            modifier = Modifier.weight(1.4f),
        )
        MembershipLevel.entries.forEachIndexed { index, column ->
            Text(
                text = values[index],
                style = type.pill,
                color = if (column == current) colors.accent else colors.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
