package com.luma.local.ui.roles

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import com.luma.local.ui.components.LumaDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.luma.local.R
import com.luma.local.data.db.ModelEntity
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.CloudSettings
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.Role
import com.luma.local.domain.forRole
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.lumaChrome
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.components.lumaGlass
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace

/** Shared static-glass selector; existing roles commit bindings, new roles keep a draft. */
@Composable
fun RoleModelSelector(
    role: Role,
    models: List<ModelEntity>,
    settings: LumaSettings,
    busy: Boolean,
    onSelect: (source: String, localId: Long, providerId: String, model: String) -> Unit,
    onSaveProfile: (CloudSettings) -> Unit,
) {
    val colors = Luma.colors
    val type = Luma.type
    val globalLabel = stringResource(R.string.role_model_global)
    val localLabel = stringResource(R.string.role_model_local)
    val cloudLabel = stringResource(R.string.role_model_cloud)
    val sourceLabel = when (role.modelSource) {
        "local" -> localLabel
        "cloud" -> cloudLabel
        else -> globalLabel
    }
    val boundConnection = settings.cloudConnections.firstOrNull { role.cloudProviderId == "connection:"+it.id }
    val boundProvider = boundConnection?.config?.provider ?: CloudProviderKind.fromId(role.cloudProviderId)
    val provider = if (role.modelSource == "cloud") boundProvider else
        settings.cloud.provider.takeIf { it.appUsageAllowed } ?: CloudProviderKind.DOUBAO
    val profile = boundConnection?.config ?: settings.cloudProfiles[provider] ?: CloudSettings(provider = provider)
    val effective = settings.forRole(role)
    val localName = models.firstOrNull { it.id == effective.selectedModelId }?.displayName
    val status = when {
        effective.cloud.accessIssue!=null -> effective.cloud.accessIssue.orEmpty()
        effective.cloud.enabled && !effective.cloud.provider.appUsageAllowed -> stringResource(R.string.role_model_plan_restriction)
        effective.cloud.enabled && effective.cloud.isConfigured && !effective.cloud.isTestService ->
            stringResource(R.string.role_model_cloud_status, roleModelProviderName(effective.cloud.provider), effective.cloud.effectiveModel)
        effective.cloud.enabled -> stringResource(R.string.role_model_unconfigured)
        localName != null -> stringResource(R.string.role_model_local_status, localName)
        else -> stringResource(R.string.role_model_local_missing)
    }
    var customMode by remember(role.id, provider, role.cloudModel) {
        mutableStateOf(provider.quickModels.isEmpty() || (role.cloudModel.isNotBlank() && role.cloudModel !in provider.quickModels))
    }
    var customModel by remember(role.id, provider, role.cloudModel) { mutableStateOf(role.cloudModel) }
    var keyDraft by remember(role.id, role.modelSource, provider) { mutableStateOf("") }
    var urlDraft by remember(role.id, provider, profile.baseUrl) { mutableStateOf(profile.effectiveBaseUrl) }
    val hasKey = profile.apiKey.isNotBlank()
    val validUrl = runCatching {
        val uri = java.net.URI(urlDraft.trim())
        uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
    }.getOrDefault(false)

    fun selectCloud(kind: CloudProviderKind, model: String) {
        if (!busy && kind.appUsageAllowed) onSelect("cloud", 0L, kind.id, model.trim())
    }

    LumaCard {
        Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
            Text(stringResource(R.string.role_model_title), style = type.cardTitle, color = colors.textPrimary)
            Text(
                stringResource(if (role.id > 0L) R.string.role_model_immediate else R.string.role_model_draft),
                style = type.caption, color = colors.textSecondary,
            )
            Text(status, style = type.caption, color = colors.textSecondary)
            RoleModelMenu(
                label = stringResource(R.string.role_model_source), value = sourceLabel, enabled = !busy,
                options = listOf(
                    ModelMenuOption("global", globalLabel),
                    ModelMenuOption("local", localLabel, models.isNotEmpty()),
                    ModelMenuOption("cloud", cloudLabel),
                ),
                onPick = { source ->
                    if (source != role.modelSource) when (source) {
                        "global" -> onSelect("global", 0L, "", "")
                        "local" -> models.firstOrNull { it.id == role.defaultModelId }
                            ?.let { onSelect("local", it.id, "", "") }
                            ?: models.firstOrNull()?.let { onSelect("local", it.id, "", "") }
                        "cloud" -> {
                            val connection=settings.cloudConnections.firstOrNull{it.id==settings.activeCloudConnectionId}
                                ?: settings.cloudConnections.firstOrNull()
                            if(connection!=null)onSelect("cloud",0L,"connection:"+connection.id,connection.config.effectiveModel)
                            else selectCloud(provider,profile.effectiveModel.ifBlank {provider.quickModels.firstOrNull().orEmpty()})
                        }
                    }
                },
            )
            if (models.isEmpty()) {
                Text(stringResource(R.string.role_model_no_local), style = type.caption, color = colors.textSecondary)
            }
            if (role.modelSource == "local") {
                RoleModelMenu(
                    label = localLabel,
                    value = models.firstOrNull { it.id == role.defaultModelId }?.displayName
                        ?: stringResource(R.string.role_model_local_missing),
                    enabled = !busy && models.isNotEmpty(),
                    options = models.map { ModelMenuOption(it.id.toString(), it.displayName) },
                    onPick = { onSelect("local", it.toLong(), "", "") },
                )
            }
            if (role.modelSource == "cloud") {
                if(settings.cloudConnections.isNotEmpty())RoleModelMenu(
                    label=stringResource(R.string.cloud_saved_configs),
                    value=boundConnection?.name ?: stringResource(R.string.role_legacy_connection),enabled=!busy,
                    options=(if(!role.cloudProviderId.startsWith("connection:"))listOf(ModelMenuOption("",stringResource(R.string.role_legacy_connection)))else emptyList())+settings.cloudConnections.map {
                        ModelMenuOption(it.id,it.name,com.luma.local.domain.MembershipController.canUseApi(settings.membership.level,settings.cloudConnections,it.id))
                    },onPick={id ->
                        val connection=settings.cloudConnections.firstOrNull{it.id==id}
                        if(connection==null)selectCloud(provider,profile.effectiveModel)
                        else onSelect("cloud",0L,"connection:"+id,connection.config.effectiveModel)
                    },
                )
                if(boundConnection!=null)Text(stringResource(R.string.role_named_connection_hint),style=type.caption,color=colors.textSecondary)
                if(boundConnection==null && settings.cloudConnections.isEmpty()) {
                RoleModelMenu(
                    label = stringResource(R.string.role_model_provider), value = roleModelProviderName(provider), enabled = !busy,
                    options = CloudProviderKind.entries.map {
                        ModelMenuOption(it.id, roleModelProviderName(it), it.appUsageAllowed)
                    },
                    onPick = { id ->
                        if (id != role.cloudProviderId) {
                            val kind = CloudProviderKind.fromId(id)
                            val saved = settings.cloudProfiles[kind]
                            selectCloud(kind, saved?.effectiveModel.orEmpty().ifBlank {
                                kind.quickModels.firstOrNull() ?: kind.defaultModel
                            })
                        }
                    },
                )
                if (profile.appUsageIssue != null) {
                    Text(stringResource(R.string.role_model_plan_restriction), style = type.caption, color = colors.textSecondary)
                }
                if (provider.appUsageAllowed) {
                    val customLabel = stringResource(R.string.role_model_custom)
                    val modelOptions = (provider.quickModels + profile.effectiveModel + role.cloudModel)
                        .filter { it.isNotBlank() }.distinct()
                    RoleModelMenu(
                        label = stringResource(R.string.role_model_model),
                        value = role.cloudModel.ifBlank { stringResource(R.string.role_model_choose_model) },
                        enabled = !busy,
                        options = modelOptions.map { ModelMenuOption(it, it) } + ModelMenuOption("", customLabel),
                        onPick = { model ->
                            if (model.isEmpty()) customMode = true else selectCloud(provider, model)
                        },
                    )
                    if (customMode) {
                        LumaTextField(
                            value = customModel, onValueChange = { customModel = it }, enabled = !busy,
                            label = stringResource(R.string.role_model_custom),
                            supportingText = stringResource(R.string.role_model_model_hint),
                        )
                        LumaButton(
                            text = stringResource(R.string.role_model_apply),
                            onClick = { selectCloud(provider, customModel) },
                            enabled = !busy && customModel.isNotBlank(), style = LumaButtonStyle.Secondary,
                        )
                    }
                    Text(stringResource(R.string.role_model_profile_title), style = type.rowLabel, color = colors.textPrimary)
                    Text(stringResource(R.string.role_model_profile_hint), style = type.caption, color = colors.textSecondary)
                    LumaTextField(
                        value = keyDraft, onValueChange = { keyDraft = it }, enabled = !busy,
                        label = stringResource(R.string.role_model_api_key),
                        placeholder = stringResource(if (hasKey) R.string.role_model_key_saved else R.string.role_model_key_empty),
                        keyboardType = KeyboardType.Password, visualTransformation = PasswordVisualTransformation(),
                        supportingText = stringResource(R.string.role_model_key_hint),
                    )
                    LumaTextField(
                        value = urlDraft, onValueChange = { urlDraft = it }, enabled = !busy,
                        label = stringResource(R.string.role_model_base_url), keyboardType = KeyboardType.Uri,
                        isError = urlDraft.isNotBlank() && !validUrl,
                        supportingText = if (urlDraft.isNotBlank() && !validUrl) stringResource(R.string.role_model_url_invalid) else null,
                    )
                    LumaButton(
                        text = stringResource(R.string.role_model_save_profile),
                        onClick = {
                            onSaveProfile(profile.copy(
                                provider = provider, baseUrl = urlDraft.trim(),
                                apiKey = keyDraft.trim().ifBlank { profile.apiKey },
                            ))
                        },
                        enabled = !busy && validUrl && (provider == CloudProviderKind.CUSTOM || keyDraft.isNotBlank() || hasKey),
                        loading = busy, style = LumaButtonStyle.Secondary,
                    )
                }
                }
            }
        }
    }
}

