package com.luma.local.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.EdgeCloudSettings
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.PrivacyPolicy
import com.luma.local.domain.RouteMode
import com.luma.local.experiment.MetricsStats
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.components.LumaSwitch
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.ui.theme.Luma
import com.luma.local.util.tr
import java.util.Locale

/**
 * 竞赛版「竞赛功能」页：端云协同路由、隐私策略、智能体、本地推理优化与实验系统。
 * 原版不显示此页（入口与路由内容都由 [com.luma.local.domain.Edition.competition] 把关）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompetitionPanel(vm: SettingsViewModel, settings: LumaSettings) {
    val edge = settings.edgeCloud
    val records by vm.experimentRecords.collectAsStateWithLifecycle(initialValue = emptyList())
    val prices by vm.experimentPrices.collectAsStateWithLifecycle()
    val update: ((EdgeCloudSettings) -> EdgeCloudSettings) -> Unit = { vm.updateEdgeCloud(it) }

    LumaSectionHeader(tr("端云协同路由", "Edge-cloud routing"))
    SettingsGroupCard {
        LumaRow(
            title = tr("端云协同", "Edge-cloud routing"),
            subtitle = tr("按隐私、网络、任务复杂度决定走本地还是云端；关闭后沿用「角色绑定云端就走云端」", "Route each request by privacy, network and task complexity; off restores the original per-character behaviour"),
            trailing = { LumaSwitch(checked = edge.enabled, onCheckedChange = { v -> update { it.copy(enabled = v) } }) },
            onClick = { update { it.copy(enabled = !it.enabled) } },
        )
    }
    if (edge.enabled) {
        SettingsGroupCard {
            Text(tr("路由模式", "Route mode"), style = Luma.type.body, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(LumaSpace.xs), verticalArrangement = Arrangement.spacedBy(LumaSpace.xs)) {
                RouteMode.entries.forEach { mode ->
                    LumaChip(text = tr(mode.labelZh, mode.labelEn), selected = edge.mode == mode, onClick = { update { it.copy(mode = mode) } })
                }
            }
            Text(routeModeHint(edge.mode), style = Luma.type.caption, color = Luma.colors.textSecondary, modifier = Modifier.fillMaxWidth())
            LumaDivider()
            LumaRow(
                title = tr("失败自动回退", "Automatic fallback"),
                subtitle = tr("云端请求失败且本地模型就绪时改用本地重新生成", "Retry locally when the cloud request fails and a local model is loaded"),
                trailing = { LumaSwitch(checked = edge.fallbackEnabled, onCheckedChange = { v -> update { it.copy(fallbackEnabled = v) } }) },
                onClick = { update { it.copy(fallbackEnabled = !it.fallbackEnabled) } },
            )
        }
    }

    LumaSectionHeader(tr("隐私保护", "Privacy"))
    SettingsGroupCard {
        Text(tr("敏感信息处理策略", "Sensitive-data policy"), style = Luma.type.body, modifier = Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(LumaSpace.xs), verticalArrangement = Arrangement.spacedBy(LumaSpace.xs)) {
            PrivacyPolicy.entries.forEach { policy ->
                LumaChip(text = tr(policy.labelZh, policy.labelEn), selected = edge.privacy == policy, onClick = { update { it.copy(privacy = policy) } }) }
        }
        Text(privacyHint(edge.privacy), style = Luma.type.caption, color = Luma.colors.textSecondary, modifier = Modifier.fillMaxWidth())
    }

    LumaSectionHeader(tr("智能体", "Agents"))
    SettingsGroupCard {
        LumaRow(
            title = tr("工具调用（云端）", "Tool calling (cloud)"),
            subtitle = tr("云端回复可调用计算器、当前时间、会话检索；需要 OpenAI 兼容服务商，不支持 Claude 原生协议", "Cloud replies may call calculator, time and conversation-search tools; OpenAI-compatible providers only"),
            trailing = { LumaSwitch(checked = edge.agentMode, onCheckedChange = { v -> update { it.copy(agentMode = v) } }) },
            onClick = { update { it.copy(agentMode = !edge.agentMode) } },
        )
        LumaDivider()
        LumaRow(
            title = tr("多智能体协作", "Multi-agent crew"),
            subtitle = tr("专业智能体起草 → 审核智能体检查 → 按需修订；每次至少 3 次云端调用，延迟与费用更高", "Specialist drafts, reviewer checks, reviser fixes; at least 3 cloud calls per reply"),
            trailing = { LumaSwitch(checked = edge.multiAgent, onCheckedChange = { v -> update { it.copy(multiAgent = v) } }) },
            onClick = { update { it.copy(multiAgent = !edge.multiAgent) } },
        )
    }

    LumaSectionHeader(tr("本地推理优化", "On-device inference"))
    SettingsGroupCard {
        LumaRow(
            title = tr("加载前内存预检", "Memory precheck before load"),
            subtitle = tr("可用内存低于「模型 1.25 倍 + 512MB」时拒绝加载并提示，避免闪退；加载被系统中断会在下次启动提示", "Block loading when available memory is below ~1.25× model size + 512MB; interrupted loads are reported on next launch"),
            trailing = { LumaSwitch(checked = edge.loadGuard, onCheckedChange = { v -> update { it.copy(loadGuard = v) } }) },
            onClick = { update { it.copy(loadGuard = !it.loadGuard) } },
        )
        LumaDivider()
        LumaRow(
            title = tr("后台闲置卸载", "Unload when idle in background"),
            subtitle = tr("退到后台闲置 10 分钟后释放模型内存，回到前台自动重新加载", "Release model memory after 10 idle minutes in the background; reload on return"),
            trailing = { LumaSwitch(checked = edge.idleUnload, onCheckedChange = { v -> update { it.copy(idleUnload = v) } }) },
            onClick = { update { it.copy(idleUnload = !it.idleUnload) } },
        )
    }

    LumaSectionHeader(tr("实验系统", "Experiments"))
    SettingsGroupCard {
        LumaRow(
            title = tr("记录生成指标", "Record generation metrics"),
            subtitle = tr("记录路由目标、首 Token 延迟、生成速度、内存峰值与是否回退；不含任何对话原文", "Records route target, first-token latency, speed, peak memory and fallbacks; never stores conversation text"),
            trailing = { LumaSwitch(checked = edge.metricsEnabled, onCheckedChange = { v -> update { it.copy(metricsEnabled = v) } }) },
            onClick = { update { it.copy(metricsEnabled = !it.metricsEnabled) } },
        )
        LumaDivider()
        LumaRow(
            title = tr("运行对照实验", "Run controlled experiment"),
            subtitle = tr("在对话页「工具」菜单中运行：10 个任务 × 仅本地 / 仅云端 / 自动路由", "Run from the chat Tools menu: 10 tasks × local-only / cloud-only / auto"),
            chevron = false,
        )
    }

    val stats = remember(records) { MetricsStats.summarize(records) }
    if (stats.isNotEmpty()) {
        LumaCard(modifier = Modifier.fillMaxWidth()) {
            Text(tr("累计 ${records.size} 次生成", "${records.size} generations in total"), style = Luma.type.body)
            records.groupBy { it.arm ?: "" }.filterKeys { it.isNotEmpty() }.toSortedMap().forEach { (arm, list) ->
                val passed = list.count { it.passed }
                Text(tr("分组 $arm：通过 $passed / ${list.size}", "Arm $arm: passed $passed / ${list.size}"), style = Luma.type.caption, color = Luma.colors.textSecondary)
            }
            LumaDivider()
            stats.forEach { s ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(s.target, style = Luma.type.caption, color = Luma.colors.textSecondary)
                    Text(
                        tr(
                            "成功 ${s.successCount}/${s.count} · 首 Token ${s.medianFirstTokenMs?.let { "$it ms" } ?: "—"} · ${s.avgTokensPerSecond?.let { String.format(Locale.ROOT, "%.1f", it) + " tok/s" } ?: "—"}",
                            "ok ${s.successCount}/${s.count} · first token ${s.medianFirstTokenMs?.let { "$it ms" } ?: "—"} · ${s.avgTokensPerSecond?.let { String.format(Locale.ROOT, "%.1f", it) + " tok/s" } ?: "—"}",
                        ),
                        style = Luma.type.caption,
                    )
                }
            }
        }
    }
    var confirmClear by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.exportExperimentCsv(uri)
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
        LumaButton(
            text = tr("导出 CSV", "Export CSV"),
            onClick = { exportLauncher.launch("genn-ai-metrics.csv") },
            enabled = records.isNotEmpty(),
            modifier = Modifier.weight(1f),
            style = LumaButtonStyle.Secondary,
        )
        LumaButton(
            text = tr("清空记录", "Clear records"),
            onClick = { confirmClear = true },
            enabled = records.isNotEmpty(),
            modifier = Modifier.weight(1f),
            style = LumaButtonStyle.Danger,
        )
    }
    if (confirmClear) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(tr("清空全部实验记录？", "Clear all experiment records?")) },
            text = { Text(tr("只删除本机的指标文件，不影响聊天记录与模型。", "Only deletes the local metrics file; chats and models are untouched.")) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { vm.clearExperiments(); confirmClear = false }) {
                    Text(tr("清空", "Clear"), color = Luma.colors.danger)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmClear = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    LumaSectionHeader(tr("云端费用估算", "Cloud cost estimate"))
    PriceEditor(
        prices = prices,
        onSave = { provider, input, output -> vm.setCloudPrice(provider, input, output) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PriceEditor(prices: Map<String, Pair<Double, Double>>, onSave: (String, Double?, Double?) -> Unit) {
    var provider by rememberSaveable { mutableStateOf(CloudProviderKind.DEEPSEEK.name) }
    var input by rememberSaveable { mutableStateOf("") }
    var output by rememberSaveable { mutableStateOf("") }
    SettingsGroupCard {
        Text(
            tr("填写服务商官网公布的单价（元 / 百万 Token），用于 CSV 的费用列。不填则该列留空，不会产生任何扣费。", "Enter the provider's published price (CNY per million tokens) for the cost column. Leave blank for no estimate; nothing is charged."),
            style = Luma.type.caption,
            color = Luma.colors.textSecondary,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(LumaSpace.xs), verticalArrangement = Arrangement.spacedBy(LumaSpace.xs)) {
            CloudProviderKind.entries.forEach { kind ->
                LumaChip(text = kind.name, selected = provider == kind.name, onClick = { provider = kind.name })
            }
        }
        val current = prices[provider]
        LumaRow(
            title = provider,
            trailingText = current?.let { String.format(Locale.ROOT, "¥%.2f / ¥%.2f", it.first, it.second) },
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
            LumaTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                label = tr("输入单价", "Input price"),
                keyboardType = KeyboardType.Decimal,
            )
            LumaTextField(
                value = output,
                onValueChange = { output = it },
                modifier = Modifier.weight(1f),
                label = tr("输出单价", "Output price"),
                keyboardType = KeyboardType.Decimal,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
            LumaButton(
                text = tr("保存单价", "Save price"),
                onClick = {
                    val inPrice = input.toDoubleOrNull()
                    val outPrice = output.toDoubleOrNull()
                    onSave(provider, inPrice, outPrice)
                },
                enabled = input.toDoubleOrNull() != null && output.toDoubleOrNull() != null,
                modifier = Modifier.weight(1f),
                style = LumaButtonStyle.Secondary,
            )
            LumaButton(
                text = tr("清除", "Remove"),
                onClick = { onSave(provider, null, null); input = ""; output = "" },
                enabled = current != null,
                modifier = Modifier.weight(1f),
                style = LumaButtonStyle.Ghost,
            )
        }
    }
}

@Composable
private fun routeModeHint(mode: RouteMode): String = when (mode) {
    RouteMode.AUTO -> tr("自动：简单任务走本地，复杂任务走云端，两端都可用时再看网络与隐私", "Auto: simple tasks on-device, complex tasks in the cloud, then network and privacy")
    RouteMode.LOCAL_PREFERRED -> tr("本地优先：中等复杂度任务优先本地", "Prefer on-device for medium-complexity tasks")
    RouteMode.CLOUD_PREFERRED -> tr("云端优先：中等复杂度任务优先云端", "Prefer cloud for medium-complexity tasks")
    RouteMode.LOCAL_ONLY -> tr("仅本地：绝不联网，本地模型未就绪时停止生成", "Local only: never leaves the device; stops if no local model is ready")
    RouteMode.CLOUD_ONLY -> tr("仅云端：不使用本地模型；隐私策略为「仅本地」且含敏感信息时停止生成", "Cloud only: no local model; stops if the privacy policy forbids the cloud")
}

@Composable
private fun privacyHint(policy: PrivacyPolicy): String = when (policy) {
    PrivacyPolicy.LOCAL_FIRST -> tr("本地优先：只要上下文含手机号、身份证、住址等敏感信息，就只交给本地模型", "Local first: any phone, ID or address in context keeps the request on-device")
    PrivacyPolicy.REDACT -> tr("脱敏后上云：敏感片段替换为「[手机号1]」这类占位符，原文不出本机，回复展示前还原", "Redact: sensitive spans become placeholders like [phone 1] and are restored locally")
    PrivacyPolicy.ASK -> tr("每次询问：含敏感信息时暂停生成，等你授权（当前版本不弹授权框，会直接停止并提示）", "Ask: pauses for approval (this build stops and explains instead of showing a dialog)")
    PrivacyPolicy.LOCAL_ONLY -> tr("仅本地：含敏感信息时绝不发往云端，本地模型不可用则停止生成", "Local only: sensitive content never leaves the device; stops if no local model")
}
