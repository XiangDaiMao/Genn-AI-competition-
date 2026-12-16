package com.luma.local.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.luma.local.domain.RouteEvidence
import com.luma.local.domain.RouteReason
import com.luma.local.domain.RouteTarget
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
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
 * 竞赛版聊天页的轻量路由凭证卡：只展示结构化字段（计划 / 实际 / 脱敏计数），
 * 不含 prompt、原文、密钥或错误正文。原版不渲染（入口由 [com.luma.local.domain.Edition.competition] 把关）。
 */
@Composable
internal fun RouteEvidenceCard(evidence: RouteEvidence, modifier: Modifier = Modifier) {
    val targetColor = when (evidence.actual) {
        RouteTarget.LOCAL -> Luma.colors.success
        RouteTarget.CLOUD -> Luma.colors.accent
        RouteTarget.BLOCKED -> Luma.colors.danger
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(LumaRadius.row)
            .background(Luma.colors.readingSurface.copy(alpha = 0.82f))
            .border(1.dp, Luma.colors.cardStroke, LumaRadius.row)
            .padding(horizontal = LumaSpace.m, vertical = LumaSpace.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            androidx.compose.material3.Text(
                text = tr("路由凭证", "Route evidence"),
                style = Luma.type.overline,
                color = Luma.colors.textTertiary,
            )
            Spacer(Modifier.weight(1f))
            androidx.compose.material3.Text(
                text = targetLabel(evidence.actual),
                style = Luma.type.caption,
                color = targetColor,
            )
        }
        Spacer(Modifier.height(LumaSpace.xs))
        androidx.compose.material3.Text(
            text = tr(
                "计划 ${targetLabel(evidence.planned)} · ${reasonText(evidence.plannedReasons)}",
                "Planned ${targetLabel(evidence.planned)} · ${reasonText(evidence.plannedReasons)}",
            ),
            style = Luma.type.caption,
            color = Luma.colors.textSecondary,
        )
        androidx.compose.material3.Text(
            text = tr(
                "实际 ${targetLabel(evidence.actual)} · 云端请求 ${if (evidence.cloudRequested) "是" else "否"}" +
                    if (evidence.fallbackUsed) " · 已回退本地" else "",
                "Actual ${targetLabel(evidence.actual)} · cloud request ${if (evidence.cloudRequested) "yes" else "no"}" +
                    if (evidence.fallbackUsed) " · fell back to on-device" else "",
            ),
            style = Luma.type.caption,
            color = Luma.colors.textSecondary,
        )
        androidx.compose.material3.Text(
            text = tr(
                "脱敏 · 检出 ${evidence.sensitiveFound} · 脱敏 ${evidence.sensitiveRedacted} · 出云 ${evidence.cloudCharsSent} 字符",
                "Redaction · found ${evidence.sensitiveFound} · redacted ${evidence.sensitiveRedacted} · sent ${evidence.cloudCharsSent} chars",
            ),
            style = Luma.type.caption,
            color = Luma.colors.textTertiary,
        )
    }
}
