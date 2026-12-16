package com.luma.local.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
import com.luma.local.domain.CompetitionDemo
import com.luma.local.domain.DemoScenarioResult
import com.luma.local.domain.RouteReason
import com.luma.local.domain.RouteTarget
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.tr

@Composable
private fun targetLabel(target: RouteTarget): String = when (target) {
    RouteTarget.LOCAL -> tr("本地", "on-device")
    RouteTarget.CLOUD -> tr("云端", "cloud")
    RouteTarget.BLOCKED -> tr("已拦截", "blocked")
}

@Composable
private fun reasonText(reasons: List<RouteReason>): String =
    reasons.map { tr(it.labelZh, it.labelEn) }.joinToString("；")

/**
 * 竞赛版「三场景演示」页：用同一个 [com.luma.local.domain.EdgeCloudRouter] 跑三条合成路线，
 * 默认不发起真实 API、不加载权重；结果明确标注为模拟，且不写入实验统计或 CSV。
 */
@Composable
internal fun CompetitionDemoPanel() {
    val results = remember { CompetitionDemo.run() }
    LumaSectionHeader(tr("三场景演示", "Three-scenario demo"))
    SettingsGroupCard {
        Text(
            text = tr(
                "模拟演示：以下结论由内置合成环境用同一个路由器计算，不会发起真实 API 请求、不加载模型权重，也不会写入实验统计或 CSV。",
                "Simulated demo: results below are computed by the same router over built-in synthetic inputs. No real API call, no model weights, and nothing is written to experiments or CSV.",
            ),
            style = Luma.type.caption,
            color = Luma.colors.warning,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    results.forEach { result -> DemoScenarioCard(result) }
}

@Composable
private fun DemoScenarioCard(result: DemoScenarioResult) {
    val target = result.decision.target
    val targetColor = when (target) {
        RouteTarget.LOCAL -> Luma.colors.success
        RouteTarget.CLOUD -> Luma.colors.accent
        RouteTarget.BLOCKED -> Luma.colors.danger
    }
    SettingsGroupCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(result.scenario.title, style = Luma.type.body, color = Luma.colors.textPrimary)
                Text(result.scenario.subtitle, style = Luma.type.caption, color = Luma.colors.textSecondary)
            }
            Text(targetLabel(target), style = Luma.type.caption, color = targetColor)
        }
        LumaDivider()
        Text(
            text = tr(
                "计划 ${targetLabel(target)} · ${reasonText(result.decision.reasons)}",
                "Planned ${targetLabel(target)} · ${reasonText(result.decision.reasons)}",
            ),
            style = Luma.type.caption,
            color = Luma.colors.textSecondary,
        )
        Text(
            text = tr(
                "云端出站 ${if (result.cloudEgress) "是" else "否"}（模拟结论）· 检出敏感 ${result.sensitiveFound}",
                "Cloud egress ${if (result.cloudEgress) "yes" else "no"} (simulated) · sensitive ${result.sensitiveFound}",
            ),
            style = Luma.type.caption,
            color = Luma.colors.textTertiary,
        )
        if (target == RouteTarget.BLOCKED) {
            Spacer(Modifier.height(LumaSpace.xs))
            Text(
                text = tr("已拦截：未发起云端请求，内容不会出网。", "Blocked: no cloud request was made; nothing leaves the device."),
                style = Luma.type.caption,
                color = Luma.colors.danger,
            )
        }
    }
}
