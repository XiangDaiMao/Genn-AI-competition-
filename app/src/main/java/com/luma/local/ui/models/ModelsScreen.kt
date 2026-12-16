package com.luma.local.ui.models

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import com.luma.local.ui.components.LumaAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.data.db.ModelEntity
import com.luma.local.data.download.CatalogModel
import com.luma.local.data.download.DownloadPhase
import com.luma.local.data.download.DownloadStatus
import com.luma.local.data.download.DownloadSource
import com.luma.local.data.download.ModelCatalog
import com.luma.local.inference.BackendKind
import com.luma.local.inference.GgufInspector
import com.luma.local.inference.ModelFormat
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.ui.chat.GradientButton
import com.luma.local.ui.components.glassSurface
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.MemoryReport
import com.luma.local.util.formatBytes
import com.luma.local.util.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.lumaGlass
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LumaHeaderBar
import com.luma.local.ui.components.LumaSegmented
import com.luma.local.ui.components.GlassPageContent
import com.luma.local.ui.components.LiquidGlassScene
import com.luma.local.ui.components.LocalLiquidGlass
import com.luma.local.ui.components.liquidGlass
import com.luma.local.ui.components.rememberScrolled

enum class ModelsSection { Manage, Downloads }

@Composable
fun ModelsScreen(
    vm: ModelsViewModel,
    onBack: () -> Unit,
    onUnload: () -> Unit,
    onReload: () -> Unit,
    onOpenModelSettings: (Long) -> Unit,
    initialSection: ModelsSection = ModelsSection.Manage,
) {
    val models by vm.models.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val runtime by vm.runtime.collectAsStateWithLifecycle()
    val importState by vm.importState.collectAsStateWithLifecycle()
    val memory by vm.memory.collectAsStateWithLifecycle()
    val downloadState by vm.downloadStatus.collectAsStateWithLifecycle()

    var section by rememberSaveable(initialSection) { mutableStateOf(initialSection) }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var pendingDelete by remember { mutableStateOf<ModelEntity?>(null) }
    var pendingDownload by remember { mutableStateOf<CatalogModel?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.importModels(uris)
    }

    LaunchedEffect(Unit) {
        vm.refreshMemory(context)
        vm.notices.collect { snackbar.showSnackbar(it) }
    }
    LaunchedEffect(runtime) { vm.refreshMemory(context) }
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。

    val selectedModel = models.firstOrNull { it.id == settings.selectedModelId }

    LiquidGlassScene {
        val scrollState = rememberScrollState()
        val scrolled by rememberScrolled(scrollState)
        Box(
            Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            GlassPageContent(Modifier.fillMaxSize()) {

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)                    .padding(top = LumaSpace.headerHSub)
                    .navigationBarsPadding()
                    .padding(bottom = LumaSpace.pageBottom),
            ) {
            Column(
                modifier = Modifier.padding(horizontal = LumaSpace.pageH),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                LumaSegmented(
                    options = listOf(tr("本地模型", "Local models"), tr("在线下载", "Online downloads")),
                    selectedIndex = if (section == ModelsSection.Manage) 0 else 1,
                    onSelect = { index ->
                        section = if (index == 0) ModelsSection.Manage else ModelsSection.Downloads
                    },
                )
                if(section==ModelsSection.Downloads) {
                DownloadSection(
                    models = models,
                    sources = vm.sources,
                    selectedSourceId = settings.downloadSourceId,
                    status = downloadState,
                    partialBytes = vm::partialBytes,
                    onSelectSource = vm::setDownloadSource,
                    onRequestDownload = { pendingDownload = it },
                    onPause = vm::pauseDownload,
                    onResume = vm::resumeDownload,
                    onCancel = vm::cancelDownload,
                )

                } else {
                RuntimeCard(
                    runtime = runtime,
                    model = selectedModel,
                    onUnload = onUnload,
                    onReload = onReload,
                )

                if (memory != null) {
                    MemoryCard(memory = memory!!, onRefresh = { vm.refreshMemory(context) })
                }

                LocalTokenUsageCard(
                    stats = settings.localTokenStats,
                    onReset = vm::resetLocalTokenStats,
                )

                ImportCard(
                    importState = importState,
                    onPick = { picker.launch(arrayOf("*/*")) },
                    onDismissError = vm::dismissImportError,
                )

                SectionLabel(tr("已导入模型", "Imported models"))
                if (models.isEmpty()) {
                    EmptyModels()
                } else {
                    models.forEach { model ->
                        ModelCard(
                            model = model,
                            selected = model.id == settings.selectedModelId,
                            loading = runtime is ModelRuntimeState.Loading,
                            onClick = { vm.selectModel(model.id) },
                            onOpenSettings = { onOpenModelSettings(model.id) },
                            onDelete = { pendingDelete = model },
                        )
                    }
                }

                }
                PrivacyNote()
                Spacer(Modifier.height(8.dp))
            }
            }
            }

            ModelsTopBar(
                onBack = onBack,
                onRefreshMemory = { vm.refreshMemory(context) },
                title = if (section == ModelsSection.Downloads) tr("在线下载", "Online downloads") else tr("本地模型", "Local models"),
                scrolled = scrolled,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
        )
    }

    pendingDelete?.let { model ->
        LumaAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(tr("删除模型文件？", "Delete this model file?"), style = Luma.type.cardTitle) },
            text = {
                Text(
                    tr(
                        "将从应用私有目录中删除「${model.displayName}」（${formatBytes(model.sizeBytes)}），需要时可重新导入。",
                        "\"${model.displayName}\" (${formatBytes(model.sizeBytes)}) will be removed from app storage. You can re-import it later.",
                    ),
                    style = Luma.type.body,
                    color = Luma.colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteModel(model)
                        pendingDelete = null
                    },
                ) { Text(tr("删除", "Delete"), color = Luma.colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    pendingDownload?.let { model ->
        // 该模型未在首选源上核验过时，下载器会自动改用首个已核验的源；这里同步显示实际使用的源。
        val source = ModelCatalog.sourceById(settings.downloadSourceId).takeIf(model::supports)
            ?: ModelCatalog.sources.first(model::supports)
        val sourceLabel = when (source.id) {
            "hf-mirror" -> tr("HF-Mirror 镜像", "HF-Mirror")
            "hf" -> tr("Hugging Face 官方", "Hugging Face")
            "modelscope" -> tr("ModelScope 魔搭", "ModelScope")
            else -> source.label
        }
        LumaAlertDialog(
            onDismissRequest = { pendingDownload = null },
            title = { Text(tr("开始下载模型？", "Start downloading model?"), style = Luma.type.cardTitle) },
            text = {
                Column {
                    Text(
                        text = "${model.displayName} · ${model.fileName}",
                        style = Luma.type.body,
                        color = Luma.colors.textPrimary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = tr(
                            "下载源：$sourceLabel\n文件大小：${formatBytes(model.sizeBytes)}\nSHA-256：${model.sha256.take(16)}…",
                            "Source: $sourceLabel\nSize: ${formatBytes(model.sizeBytes)}\nSHA-256: ${model.sha256.take(16)}…",
                        ),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                        lineHeight = 19.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = tr(
                            "只有联网下载模型时会使用网络；下载完成后自动校验并加入模型列表。",
                            "Network is only used while downloading; files are verified automatically and added to your models.",
                        ),
                        style = Luma.type.overline,
                        color = Luma.colors.textSecondary.copy(alpha = 0.7f),
                        lineHeight = 17.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.startDownload(model)
                        pendingDownload = null
                    },
                ) { Text(tr("开始下载", "Download"), color = Luma.colors.accent) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDownload = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}

@Composable
private fun ModelsTopBar(
    onBack: () -> Unit,
    onRefreshMemory: () -> Unit,
    title: String,
    scrolled: Boolean,
    modifier: Modifier = Modifier,
) {
    val glass = LocalLiquidGlass.current
    val colors = Luma.colors
    val type = Luma.type
    val topAlpha = if (scrolled) {
        if (colors.isDark) 0.90f else 0.92f
    } else {
        if (colors.isDark) 0.68f else 0.72f
    }
    val midAlpha = if (scrolled) {
        if (colors.isDark) 0.62f else 0.68f
    } else {
        if (colors.isDark) 0.30f else 0.34f
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0.0f to colors.sceneTop.copy(alpha = topAlpha),
                    0.68f to colors.sceneTop.copy(alpha = midAlpha),
                    1.0f to Color.Transparent,
                ),
            )
            .padding(horizontal = LumaSpace.pageH, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .liquidGlass(
                        shape = CircleShape,
                        source = glass?.content,
                        elevated = true,
                        refraction = 1.15f,
                        dispersion = 1.35f,
                    )
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = IosIcons.Back,
                    contentDescription = tr("返回", "Back"),
                    tint = colors.textPrimary,
                    modifier = Modifier.size(21.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = type.pageTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = tr("本地运行 · 完全离线", "On-device · Fully offline"),
                    style = type.caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .liquidGlass(
                        shape = CircleShape,
                        source = glass?.content,
                        elevated = true,
                        refraction = 1.15f,
                        dispersion = 1.35f,
                    )
                    .clickable(onClick = onRefreshMemory),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = IosIcons.Refresh,
                    contentDescription = tr("刷新内存信息", "Refresh memory info"),
                    tint = colors.textPrimary,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

@Composable
private fun LocalTokenUsageCard(
    stats: com.luma.local.domain.LocalTokenUsageStats,
    onReset: () -> Unit,
) {
    val colors = Luma.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lumaGlass(LumaRadius.card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = tr("本地模型 Token 用量（估算）", "Local model token usage (estimated)"),
                style = Luma.type.rowLabel,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            if (stats.totalTokens > 0L) {
                TextButton(onClick = onReset) {
                    Text(tr("清零", "Reset"), color = colors.accent, fontSize = 13.sp)
                }
            }
        }
        Text(
            text = if (stats.totalTokens == 0L) {
                tr("尚无本地推理记录（仅统计端上模型，不含云端 API）。", "No local inference records yet (counts on-device models only, excluding cloud APIs).")
            } else {
                tr(
                    "累计 ${stats.totalTokens} tokens（输入 ${stats.inputTokens} · 输出 ${stats.outputTokens} · ${stats.turns} 轮）",
                    "Total ${stats.totalTokens} tokens (In ${stats.inputTokens} · Out ${stats.outputTokens} · ${stats.turns} turns)",
                )
            },
            style = Luma.type.caption,
            color = colors.textSecondary,
        )
        if (stats.turns > 0) {
            Text(
                text = tr(
                    "最近一轮：输入 ${stats.lastTurnInput} · 输出 ${stats.lastTurnOutput} tokens",
                    "Last turn: In ${stats.lastTurnInput} · Out ${stats.lastTurnOutput} tokens",
                ),
                style = Luma.type.overline,
                color = colors.textTertiary,
            )
        }
    }
}

@Composable
private fun RuntimeCard(
    runtime: ModelRuntimeState,
    model: ModelEntity?,
    onUnload: () -> Unit,
    onReload: () -> Unit,
) {
    val colors = Luma.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lumaGlass(LumaRadius.card)
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(LumaRadius.row)
                    .background(Brush.linearGradient(listOf(colors.accent, colors.accent))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = IosIcons.Models,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(13.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when (runtime) {
                        is ModelRuntimeState.Ready -> runtime.modelName
                        is ModelRuntimeState.Loading -> runtime.modelName
                        is ModelRuntimeState.Error -> runtime.modelName
                        ModelRuntimeState.NoModel -> model?.displayName ?: tr("未加载模型", "No model loaded")
                    },
                    style = Luma.type.cardTitle,
                    color = Luma.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val dotColor = when (runtime) {
                        is ModelRuntimeState.Ready -> colors.success
                        is ModelRuntimeState.Loading -> colors.warning
                        is ModelRuntimeState.Error -> colors.danger
                        ModelRuntimeState.NoModel -> Luma.colors.textSecondary.copy(alpha = 0.5f)
                    }
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when (runtime) {
                            is ModelRuntimeState.Ready -> tr(
                                "运行中 · ${runtime.engineName} · ${if (runtime.backend == BackendKind.GPU) "GPU 加速" else "CPU 推理"}",
                                "Running · ${runtime.engineName} · ${if (runtime.backend == BackendKind.GPU) "GPU accelerated" else "CPU inference"}",
                            )
                            is ModelRuntimeState.Loading -> runtime.detail
                            is ModelRuntimeState.Error -> tr("加载失败", "Failed to load")
                            ModelRuntimeState.NoModel -> tr("未加载，选择模型后将自动加载", "Not loaded; select a model to load automatically")
                        },
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                }
            }
        }

        if (runtime is ModelRuntimeState.Ready) {
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InfoPill(
                    label = tr("上下文", "Context"),
                    value = if (runtime.contextTokens > 0) "${fmtTokens(runtime.contextTokens)} tokens" else tr("由模型决定", "Model default"),
                    modifier = Modifier.weight(1f),
                )
                InfoPill(
                    label = tr("加载耗时", "Load time"),
                    value = String.format(Locale.getDefault(), "%.1f s", runtime.loadMillis / 1000f),
                    modifier = Modifier.weight(1f),
                )
            }
            if (runtime.fallbackFromGpu) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = tr("当前设备未能启用 GPU，已自动回退到 CPU。推理速度可能较慢，但功能完整。", "GPU initialization failed; automatically fell back to CPU."),
                    style = Luma.type.overline,
                    color = colors.warning,
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(
                    text = tr("卸载模型", "Unload"),
                    onClick = onUnload,
                    modifier = Modifier.weight(1f),
                )
                SecondaryButton(
                    text = tr("重新加载", "Reload"),
                    onClick = onReload,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            if (runtime is ModelRuntimeState.Error) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = IosIcons.Warning,
                        contentDescription = null,
                        tint = colors.danger,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = runtime.message,
                        style = Luma.type.caption,
                        color = colors.danger,
                    )
                }
            }
            if (runtime is ModelRuntimeState.Loading) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(LumaRadius.hairline),
                    color = colors.accent,
                    trackColor = colors.cardStroke,
                )
            }
            if (runtime !is ModelRuntimeState.Loading && model != null) {
                Spacer(Modifier.height(14.dp))
                GradientButton(
                    text = tr("加载此模型", "Load this model"),
                    icon = IosIcons.Speed,
                    onClick = onReload,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun MemoryCard(memory: MemoryReport, onRefresh: () -> Unit) {
    val colors = Luma.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lumaGlass(LumaRadius.card)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = tr("内存使用", "Memory usage"),
                style = Luma.type.rowLabel,
                color = Luma.colors.textPrimary,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onRefresh) {
                Text(tr("刷新", "Refresh"), style = Luma.type.overline, color = colors.accent)
            }
        }
        MemoryBar(
            label = tr("系统内存", "System memory"),
            detail = "${formatBytes(memory.systemTotalBytes - memory.systemAvailableBytes)} / ${formatBytes(memory.systemTotalBytes)}",
            fraction = memory.systemUsedFraction,
        )
        Spacer(Modifier.height(12.dp))
        MemoryBar(
            label = tr("应用内存", "App memory"),
            detail = "${formatBytes(memory.appUsedBytes)} / ${formatBytes(memory.appHeapMaxBytes)}",
            fraction = memory.appFraction,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = tr("加载大模型时，请确保系统剩余内存充足。", "Ensure sufficient free system memory before loading large models."),
            style = Luma.type.overline,
            color = Luma.colors.textSecondary.copy(alpha = 0.7f),
        )
    }
}

@Composable
private fun MemoryBar(label: String, detail: String, fraction: Float) {
    val colors = Luma.colors
    Column {
        Row {
            Text(
                text = label,
                style = Luma.type.overline,
                color = Luma.colors.textSecondary,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = detail,
                style = Luma.type.overline,
                color = Luma.colors.textSecondary,
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(LumaRadius.hairline)
                .background(colors.cardStroke),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                    .height(5.dp)
                    .clip(LumaRadius.hairline)
                    .background(Brush.horizontalGradient(listOf(colors.accent, colors.accent))),
            )
        }
    }
}

@Composable
private fun ImportCard(
    importState: ImportUiState,
    onPick: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = Luma.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lumaGlass(LumaRadius.card)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = IosIcons.Upload,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tr("导入模型", "Import model"),
                    style = Luma.type.rowLabel,
                    color = Luma.colors.textPrimary,
                )
                Text(
                    text = tr("支持 .litertlm、.gguf；分片模型请把整套 -00001-of-0000N 分片一起选中。", "Supports .litertlm and .gguf; for split models, select all -00001-of-0000N shards together."),
                    style = Luma.type.caption,
                    color = Luma.colors.textSecondary,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        when (importState) {
            is ImportUiState.Copying -> {
                Text(
                    text = tr("正在复制并校验模型 · ${(importState.progress * 100).toInt()}%", "Copying and verifying model · ${(importState.progress * 100).toInt()}%"),
                    style = Luma.type.overline,
                    color = colors.accent,
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { importState.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(LumaRadius.hairline),
                    color = colors.accent,
                    trackColor = colors.cardStroke,
                )
            }

            is ImportUiState.Failed -> {
                Text(
                    text = importState.message,
                    style = Luma.type.caption,
                    color = colors.danger,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GradientButton(
                        text = tr("重新选择", "Pick again"),
                        icon = IosIcons.Upload,
                        onClick = onPick,
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryButton(
                        text = tr("关闭", "Close"),
                        onClick = onDismissError,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            ImportUiState.Idle -> {
                GradientButton(
                    text = tr("选择模型文件", "Choose model file"),
                    icon = IosIcons.Upload,
                    onClick = onPick,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun DownloadSection(
    models: List<ModelEntity>,
    sources: List<DownloadSource>,
    selectedSourceId: String,
    status: DownloadStatus,
    partialBytes: (CatalogModel) -> Long,
    onSelectSource: (String) -> Unit,
    onRequestDownload: (CatalogModel) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = Luma.colors
    val currentSource = ModelCatalog.sourceById(selectedSourceId)
    val currentSourceLabel = when (currentSource.id) {
        "hf-mirror" -> tr("HF-Mirror 镜像", "HF-Mirror")
        "hf" -> tr("Hugging Face 官方", "Hugging Face")
        "modelscope" -> tr("ModelScope 魔搭", "ModelScope")
        else -> currentSource.label
    }
    val currentSourceNote = when (currentSource.id) {
        "hf-mirror" -> tr("国内推荐，文件与 Hugging Face 官方完全一致", "Mirror · identical SHA-256 to official Hugging Face files")
        "hf" -> tr("海外直连，中国大陆可能需要代理", "Direct global source")
        "modelscope" -> tr("国内直连，已验证 .litertlm 文件的 SHA-256 与官方一致", "Direct mirror · verified official .litertlm SHA-256")
        else -> currentSource.note
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lumaGlass(LumaRadius.card)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = IosIcons.Download,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tr("下载模型", "Download models"),
                    style = Luma.type.rowLabel,
                    color = Luma.colors.textPrimary,
                )
                Text(
                    text = tr("仅下载时联网 · 断点续传 · SHA-256 校验", "Online only during download · Resumable · SHA-256 verified"),
                    style = Luma.type.caption,
                    color = Luma.colors.textSecondary,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(
            text = tr("下载源", "Download source"),
            style = Luma.type.overline,
            color = Luma.colors.textSecondary,
        )
        Spacer(Modifier.height(8.dp))
        SourceSelector(
            sources = sources,
            selectedId = currentSource.id,
            onSelect = onSelectSource,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "$currentSourceLabel · $currentSourceNote",
            style = Luma.type.overline,
            color = Luma.colors.textSecondary.copy(alpha = 0.7f),
            lineHeight = 17.sp,
        )

        Spacer(Modifier.height(6.dp))
        ModelCatalog.models.forEach { item ->
            val installed = models.any { it.fileName.equals(item.fileName, ignoreCase = true) }
            val active = status.catalogId == item.id && status.phase != DownloadPhase.IDLE
            CatalogRow(
                item = item,
                installed = installed,
                status = if (active) status else null,
                partial = partialBytes(item),
                onDownload = { onRequestDownload(item) },
                onPause = onPause,
                onResume = onResume,
                onCancel = onCancel,
            )
        }
    }
}

@Composable
private fun SourceSelector(
    sources: List<DownloadSource>,
    selectedId: String,
    onSelect: (String) -> Unit,
) {
    val colors = Luma.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(LumaRadius.row)
            .background(colors.cardGlassBottom)
            .border(1.dp, colors.cardStroke, LumaRadius.row)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        sources.forEach { source ->
            val selected = source.id == selectedId
            val label = when (source.id) {
                "hf-mirror" -> tr("HF-Mirror 镜像", "HF-Mirror")
                "hf" -> tr("Hugging Face 官方", "Hugging Face")
                "modelscope" -> tr("ModelScope 魔搭", "ModelScope")
                else -> source.label
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(LumaRadius.iconTile)
                    .background(if (selected) colors.accent.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable { onSelect(source.id) }
                    .heightIn(min = 44.dp)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = Luma.type.overline,
                    color = if (selected) Luma.colors.textPrimary
                    else Luma.colors.textSecondary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CatalogRow(
    item: CatalogModel,
    installed: Boolean,
    status: DownloadStatus?,
    partial: Long,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = Luma.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .lumaGlass(LumaRadius.row)
            .padding(13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = Luma.type.rowLabel,
                    color = Luma.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "${formatBytes(item.sizeBytes)} · ${item.fileName}",
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                )
            }
            if (installed) {
                Box(
                    modifier = Modifier
                        .clip(LumaRadius.chip)
                        .background(colors.success.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = tr("已安装", "Installed"),
                        style = Luma.type.overline,
                        color = colors.success,
                    )
                }
            }
        }

        if (status != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = when (status.phase) {
                    DownloadPhase.CONNECTING -> tr("正在连接…", "Connecting…")
                    DownloadPhase.DOWNLOADING -> tr("下载中", "Downloading")
                    DownloadPhase.PAUSED -> tr("已暂停", "Paused")
                    DownloadPhase.VERIFYING -> tr("正在校验 SHA-256…", "Verifying SHA-256…")
                    DownloadPhase.IMPORTING -> tr("正在导入模型…", "Importing model…")
                    DownloadPhase.COMPLETED -> tr("下载完成", "Completed")
                    else -> tr("下载失败", "Download failed")
                },
                style = Luma.type.overline,
                color = if (status.phase == DownloadPhase.FAILED) colors.danger else colors.accent,
            )
            Spacer(Modifier.height(7.dp))
            LinearProgressIndicator(
                progress = { status.fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(LumaRadius.hairline),
                color = colors.accent,
                trackColor = colors.cardStroke,
            )
            Spacer(Modifier.height(7.dp))
            val statusSourceLabel = ModelCatalog.sourceById(status.sourceId).let { src ->
                when (src.id) {
                    "hf-mirror" -> tr("HF-Mirror 镜像", "HF-Mirror")
                    "hf" -> tr("Hugging Face 官方", "Hugging Face")
                    "modelscope" -> tr("ModelScope 魔搭", "ModelScope")
                    else -> src.label
                }
            }
            Text(
                text = buildString {
                    append("${formatBytes(status.downloadedBytes)} / ${formatBytes(status.totalBytes)}")
                    if (status.bytesPerSecond > 0) append(" · ${formatBytes(status.bytesPerSecond)}/s")
                    if (status.phase != DownloadPhase.IDLE) {
                        append(" · $statusSourceLabel")
                    }
                },
                style = Luma.type.overline,
                color = Luma.colors.textSecondary,
            )
            status.message?.let { message ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = message,
                    style = Luma.type.overline,
                    color = if (status.phase == DownloadPhase.FAILED) colors.danger
                    else Luma.colors.textSecondary.copy(alpha = 0.75f),
                    lineHeight = 16.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (status.phase) {
                    DownloadPhase.CONNECTING,
                    DownloadPhase.DOWNLOADING,
                    -> {
                        SecondaryButton(text = tr("暂停", "Pause"), onClick = onPause, modifier = Modifier.weight(1f))
                        SecondaryButton(text = tr("取消", "Cancel"), onClick = onCancel, modifier = Modifier.weight(1f))
                    }

                    DownloadPhase.PAUSED -> {
                        SecondaryButton(text = tr("继续", "Resume"), onClick = onResume, modifier = Modifier.weight(1f))
                        SecondaryButton(text = tr("取消", "Cancel"), onClick = onCancel, modifier = Modifier.weight(1f))
                    }

                    DownloadPhase.VERIFYING,
                    DownloadPhase.IMPORTING,
                    -> {
                        SecondaryButton(text = tr("取消", "Cancel"), onClick = onCancel, modifier = Modifier.weight(1f))
                    }

                    DownloadPhase.FAILED -> {
                        SecondaryButton(text = tr("重试", "Retry"), onClick = onDownload, modifier = Modifier.weight(1f))
                        SecondaryButton(text = tr("关闭", "Close"), onClick = onCancel, modifier = Modifier.weight(1f))
                    }

                    else -> Unit
                }
            }
        } else {
            Spacer(Modifier.height(6.dp))
            val itemDescription = when (item.id) {
                "gemma-4-e2b" -> tr("通用对话版本，2.4 GB，适合大多数手机。", "General chat model, 2.4 GB, suitable for most phones.")
                "gemma-4-e2b-gpu" -> tr("GPU 优化版本，1.9 GB，适合支持 GPU 加速的设备。", "GPU-optimized build, 1.9 GB, for devices with GPU acceleration.")
                "gemma-4-e4b" -> tr("参数更多，效果更好，3.4 GB，建议 8 GB 以上内存设备。", "Larger 3.4 GB model with higher quality; 8 GB+ RAM recommended.")
                else -> item.description
            }
            Text(
                text = itemDescription,
                style = Luma.type.caption,
                color = Luma.colors.textSecondary,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(10.dp))
            if (!installed) {
                GradientButton(
                    text = tr("下载到本机", "Download"),
                    icon = IosIcons.Download,
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (partial > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = tr("检测到 ${formatBytes(partial)} 未完成数据，继续下载时会断点续传。", "${formatBytes(partial)} partial download found; will resume automatically."),
                        style = Luma.type.overline,
                        color = colors.warning,
                    )
                }
            } else {
                Text(
                    text = tr("已安装，可在上方模型卡片中切换，或点击调节图标进入独立设置。", "Installed. Switch models above or tap the sliders icon for model settings."),
                    style = Luma.type.overline,
                    color = colors.success,
                )
            }
        }
    }
}

@Composable
private fun ModelCard(
    model: ModelEntity,
    selected: Boolean,
    loading: Boolean,
    onClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = Luma.colors
    val shape = LumaRadius.card
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lumaGlass(shape)
            .clip(shape)
            .background(if (selected) colors.accent.copy(alpha = 0.14f) else Color.Transparent)
            .border(
                1.dp,
                if (selected) colors.userBubbleStroke else colors.cardStroke,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = model.displayName,
                        style = Luma.type.rowLabel,
                        color = Luma.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (selected) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(LumaRadius.chip)
                                .background(colors.accent.copy(alpha = 0.16f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (loading) tr("加载中", "Loading") else tr("使用中", "Active"),
                                style = Luma.type.overline,
                                color = colors.accent,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${formatBytes(model.sizeBytes)} · ${modelContextLabel(model)}",
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = tr("导入于 ${formatDate(model.importedAt)}", "Imported ${formatDate(model.importedAt)}"),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary.copy(alpha = 0.6f),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CapabilityChip(if (model.supportsGpu) tr("GPU 可选", "GPU") else "CPU")
                    if (model.supportsVision) CapabilityChip(tr("视觉", "Vision"))
                    if (model.supportsAudio) CapabilityChip(tr("音频", "Audio"))
                    CapabilityChip(ModelFormat.labelOf(model.fileName))
                    ModelFormat.of(model.fileName)?.let { CapabilityChip(it.engineName) }
                    GgufInspector.parseShard(model.fileName)?.let { CapabilityChip(tr("分片 ${it.count}", "${it.count} shards")) }
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = IosIcons.Sliders,
                    contentDescription = tr("模型独立设置", "Model settings"),
                    tint = Luma.colors.textSecondary.copy(alpha = 0.65f),
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = IosIcons.Trash,
                    contentDescription = tr("删除模型", "Delete model"),
                    tint = Luma.colors.textSecondary.copy(alpha = 0.55f),
                    modifier = Modifier.size(18.dp),
                )
            }
            if (selected) {
                Icon(
                    imageVector = IosIcons.Check,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier
                        .padding(end = 12.dp, start = 2.dp)
                        .size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun CapabilityChip(text: String) {
    val colors = Luma.colors
    Box(
        modifier = Modifier
            .clip(LumaRadius.chip)
            .background(colors.cardGlassBottom)
            .border(1.dp, colors.cardStroke, LumaRadius.chip)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = Luma.type.overline,
            color = Luma.colors.textSecondary,
        )
    }
}

@Composable
private fun EmptyModels() {
    val colors = Luma.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lumaGlass(LumaRadius.card)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = IosIcons.Models,
            contentDescription = null,
            tint = colors.accent.copy(alpha = 0.8f),
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = tr("还没有导入模型", "No local models imported"),
            style = Luma.type.rowLabel,
            color = Luma.colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = tr("导入 .litertlm 或 .gguf 模型即可开始对话。模型不会被打包进 APK，也不会上传。", "Import a .litertlm or .gguf model to start chatting offline. Models stay on your device."),
            style = Luma.type.caption,
            color = Luma.colors.textSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun PrivacyNote() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = IosIcons.Shield,
            contentDescription = null,
            tint = Luma.colors.textSecondary.copy(alpha = 0.6f),
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = tr(
                "模型文件只保存在应用私有目录。仅「下载模型」会联网，聊天与推理过程始终在本机完成，不会上传任何数据。",
                "Model files stay in private app storage. Network is used only when downloading models; local chat and inference run entirely offline.",
            ),
            style = Luma.type.overline,
            color = Luma.colors.textSecondary.copy(alpha = 0.7f),
            lineHeight = 17.sp,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = Luma.type.overline,
        color = Luma.colors.textSecondary,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

@Composable
private fun InfoPill(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(LumaRadius.row)
            .background(Luma.colors.cardGlassBottom)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Text(
            text = label,
            style = Luma.type.overline,
            color = Luma.colors.textSecondary.copy(alpha = 0.7f),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = Luma.type.rowLabel.copy(fontWeight = FontWeight.Medium),
            color = Luma.colors.textPrimary,
        )
    }
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Luma.colors
    Box(
        modifier = modifier
            .clip(LumaRadius.row)
            .background(colors.cardGlassBottom)
            .border(1.dp, colors.cardStroke, LumaRadius.row)
            .clickable(onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = Luma.type.rowLabel,
            color = Luma.colors.textPrimary,
        )
    }
}

@Composable
private fun modelContextLabel(model: ModelEntity): String = when {
    model.maxContextTokens <= 0 -> tr("上下文未知", "Context unknown")
    model.isDynamicContext -> tr("${fmtTokens(model.maxContextTokens)} 上下文 · 可调", "${fmtTokens(model.maxContextTokens)} context · adjustable")
    else -> tr("${fmtTokens(model.maxContextTokens)} 上下文", "${fmtTokens(model.maxContextTokens)} context")
}

private fun fmtTokens(tokens: Int): String = when {
    tokens >= 1024 -> "${tokens / 1024}K"
    else -> tokens.toString()
}

// 模型列表逐行展示导入日期；缓存格式化器与 Date（仅主线程调用）。
private val modelDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
private val modelDate = Date()

private fun formatDate(timestamp: Long): String {
    modelDate.time = timestamp
    return modelDateFormat.format(modelDate)
}