private data class ModelMenuOption(val id: String, val label: String, val enabled: Boolean = true)

@Composable
private fun RoleModelMenu(
    label: String,
    value: String,
    enabled: Boolean,
    options: List<ModelMenuOption>,
    onPick: (String) -> Unit,
) {
    val colors = Luma.colors
    val type = Luma.type
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.xs)) {
        Text(label, style = type.overline, color = colors.textSecondary)
        Box {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .lumaChrome(LumaRadius.field, tintOpacity = 0.88f)
                    .clickable(enabled = enabled) { open = true }
                    .padding(LumaSpace.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(value, style = type.rowLabel, color = colors.textPrimary, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Icon(IosIcons.ChevronDown, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(17.dp))
            }
            LumaDropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label, color = if (option.enabled) colors.textPrimary else colors.textSecondary) },
                        enabled = option.enabled && enabled,
                        onClick = { open = false; onPick(option.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun roleModelProviderName(provider: CloudProviderKind): String = stringResource(when (provider.id) {
    "openai" -> R.string.role_model_provider_openai
    "deepseek" -> R.string.role_model_provider_deepseek
    "zhipu" -> R.string.role_model_provider_zhipu
    "moonshot" -> R.string.role_model_provider_moonshot
    "qwen" -> R.string.role_model_provider_qwen
    "doubao" -> R.string.role_model_provider_doubao
    "ark_agent_plan" -> R.string.role_model_provider_agent_plan
    "ark_coding_plan" -> R.string.role_model_provider_coding_plan
    "anthropic" -> R.string.role_model_provider_anthropic
    "ernie" -> R.string.role_model_provider_ernie
    "spark" -> R.string.role_model_provider_spark
    else -> R.string.role_model_provider_custom
})
