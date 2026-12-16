package com.luma.local.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.R
import com.luma.local.domain.CloudConnection
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.CloudSettings
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.tr
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * API 添加/编辑页（v0.10.0 独立路由，depth=2；G1/P0-5）。
 *
 * 原 `CloudConnectionEditor` 表单整体迁入：新建（空表单）/ 编辑（回填）/
 * 保存中 / 校验失败（字段级错误文案）。保存成功回调返回管理页。
 * 免费用户多开拦截在管理页入口完成；此处再保存时仍有存储层兜底 check。
 */
@Composable
fun CloudEditorScreen(
    vm: SettingsViewModel,
    id: String,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    val settings by vm.settings.collectAsStateWithLifecycle()
    val existing = settings.cloudConnections.firstOrNull { it.id == id }
    val colors = Luma.colors
    val newName = stringResource(R.string.cloud_default_name, settings.cloudConnections.size + 1)
    var initialized by remember(id) { mutableStateOf(false) }
    var savedId by rememberSaveable(id) { mutableStateOf(id.ifBlank { UUID.randomUUID().toString() }) }
    var name by rememberSaveable(id) { mutableStateOf(newName) }
    var providerId by rememberSaveable(id) { mutableStateOf(CloudProviderKind.OPENAI.id) }
    var url by rememberSaveable(id) { mutableStateOf(CloudProviderKind.OPENAI.defaultBaseUrl) }
    // Credentials intentionally never enter saved-instance state.
    var key by remember(id) { mutableStateOf("") }
    var model by rememberSaveable(id) { mutableStateOf(CloudProviderKind.OPENAI.defaultModel) }
    var providerMenu by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(existing?.id) {
        if (!initialized && (id.isBlank() || existing != null)) {
            existing?.let {
                name = it.name
                providerId = it.config.provider.id
                url = it.config.baseUrl
                key = it.config.apiKey
                model = it.config.model
            }
            initialized = true
        }
    }
    val provider = CloudProviderKind.fromId(providerId)
    val config = CloudSettings(provider = provider, baseUrl = url.trim(), apiKey = key.trim(), model = model.trim())

    LumaPageScaffold(
        title = stringResource(if (id.isBlank()) R.string.cloud_add_title else R.string.cloud_edit_title),
        onBack = onBack,
        modifier = Modifier.testTag("cloud-editor"),
        verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap),
    ) {
        LumaCard {
            Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.m)) {
                LumaTextField(name, { name = it.take(40) }, label = stringResource(R.string.cloud_config_name), enabled = !saving)
                Text(stringResource(R.string.cloud_provider), style = Luma.type.caption, color = colors.textSecondary)
                BoxMenuHost {
                    LumaButton(provider.displayName, { providerMenu = true }, modifier = Modifier.fillMaxWidth(), style = LumaButtonStyle.Secondary, enabled = !saving)
                    LumaDropdownMenu(providerMenu, { providerMenu = false }) {
                        CloudProviderKind.entries.forEach { item ->
                            DropdownMenuItem(text = { Text(item.displayName) }, onClick = {
                                providerMenu = false
                                if (item.id != providerId) {
                                    providerId = item.id
                                    url = item.defaultBaseUrl
                                    model = item.defaultModel
                                    key = ""
                                }
                            })
                        }
                    }
                }
                LumaTextField(url, { url = it }, label = stringResource(R.string.cloud_base_url), keyboardType = KeyboardType.Uri, enabled = !saving)
                LumaTextField(
                    key, { key = it },
                    label = stringResource(R.string.cloud_api_key),
                    keyboardType = KeyboardType.Password,
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !saving,
                )
                LumaTextField(model, { model = it }, label = stringResource(R.string.cloud_model_id), enabled = !saving)
                if (provider.quickModels.isNotEmpty()) {
                    var modelsOpen by remember { mutableStateOf(false) }
                    BoxMenuHost {
                        LumaButton(stringResource(R.string.cloud_choose_model), { modelsOpen = true }, style = LumaButtonStyle.Ghost, enabled = !saving)
                        LumaDropdownMenu(modelsOpen, { modelsOpen = false }) {
                            provider.quickModels.forEach { candidate ->
                                DropdownMenuItem(text = { Text(candidate) }, onClick = { model = candidate; modelsOpen = false })
                            }
                        }
                    }
                }
                if (provider.hint.isNotBlank()) Text(provider.hint, style = Luma.type.caption, color = colors.textSecondary)
                Text(stringResource(R.string.cloud_save_note), style = Luma.type.caption, color = colors.textSecondary)
                error?.let { Text(it, color = colors.danger, style = Luma.type.caption) }
                LumaButton(
                    text = stringResource(R.string.cloud_save_config),
                    onClick = {
                        saving = true
                        error = null
                        scope.launch {
                            vm.saveConnection(CloudConnection(savedId, name, config))
                                .onSuccess { onSaved() }
                                .onFailure { error = it.message }
                            saving = false
                        }
                    },
                    enabled = name.isNotBlank() && config.isConfigured && !saving,
                    loading = saving,
                    modifier = Modifier.fillMaxWidth().testTag("cloud-save-config"),
                )
            }
        }
        // 竞赛版：国产模型参考（云端预设 / 开放权重分开列出）。原版界面不显示此卡片。
        if (com.luma.local.domain.Edition.competitionTools) {
            ChineseModelReferenceCard(
                provider = provider,
                enabled = !saving,
                onPickProvider = { picked ->
                    providerId = picked.id
                    url = picked.defaultBaseUrl
                    model = picked.defaultModel
                    key = ""
                },
            )
        }
    }
}

