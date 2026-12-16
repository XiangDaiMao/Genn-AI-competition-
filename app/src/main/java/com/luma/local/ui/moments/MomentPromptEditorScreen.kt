package com.luma.local.ui.moments

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.R
import com.luma.local.domain.MembershipController
import com.luma.local.domain.MomentPromptPlaceholders
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.components.LumaSegmented
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace

/**
 * PRO 朋友圈提示词编辑器（v0.10.0 新路由，depth=2；US6/P1-3）。
 *
 * - 多行 [LumaTextField] 编辑模板 + 占位变量 [LumaChip] 快插；
 * - `{{role_name}}` / `{{identity_name}}` 本版已实现替换，
 *   `{{chat_today}}` 仅在常量表留位，chip 置灰标注「下版本可用」；
 * - 「本次生效 / 设为默认」双键存储（`moment_prompt_oneshot_v1` / `moment_prompt_default_v1`）。
 * 仅 PRO 可进入（路由入口已按 [MembershipController.canMomentPrompt] 拦截）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MomentPromptEditorScreen(vm: MomentsViewModel, onBack: () -> Unit) {
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    val settings by vm.settings.collectAsStateWithLifecycle()
    val colors = Luma.colors
    val type = Luma.type
    // 0 = 本次生效（oneshot），1 = 设为默认（default）
    var scopeIndex by rememberSaveable { mutableIntStateOf(0) }
    var text by rememberSaveable { mutableStateOf("") }
    var initialized by remember { mutableStateOf(false) }
    var savedNote by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!initialized) {
            // 优先回填本次模板，其次默认模板，最后空表单。
            text = settings.momentPromptOneshot.ifBlank { settings.momentPromptDefault }
            initialized = true
        }
    }

    LumaPageScaffold(
        title = stringResource(R.string.prompt_editor_title),
        subtitle = stringResource(R.string.prompt_editor_sub),
        onBack = onBack,
        modifier = Modifier.testTag("moment-prompt-editor"),
        verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap),
    ) {
        LumaCard {
            LumaSectionHeader(
                title = stringResource(R.string.prompt_editor_field),
                icon = IosIcons.Compose,
            )
            Spacer(Modifier.height(LumaSpace.s))
            Text(
                text = stringResource(R.string.prompt_editor_placeholder_title),
                style = type.caption,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(LumaSpace.xs))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LumaSpace.xs),
                verticalArrangement = Arrangement.spacedBy(LumaSpace.xs),
            ) {
                LumaChip(
                    text = MomentPromptPlaceholders.ROLE_NAME,
                    onClick = { text += MomentPromptPlaceholders.ROLE_NAME; savedNote = false },
                )
                LumaChip(
                    text = MomentPromptPlaceholders.IDENTITY_NAME,
                    onClick = { text += MomentPromptPlaceholders.IDENTITY_NAME; savedNote = false },
                )
                // chat_today：本版保留位，置灰 + 「下版本可用」。
                LumaChip(
                    text = MomentPromptPlaceholders.CHAT_TODAY,
                    enabled = false,
                    onClick = null,
                )
            }
            Text(
                text = stringResource(R.string.prompt_editor_chat_today_note),
                style = type.overline,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(LumaSpace.s))
            LumaTextField(
                value = text,
                onValueChange = { text = it.take(2000); savedNote = false },
                label = null,
                singleLine = false,
                minLines = 6,
                maxLines = 12,
                placeholder = stringResource(R.string.prompt_editor_placeholder_hint),
            )
            Spacer(Modifier.height(LumaSpace.m))
            LumaSegmented(
                options = listOf(
                    stringResource(R.string.prompt_scope_oneshot),
                    stringResource(R.string.prompt_scope_default),
                ),
                selectedIndex = scopeIndex,
                onSelect = { scopeIndex = it; savedNote = false },
            )
            Spacer(Modifier.height(LumaSpace.m))
            LumaButton(
                text = stringResource(R.string.prompt_editor_save),
                onClick = {
                    val value = text.trim()
                    if (scopeIndex == 0) {
                        vm.saveMomentPrompt(oneshot = value, default = null)
                    } else {
                        vm.saveMomentPrompt(oneshot = null, default = value)
                    }
                    savedNote = true
                },
                enabled = text.isNotBlank(),
                modifier = Modifier.fillMaxWidth().testTag("moment-prompt-save"),
            )
            if (savedNote) {
                Spacer(Modifier.height(LumaSpace.xs))
                Text(
                    text = stringResource(R.string.prompt_editor_saved),
                    style = type.caption,
                    color = colors.success,
                )
            }
        }
        Text(
            text = stringResource(R.string.prompt_editor_hint),
            style = type.caption,
            color = colors.textSecondary,
        )
    }
}
