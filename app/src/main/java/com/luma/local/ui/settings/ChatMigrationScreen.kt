package com.luma.local.ui.settings

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.luma.local.data.repo.FullBackupRepository
import com.luma.local.domain.WorldQrTransfer
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaCard
import com.luma.local.ui.components.LumaPageScaffold
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.ui.worlds.decodeQrFromBitmap
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 微信风格「聊天记录迁移与备份」（Android 端）：
 * - 导出聊天记录与角色迁移包（ZIP），可保存到云盘或通过微信/系统分享给另一台设备；
 * - 支持同一 Wi-Fi 扫码/粘贴链接直接从 iPhone 局域网拉取聊天记录迁移包并合并；
 * - 支持从文件/云盘一键恢复备份（绝不覆盖 API 密钥）。
 */
@Composable
fun ChatMigrationScreen(
    fullBackupRepo: FullBackupRepository,
    chatRepo: com.luma.local.data.repo.ChatRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val conversations by chatRepo.observeConversations()
        .collectAsState(initial = emptyList())
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var exportSelection by remember { mutableStateOf(setOf<Long>()) }
    var busy by remember { mutableStateOf(false) }
    var lanLink by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var senderLink by remember { mutableStateOf<String?>(null) }
    var senderResult by remember { mutableStateOf<String?>(null) }
    val senderRef = remember { java.util.concurrent.atomic.AtomicReference<ChatMigrationSender?>(null) }

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { senderRef.get()?.close() }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            runCatching { fullBackupRepo.exportTo(uri, exportSelection) }
                .onSuccess { count ->
                    status = AppLanguage.tr(
                        "聊天记录与角色备份已导出（共 $count 条记录，不含 API 密钥）。",
                        "Backup exported ($count records, excluding API keys).",
                    )
                    statusIsError = false
                }
                .onFailure { err ->
                    status = AppLanguage.tr("导出失败：${err.message}", "Export failed: ${err.message}")
                    statusIsError = true
                }
            busy = false
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            runCatching { fullBackupRepo.importFrom(uri) }
                .onSuccess { res ->
                    status = AppLanguage.tr(
                        "已智能合并聊天记录：${res.identities} 身份 / ${res.roles} 角色 / ${res.conversations} 会话 / ${res.messages} 条消息。",
                        "Merged backup: ${res.identities} identities / ${res.roles} characters / ${res.conversations} chats / ${res.messages} messages.",
                    )
                    statusIsError = false
                }
                .onFailure { err ->
                    status = AppLanguage.tr("导入失败：${err.message}", "Import failed: ${err.message}")
                    statusIsError = true
                }
            busy = false
        }
    }

    fun pullFromLanLink(raw: String) {
        val link = WorldQrTransfer.parseChatMigrationLink(raw)
        if (link == null) {
            status = AppLanguage.tr(
                "不是有效的局域网聊天记录迁移二维码或链接（genn://chat-migrate?...）。",
                "Invalid LAN chat migration QR code or link (genn://chat-migrate?...).",
            )
            statusIsError = true
            return
        }
        busy = true
        status = AppLanguage.tr(
            "正在通过同一 Wi-Fi 连接 ${link.host}:${link.port} 接收聊天记录…",
            "Connecting over Wi-Fi to ${link.host}:${link.port} to receive chat history…",
        )
        statusIsError = false
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = (URL(link.downloadUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15_000
                        readTimeout = 180_000
                        requestMethod = "GET"
                    }
                    try {
                        if (conn.responseCode != 200) {
                            error(
                                AppLanguage.tr(
                                    "旧设备拒绝连接（HTTP ${conn.responseCode}），请确保旧设备停留在迁移二维码页。",
                                    "Connection refused (HTTP ${conn.responseCode}). Keep the migration QR screen open on the other device.",
                                ),
                            )
                        }
                        val tempFile = File(context.cacheDir, "genn_lan_migration.zip")
                        conn.inputStream.use { input ->
                            tempFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        try {
                            fullBackupRepo.importFrom(Uri.fromFile(tempFile))
                        } finally {
                            tempFile.delete()
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
            }
            result.onSuccess { res ->
                status = AppLanguage.tr(
                    "局域网迁移完成：合并 ${res.conversations} 个会话、${res.messages} 条消息、${res.roles} 位角色。",
                    "LAN transfer complete: merged ${res.conversations} chats, ${res.messages} messages, and ${res.roles} characters.",
                )
                statusIsError = false
                lanLink = ""
            }.onFailure { err ->
                status = AppLanguage.tr("局域网接收失败：${err.message}", "LAN transfer failed: ${err.message}")
                statusIsError = true
            }
            busy = false
        }
    }

    fun startSender() {
        senderRef.get()?.close()
        senderRef.set(null)
        senderLink = null
        senderResult = null
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val zip = File(context.cacheDir, "genn_migrate_sender.zip")
                    val count = fullBackupRepo.exportToFile(zip, selectedIds)
                    val host = localIpv4Address()
                        ?: error(AppLanguage.tr("未连接到同一 Wi-Fi 网络", "Not connected to a Wi-Fi network"))
                    val sender = ChatMigrationSender(zip) {
                        senderResult = AppLanguage.tr("新设备已开始接收迁移数据…", "The new device started downloading…")
                    }
                    senderRef.set(sender)
                    Triple(sender, host, count)
                }
            }
            result.onSuccess { (sender, host, count) ->
                senderLink = "genn://chat-migrate?host=$host&port=${sender.port}&token=${sender.token}&conversations=$count"
                sender.start()
            }.onFailure { err ->
                status = AppLanguage.tr("生成迁移二维码失败：${err.message}", "Failed to create the migration QR: ${err.message}")
                statusIsError = true
            }
            busy = false
        }
    }

    val cameraScanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview(),
    ) { bmp ->
        if (bmp == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.Default) { decodeQrFromBitmap(bmp) }
            if (text != null) pullFromLanLink(text)
            else {
                status = AppLanguage.tr(
                    "未识别到迁移二维码，请靠近对准旧设备屏幕或直接粘贴局域网地址。",
                    "No migration QR code detected. Hold closer to the screen or paste the LAN link directly.",
                )
                statusIsError = true
            }
        }
    }

    val galleryScanLauncher = rememberLauncherForActivityResult(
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
                            BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 },
                        ) ?: return@use null
                        try { decodeQrFromBitmap(bmp) } finally { bmp.recycle() }
                    }
                }.getOrNull()
            }
            if (text != null) pullFromLanLink(text)
            else {
                status = AppLanguage.tr("图片中未检测到迁移二维码。", "No migration QR code found in image.")
                statusIsError = true
            }
        }
    }

    LumaPageScaffold(
        title = tr("聊天记录迁移与备份", "Chat Migration & Backup"),
        onBack = onBack,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap)) {
            LumaSectionHeader(title = tr("本地与云盘备份恢复（智能合并）", "Local & Cloud Drive Backup (Smart Merge)"))
            LumaCard(padding = PaddingValues(LumaSpace.l)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        tr(
                            "导出聊天记录、角色、世界观与记忆（不含 API 密钥），可保存到系统文件 / 云盘并在换机后一键恢复合并。",
                            "Export chats, characters, story worlds, and memories (excluding API keys) to Files or cloud storage and merge on a new device.",
                        ),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                    LumaButton(
                        text = if (selectedIds.isEmpty()) {
                            tr("导出聊天记录迁移包（ZIP）", "Export Chat Backup (ZIP)")
                        } else {
                            tr("导出选中的 ${selectedIds.size} 个会话（ZIP）", "Export ${selectedIds.size} selected chats (ZIP)")
                        },
                        onClick = {
                            exportSelection = selectedIds
                            exportLauncher.launch("GennChat_Backup.zip")
                        },
                        enabled = !busy,
                        leadingIcon = Icons.Rounded.CloudUpload,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (conversations.isNotEmpty()) {
                        Text(
                            tr("按会话导出（不选则导出全部）", "Export specific chats (none = all)"),
                            style = Luma.type.caption,
                            color = Luma.colors.textSecondary,
                        )
                        Column(
                            modifier = Modifier
                                .heightIn(max = 200.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            conversations.forEach { conversation ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedIds = if (conversation.id in selectedIds) {
                                                selectedIds - conversation.id
                                            } else {
                                                selectedIds + conversation.id
                                            }
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (conversation.id in selectedIds) "☑" else "☐",
                                        color = if (conversation.id in selectedIds) Luma.colors.accent else Luma.colors.textSecondary,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        conversation.title.ifBlank { tr("新对话", "New chat") },
                                        style = Luma.type.body,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    LumaButton(
                        text = tr("从文件 / 云盘导入并合并聊天记录", "Import & Merge from Backup"),
                        onClick = { importLauncher.launch(arrayOf("application/zip", "*/*")) },
                        enabled = !busy,
                        style = LumaButtonStyle.Secondary,
                        leadingIcon = Icons.Rounded.CloudDownload,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            LumaSectionHeader(title = tr("迁移聊天记录到另一台设备（旧设备）", "Migrate to another device (this device)"))
            LumaCard(padding = PaddingValues(LumaSpace.l)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        tr(
                            "在新旧设备连接同一 Wi-Fi 后，本机生成迁移二维码；新设备扫码即可拉取聊天记录、角色与世界观并自动合并。",
                            "Connect both devices to the same Wi-Fi, show this QR code, then scan it on the new device to transfer and merge chats, characters, and story worlds.",
                        ),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                    if (senderLink == null) {
                        LumaButton(
                            text = tr("生成迁移二维码", "Show Migration QR"),
                            onClick = { startSender() },
                            enabled = !busy,
                            leadingIcon = Icons.Rounded.Wifi,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(
                            tr("用新设备扫描下方二维码（需在同一 Wi-Fi 下）", "Scan this QR code on the new device (same Wi-Fi)"),
                            style = Luma.type.caption,
                            color = Luma.colors.textSecondary,
                        )
                        MigrationQrImage(
                            content = senderLink.orEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            senderLink.orEmpty(),
                            style = Luma.type.overline,
                            color = Luma.colors.textTertiary,
                            maxLines = 2,
                        )
                        senderResult?.let {
                            Text(it, style = Luma.type.caption, color = Luma.colors.accent)
                        }
                        LumaButton(
                            text = tr("停止并关闭迁移服务", "Stop Sharing"),
                            onClick = {
                                senderRef.get()?.close()
                                senderRef.set(null)
                                senderLink = null
                                senderResult = null
                            },
                            style = LumaButtonStyle.Secondary,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            LumaSectionHeader(title = tr("同一 Wi-Fi 扫码接收迁移", "Receive Over Wi-Fi via QR Code"))
            LumaCard(padding = PaddingValues(LumaSpace.l)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        tr(
                            "旧手机打开「聊天记录迁移与备份 → 迁移聊天记录到另一台设备」展示二维码后，在此扫码即可通过 Wi-Fi 秒速拉取并合并。",
                            "Open Chat Migration on your other phone to show the QR code, then scan it here over the same Wi-Fi to transfer and merge.",
                        ),
                        style = Luma.type.caption,
                        color = Luma.colors.textSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LumaButton(
                            text = tr("拍照扫码接收", "Scan QR"),
                            onClick = { cameraScanLauncher.launch(null) },
                            enabled = !busy,
                            leadingIcon = Icons.Rounded.CameraAlt,
                            modifier = Modifier.weight(1f),
                        )
                        LumaButton(
                            text = tr("相册识码", "From Photos"),
                            onClick = { galleryScanLauncher.launch("image/*") },
                            enabled = !busy,
                            style = LumaButtonStyle.Secondary,
                            leadingIcon = Icons.Rounded.PhotoLibrary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = lanLink,
                        onValueChange = { lanLink = it },
                        placeholder = { Text("genn://chat-migrate?host=192.168...") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    LumaButton(
                        text = tr("连接局域网接收", "Connect & Receive"),
                        onClick = { pullFromLanLink(lanLink) },
                        enabled = !busy && lanLink.trim().isNotEmpty(),
                        style = LumaButtonStyle.Secondary,
                        leadingIcon = Icons.Rounded.Wifi,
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
        }
    }
}

/** 局域网迁移发送端：缓存 ZIP + 临时 HTTP 服务，供新设备按二维码地址下载。 */
private class ChatMigrationSender(
    private val file: File,
    private val onFirstDownload: () -> Unit,
) {
    val token: String = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
    private val server = java.net.ServerSocket(0)
    @Volatile private var notified = false

    val port: Int get() = server.localPort

    fun start() {
        kotlin.concurrent.thread(isDaemon = true, name = "chat-migration-sender") {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        socket.soTimeout = 10_000
                        val reader = socket.getInputStream().bufferedReader()
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        if (!requestLine.contains("token=$token")) {
                            socket.getOutputStream().write(
                                "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(),
                            )
                            socket.getOutputStream().flush()
                            return@use
                        }
                        val bytes = file.readBytes()
                        val header = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\n" +
                            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply {
                            write(header.toByteArray())
                            write(bytes)
                            flush()
                        }
                        if (!notified) {
                            notified = true
                            onFirstDownload()
                        }
                    }
                }
            }
        }
    }

    fun close() {
        runCatching { server.close() }
        runCatching { file.delete() }
    }
}

/** 取本机 Wi-Fi 局域网 IPv4 地址（与 iOS 迁移二维码保持一致）。 */
private fun localIpv4Address(): String? = runCatching {
    java.net.NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<java.net.Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }
        ?.hostAddress
}.getOrNull()

/** 把迁移链接渲染成二维码（ZXing，纯本地生成）。 */
@Composable
private fun MigrationQrImage(content: String, modifier: Modifier = Modifier) {
    val bitmap = remember(content) {
        runCatching {
            val sizePx = 640
            val hints = mapOf(
                com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M,
                com.google.zxing.EncodeHintType.MARGIN to 1,
            )
            val matrix = com.google.zxing.qrcode.QRCodeWriter()
                .encode(content, com.google.zxing.BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                }
            }
            android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            }
        }.getOrNull()
    }
    if (bitmap != null) {
        androidx.compose.foundation.Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = tr("迁移二维码", "Migration QR code"),
            modifier = modifier.padding(vertical = 8.dp),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        )
    }
}