/**
 * 国产模型参考卡：点击厂商即填入官方 Base URL 与默认模型。
 *
 * 数据来自 [com.luma.local.domain.ChineseModelCatalog]（核对日期见其常量）。云端模型与开放权重分开列出；
 * 「可本地部署」只表示权重量级适合手机，不代表已在本应用完成真机验证。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChineseModelReferenceCard(
    provider: CloudProviderKind,
    enabled: Boolean,
    onPickProvider: (CloudProviderKind) -> Unit,
) {
    val colors = Luma.colors
    val vendor = com.luma.local.domain.ChineseModelCatalog.vendorOf(provider)
    LumaCard {
        Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.m)) {
            Text(tr("国产模型", "Chinese models"), style = Luma.type.caption, color = colors.textSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LumaSpace.s),
                verticalArrangement = Arrangement.spacedBy(LumaSpace.s),
            ) {
                com.luma.local.domain.ChineseModelCatalog.cloudVendors.forEach { item ->
                    val kind = item.provider ?: return@forEach
                    LumaChip(
                        text = kind.displayName,
                        selected = kind == provider,
                        enabled = enabled,
                        onClick = { onPickProvider(kind) },
                    )
                }
            }
            if (vendor == null) {
                Text(
                    tr(
                        "选择上方厂商可一键填入官方地址与默认模型；其它 OpenAI 兼容服务仍可照常配置。",
                        "Pick a vendor above to fill in its official endpoint and default model; other OpenAI-compatible services still work as before.",
                    ),
                    style = Luma.type.caption,
                    color = colors.textSecondary,
                )
            } else {
                Text(
                    tr("云端模型 · ${vendor.name}", "Cloud models · ${vendor.name}"),
                    style = Luma.type.overline,
                    color = colors.textSecondary,
                )
                vendor.cloud.forEach { m ->
                    Text(
                        "· ${m.id} — ${m.positioning}${capabilityNote(m)}",
                        style = Luma.type.caption,
                        color = colors.textSecondary,
                    )
                }
                Text(
                    tr("开放权重与本地部署", "Open weights & on-device deployment"),
                    style = Luma.type.overline,
                    color = colors.textSecondary,
                )
                vendor.openWeights.forEach { w ->
                    val feasibility = if (w.onDevice) tr("可本地部署", "on-device feasible") else tr("手机端不可部署", "not feasible on phones")
                    Text(
                        "· ${w.name}（${w.params}）— ${w.license} — $feasibility",
                        style = Luma.type.caption,
                        color = colors.textSecondary,
                    )
                }
                Text(
                    tr(
                        "模型 ID 取自厂商官方文档，许可与体量取自官方模型卡；「未确认」表示官方页面没有明确说明，不做推断。",
                        "Model IDs come from official vendor docs; licenses and sizes from official model cards. \"Unconfirmed\" means the official page does not state it.",
                    ),
                    style = Luma.type.caption,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

/** 上下文 / 最大输出 / 工具调用 / 思考模式的标注；未核实的字段不显示。 */
private fun capabilityNote(m: com.luma.local.domain.CloudModelPreset): String {
    val parts = buildList {
        m.contextWindow?.let { add("上下文 ${formatTokenCount(it)}") }
        m.maxOutput?.let { add("输出 ${formatTokenCount(it)}") }
        m.toolCalling?.let { add(if (it) "工具调用 ✓" else "工具调用 ✗") }
        m.thinking?.let { add(if (it) "思考模式 ✓" else "思考模式 ✗") }
    }
    return if (parts.isEmpty()) "" else "（${parts.joinToString(" · ")}）"
}

private fun formatTokenCount(tokens: Int): String =
    if (tokens >= 1_000_000) {
        val m = tokens / 1_000_000.0
        (if (m == m.toLong().toDouble()) m.toLong().toString() else "%.1f".format(m)) + "M"
    } else {
        "${tokens / 1000}K"
    }

/** DropdownMenu 必须挂在有布局坐标的 Box 内；这里是该 Box 的薄封装。 */
@Composable
private fun BoxMenuHost(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Box { content() }
}
