package com.luma.local.ui.worlds

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.luma.local.data.repo.RoleRepository
import com.luma.local.data.repo.StoryWorld
import com.luma.local.data.repo.WorldRepository
import com.luma.local.domain.Role
import com.luma.local.domain.WorldQrTransfer
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「我的 → 导入世界观」专属页：
 * 支持拍照扫二维码、相册选二维码图、JSON 文件或口令粘贴导入世界观（与 iOS 世界观二维码完全互通），
 * 也支持把本机世界观一键生成二维码名片分享给另一台手机扫描。
 */
@Composable
fun WorldQrImportScreen(
    identityId: Long,
    worldRepo: WorldRepository,
    roleRepo: RoleRepository,
    onBack: () -> Unit,
) {
    // 路由级返回由 LumaRoot 的 PredictiveBackHandler 统一承接。
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val worlds by remember(identityId) { worldRepo.observe(identityId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val roles by remember { roleRepo.observeRoles() }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    val collector = remember { WorldQrTransfer.ChunkCollector() }
    var pendingBundle by remember { mutableStateOf<WorldQrTransfer.WorldBundle?>(null) }
    var pasteText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    var selectedWorldIndex by remember { mutableIntStateOf(0) }
    var currentQrPage by remember { mutableIntStateOf(0) }
    var qrBitmaps by remember { mutableStateOf<List<Bitmap>>(emptyList()) }

    fun handleQrString(raw: String) {
        runCatching { WorldQrTransfer.decodeScannedText(raw) }
            .onSuccess { decoded ->
                when (decoded) {
                    is WorldQrTransfer.DecodedQr.SingleWorld -> {
                        collector.reset()
                        pendingBundle = decoded.bundle
                        status = null
                    }
                    is WorldQrTransfer.DecodedQr.ChunkPart -> {
                        val assembled = collector.insert(decoded.part)
                        if (assembled != null) {
                            pendingBundle = assembled
                            status = null
                        } else {
                            status = AppLanguage.tr(
                                "已读取分片 ${collector.receivedCount}/${collector.total}，请继续扫描或选择下一张二维码。",
                                "Read chunk ${collector.receivedCount}/${collector.total}. Scan or pick the next QR code.",
                            )
                            statusIsError = false
                        }
                    }
                    is WorldQrTransfer.DecodedQr.ChatMigration -> {
                        status = AppLanguage.tr(
                            "检测到聊天记录迁移二维码，请前往「我的 → 聊天记录迁移与备份」接收。",
                            "Detected a chat migration QR code. Open Me → Chat Migration & Backup to receive it.",
                        )
                        statusIsError = true
                    }
                }
            }
            .onFailure {
                status = it.message ?: AppLanguage.tr("无法识别该二维码。", "Unable to recognize this QR code.")
                statusIsError = true
            }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview(),
    ) { bitmap ->
        if (bitmap == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.Default) { decodeQrFromBitmap(bitmap) }
            if (text != null) handleQrString(text)
            else {
                status = AppLanguage.tr(
                    "照片中未识别到清晰的二维码，请靠近对准后重试，或从相册选择原图。",
                    "No clear QR code found in the photo. Move closer or select the original image from Photos.",
                )
                statusIsError = true
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        // 二维码识别只依赖亮度信息：RGB_565 解码可把大图内存占用减半，识别完立即回收。
                        val bmp = BitmapFactory.decodeStream(
                            stream, null,
                            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 },
                        ) ?: return@use null
                        try { decodeQrFromBitmap(bmp) } finally { bmp.recycle() }
                    }
                }.getOrNull()
            }
            if (text != null) handleQrString(text)
            else {
                status = AppLanguage.tr("图片中未检测到二维码。", "No QR code detected in image.")
                statusIsError = true
            }
        }
    }

    val jsonFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
            }
            if (!text.isNullOrBlank()) handleQrString(text)
            else {
                status = AppLanguage.tr("无法读取选中的世界观文件。", "Unable to read the selected story world file.")
                statusIsError = true
            }
        }
    }

    val selectedWorld: StoryWorld? = worlds.getOrNull(selectedWorldIndex.coerceIn(0, (worlds.size - 1).coerceAtLeast(0)))

    LaunchedEffect(selectedWorld, roles) {
        currentQrPage = 0
        if (selectedWorld == null) {
            qrBitmaps = emptyList()
            return@LaunchedEffect
        }
        val boundRoles = roles.filter { it.id in selectedWorld.roleIds }.map { r ->
            WorldQrTransfer.RoleSnapshot(
                id = java.util.UUID.nameUUIDFromBytes("luma-role-${r.id}".toByteArray()).toString(),
                name = r.name,
                background = r.background,
                personality = r.personality,
                languageStyle = r.languageStyle,
                relationships = r.relationships,
                worldview = r.worldview,
                instructions = r.systemPrompt,
                memory = r.memory,
                greeting = r.greeting,
            )
        }
        qrBitmaps = withContext(Dispatchers.Default) {
            runCatching {
                val strings = WorldQrTransfer.encodeToQrStrings(
                    title = selectedWorld.setting.title,
                    summary = selectedWorld.setting.description,
                    roles = boundRoles,
                )
                strings.mapNotNull { renderQrBitmap(it, 620) }
            }.getOrDefault(emptyList())
        }
    }

    LumaPageScaffold(
        title = tr("导入世界观", "Import Story World"),
        onBack = onBack,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap)) {
            LumaCard(padding = PaddingValues(LumaSpace.l)) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCode2,
                        contentDescription = null,
                        tint = Luma.colors.accent,
                        modifier = Modifier.size(44.dp),
                    )
                    Text(tr("扫描二维码导入世界观", "Scan QR Code to Import World"), style = Luma.type.cardTitle, color = Luma.colors.textPrimary)
                    Text(
                        tr(
                            "与 iPhone 世界观二维码完全互通，导入时自动创建并关联附带角色设定。",
                            "Compatible with iPhone Story World QR codes; bundled characters are created and linked automatically.",
                        ),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                    LumaButton(
                        text = tr("拍照扫码导入", "Scan QR Code"),
                        onClick = { cameraLauncher.launch(null) },
                        leadingIcon = Icons.Rounded.CameraAlt,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LumaButton(
                            text = tr("相册识码", "From Photos"),
                            onClick = { galleryLauncher.launch("image/*") },
                            style = LumaButtonStyle.Secondary,
                            leadingIcon = Icons.Rounded.PhotoLibrary,
                            modifier = Modifier.weight(1f),
                        )
                        LumaButton(
                            text = tr("导入文件", "Import File"),
                            onClick = { jsonFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            style = LumaButtonStyle.Secondary,
                            leadingIcon = Icons.Rounded.Description,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            LumaCard(padding = PaddingValues(LumaSpace.m)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("粘贴世界观二维码口令 / JSON", "Paste World Code / JSON"), style = Luma.type.rowLabel, color = Luma.colors.textPrimary)
                    OutlinedTextField(
                        value = pasteText,
                        onValueChange = { pasteText = it },
                        placeholder = { Text("genn://world/z1/...") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3,
                    )
                    LumaButton(
                        text = tr("解析并预览", "Parse & Preview"),
                        onClick = { handleQrString(pasteText) },
                        enabled = pasteText.trim().isNotEmpty(),
                        style = LumaButtonStyle.Secondary,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            status?.let { msg ->
                LumaCard(padding = PaddingValues(LumaSpace.m)) {
                    Text(
                        text = msg,
                        style = Luma.type.body,
                        color = if (statusIsError) Luma.colors.danger else Luma.colors.accent,
                    )
                }
            }

            LumaSectionHeader(title = tr("生成我的世界观二维码", "Share My Story World QR"))
            if (worlds.isEmpty()) {
                LumaCard(padding = PaddingValues(LumaSpace.l)) {
                    Text(
                        tr(
                            "暂无可分享的世界观，先在「我的 → 世界观」创建一个即可在此生成二维码名片。",
                            "No story worlds yet. Create one in Me → Story Worlds to generate a shareable QR code here.",
                        ),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                }
            } else {
                LumaCard(padding = PaddingValues(LumaSpace.l)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            worlds.forEachIndexed { idx, item ->
                                val active = idx == selectedWorldIndex
                                Box(
                                    modifier = Modifier
                                        .height(44.dp)
                                        .clip(LumaRadius.chip)
                                        .background(if (active) Luma.colors.accent else Luma.colors.cardGlassBottom)
                                        .clickable { selectedWorldIndex = idx }
                                        .padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = item.setting.title,
                                        style = Luma.type.overline,
                                        color = if (active) Color.White else Luma.colors.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        val activeBmp = qrBitmaps.getOrNull(currentQrPage)
                        if (activeBmp != null) {
                            Box(
                                modifier = Modifier
                                    .clip(LumaRadius.card)
                                    .background(Color.White)
                                    .padding(12.dp)
                            ) {
                                Image(
                                    bitmap = activeBmp.asImageBitmap(),
                                    contentDescription = tr("世界观二维码", "Story world QR code"),
                                    modifier = Modifier.size(236.dp),
                                )
                            }
                            Text(
                                text = tr(
                                    "${selectedWorld?.setting?.title.orEmpty()} · 含 ${selectedWorld?.roleIds?.size ?: 0} 位角色",
                                    "${selectedWorld?.setting?.title.orEmpty()} · ${selectedWorld?.roleIds?.size ?: 0} character(s)",
                                ),
                                style = Luma.type.caption,
                                color = Luma.colors.textSecondary,
                            )
                            if (qrBitmaps.size > 1) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = {
                                        currentQrPage = (currentQrPage - 1 + qrBitmaps.size) % qrBitmaps.size
                                    }) {
                                        Icon(Icons.Rounded.ChevronLeft, contentDescription = tr("上一张", "Previous"))
                                    }
                                    Text(tr("分片 ${currentQrPage + 1} / ${qrBitmaps.size}", "Part ${currentQrPage + 1} / ${qrBitmaps.size}"), fontWeight = FontWeight.SemiBold)
                                    IconButton(onClick = {
                                        currentQrPage = (currentQrPage + 1) % qrBitmaps.size
                                    }) {
                                        Icon(Icons.Rounded.ChevronRight, contentDescription = tr("下一张", "Next"))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingBundle?.let { bundle ->
        AlertDialog(
            onDismissRequest = { pendingBundle = null },
            title = { Text(tr("确认导入世界观「${bundle.title}」？", "Import story world \"${bundle.title}\"?")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (bundle.summary.isNotBlank()) {
                        Text(bundle.summary.take(260), fontSize = 13.sp)
                    }
                    val names = bundle.personas.joinToString(tr("、", ", ")) { it.name }.ifBlank { tr("无附带角色", "None") }
                    Text(
                        tr("包含 ${bundle.personas.size} 位角色：$names", "Includes ${bundle.personas.size} character(s): $names"),
                        fontSize = 12.sp,
                        color = Luma.colors.textSecondary,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = bundle
                    pendingBundle = null
                    scope.launch {
                        runCatching {
                            val existingRoles = roleRepo.getAll()
                            val linkedIds = mutableSetOf<Long>()
                            var createdCount = 0
                            for (snap in target.personas) {
                                val matched = existingRoles.firstOrNull {
                                    it.name.trim().equals(snap.name.trim(), ignoreCase = true)
                                }
                                if (matched != null) {
                                    linkedIds += matched.id
                                } else {
                                    val newId = roleRepo.save(
                                        Role(
                                            name = snap.name,
                                            background = snap.background,
                                            personality = snap.personality,
                                            languageStyle = snap.languageStyle,
                                            relationships = snap.relationships,
                                            worldview = snap.worldview,
                                            systemPrompt = snap.instructions,
                                            memory = snap.memory,
                                            greeting = snap.greeting,
                                        )
                                    )
                                    linkedIds += newId
                                    createdCount += 1
                                }
                            }
                            val existingWorld = worlds.firstOrNull {
                                it.setting.title.trim().equals(target.title.trim(), ignoreCase = true)
                            }
                            worldRepo.save(
                                identityId = identityId,
                                worldId = existingWorld?.setting?.id ?: 0L,
                                title = target.title,
                                description = target.summary,
                                roleIds = (existingWorld?.roleIds.orEmpty() + linkedIds),
                            )
                            AppLanguage.tr(
                                "已成功导入世界观「${target.title}」（新增 $createdCount 位角色，关联 ${linkedIds.size} 位角色）。",
                                "Imported \"${target.title}\" ($createdCount new, ${linkedIds.size} linked character(s)).",
                            )
                        }.onSuccess { msg ->
                            status = msg
                            statusIsError = false
                            pasteText = ""
                        }.onFailure { err ->
                            status = AppLanguage.tr("导入失败：${err.message}", "Import failed: ${err.message}")
                            statusIsError = true
                        }
                    }
                }) {
                    Text(tr("确认导入", "Import"))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBundle = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}

internal fun renderQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to 2,
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        val offset = y * sizePx
        for (x in 0 until sizePx) {
            pixels[offset + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
    }
    Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    }
}.getOrNull()

internal fun decodeQrFromBitmap(bitmap: Bitmap): String? = runCatching {
    val width = bitmap.width
    val height = bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val source = RGBLuminanceSource(width, height, pixels)
    val binary = BinaryBitmap(HybridBinarizer(source))
    val hints = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
    )
    MultiFormatReader().decode(binary, hints).text
}.getOrNull()
