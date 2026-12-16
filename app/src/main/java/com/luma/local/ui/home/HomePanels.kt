package com.luma.local.ui.home

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.luma.local.R
import com.luma.local.domain.CloudSettings
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace

/**
 * 模型中心：嵌入态与独立 route 现在共用同一套 [LumaPageScaffold]（v0.9.4 合并三套背景分支）。
 *
 * 禁止自建 `glassPageSource` / `LiquidGlassScene`（嵌入 HomeScreen 会递归录制崩溃）。
 */
@Composable
fun ModelHubScreen(
    cloud: CloudSettings,
    runtime: ModelRuntimeState,
    onBack: () -> Unit,
    onDownload: () -> Unit,
    onLocal: (List<Uri>) -> Unit,
    onApi: () -> Unit,
    onManage: () -> Unit,
    embedded: Boolean = false,
) {
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) onLocal(it)
    }
    val colors = Luma.colors
    val type = Luma.type

    LumaPageScaffold(
        title = stringResource(R.string.dock_models),
        onBack = if (embedded) null else onBack,
        modifier = Modifier.testTag("model-hub"),
        embedded = embedded,
        contentPadding = PaddingValues(horizontal = LumaSpace.pageH),
        verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap),
    ) {
        Column {
            Text(text = stringResource(R.string.hub_choose_ai), style = type.pageTitle, color = colors.textPrimary)
            Spacer(Modifier.height(LumaSpace.xs))
            Text(
                text = if (cloud.enabled) {
                    cloud.statusLabel
                } else {
                    when (runtime) {
                        is ModelRuntimeState.Ready -> stringResource(R.string.status_local, runtime.modelName)
                        else -> stringResource(R.string.hub_subtitle)
                    }
                },
                style = type.caption,
                color = colors.textSecondary,
            )
            if (cloud.enabled && cloud.isTestService) {
                Spacer(Modifier.height(LumaSpace.xs))
                Text(
                    text = stringResource(R.string.hub_test_service_warning),
                    style = type.caption,
                    color = colors.textSecondary,
                )
            }
        }
        ModelEntry(
            icon = IosIcons.Download,
            title = stringResource(R.string.hub_download),
            detail = stringResource(R.string.hub_download_sub),
            onClick = onDownload,
        )
        ModelEntry(
            icon = IosIcons.Folder,
            title = stringResource(R.string.hub_local_load),
            detail = stringResource(R.string.hub_local_load_sub),
            onClick = { picker.launch(arrayOf("*/*")) },
        )
        ModelEntry(
            icon = IosIcons.Cloud,
            title = stringResource(R.string.hub_api),
            detail = stringResource(R.string.hub_api_sub),
            onClick = onApi,
        )
        LumaButton(
            text = stringResource(R.string.hub_manage_existing),
            onClick = onManage,
            style = LumaButtonStyle.Secondary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 入口卡：静态玻璃 + 图标底托（取代旧的 readingSurface 纯色块）。 */
@Composable
private fun ModelEntry(
    icon: ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit,
) {
    val colors = Luma.colors
    val type = Luma.type
    LumaCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(LumaRadius.iconTile)
                    .background(colors.rowFill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(LumaSpace.m))
            Column(Modifier.weight(1f)) {
                Text(text = title, style = type.cardTitle, color = colors.textPrimary)
                Spacer(Modifier.height(LumaSpace.xxs))
                Text(text = detail, style = type.caption, color = colors.textSecondary)
            }
            Spacer(Modifier.width(LumaSpace.s))
            Icon(
                imageVector = IosIcons.Chevron,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}
