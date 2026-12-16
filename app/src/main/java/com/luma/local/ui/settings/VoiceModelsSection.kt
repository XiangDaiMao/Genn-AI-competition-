package com.luma.local.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.util.tr
import com.luma.local.voice.VoiceModelPack
import com.luma.local.voice.VoiceModelStore
import com.luma.local.voice.VoiceModelTransfer
import kotlin.math.roundToInt

@Composable
fun VoiceModelsSection(store: VoiceModelStore, initialLanguage: String = "zh-CN") {
    val context = LocalContext.current
    val installed by store.installed.collectAsStateWithLifecycle()
    val transfer by store.transfer.collectAsStateWithLifecycle()
    var selected by rememberSaveable(initialLanguage) { mutableStateOf(VoiceModelPack.forLanguage(initialLanguage)) }
    var importing by rememberSaveable { mutableStateOf<VoiceModelPack?>(null) }
    var linkError by rememberSaveable { mutableStateOf<String?>(null) }
    val busy = transfer?.running == true
    val ready = selected in installed
    val download = selected.download
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pack = importing
        importing = null
        if (uri != null && pack != null) store.install(pack, uri)
    }

    Column(verticalArrangement = Arrangement.spacedBy(LumaSpace.cardGap)) {
        LumaSectionHeader(title = tr("离线语音识别", "Offline speech recognition"))
        Text(
            tr(
                "通话在本机识别语音。普通话模型随应用安装，通话语言可在声线设置中切换。",
                "Voice calls transcribe speech on-device. Mandarin is bundled; switch call language in voice settings.",
            ),
            style = Luma.type.caption,
            color = Luma.colors.textSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(LumaSpace.s)) {
            VoiceModelPack.entries.forEach { pack ->
                val packLabel = if (pack == VoiceModelPack.MANDARIN) tr("普通话", "Mandarin") else tr("英语", "English")
                LumaChip(packLabel, selected = pack == selected, enabled = !busy, onClick = {
                    selected = pack
                    linkError = null
                })
            }
        }
        val selectedLabel = if (selected == VoiceModelPack.MANDARIN) tr("普通话", "Mandarin") else tr("英语", "English")
        val status = when {
            download == null -> tr("内置普通话识别 · X-ASR Zipformer", "Bundled Mandarin ASR · X-ASR Zipformer")
            ready -> tr("${selected.title}识别模型已安装", "$selectedLabel speech model installed")
            else -> tr(
                "${selected.title}识别模型约 ${(download.bytes / (1024.0 * 1024.0)).roundToInt()} MB",
                "$selectedLabel speech model (~${(download.bytes / (1024.0 * 1024.0)).roundToInt()} MB)",
            )
        }
        Text(
            status,
            style = Luma.type.rowLabel,
            color = Luma.colors.textPrimary,
        )
        val current = transfer?.takeIf { it.pack == selected }
        if (download != null && current?.running == true) {
            if (current.phase == VoiceModelTransfer.Phase.Installing) {
                Text(tr("正在解压并校验模型…", "Extracting and verifying model…"), color = Luma.colors.textSecondary)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                val progress = (current.bytesRead.toFloat() / download.bytes).coerceIn(0f, 1f)
                val operation = if (current.phase == VoiceModelTransfer.Phase.Downloading) tr("下载中", "Downloading") else tr("导入中", "Importing")
                Text("$operation ${(progress * 100).toInt()}%", color = Luma.colors.textSecondary)
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
            LumaButton(tr("取消", "Cancel"), store::cancel, style = LumaButtonStyle.Ghost)
        }
        current?.error?.let { Text(it, color = Luma.colors.danger) }
        linkError?.let { Text(it, color = Luma.colors.danger) }

        if (!ready && download != null) {
            LumaButton(tr("下载${selected.title}模型", "Download $selectedLabel model"), { store.install(selected) }, enabled = !busy)
            LumaButton(
                tr("导入 ZIP", "Import ZIP"),
                {
                    importing = selected
                    picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                },
                style = LumaButtonStyle.Secondary,
                enabled = !busy,
            )
            LumaButton(
                tr("用浏览器下载 ZIP", "Download ZIP in browser"),
                {
                    linkError = null
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(download.url))) }
                        .onFailure {
                            linkError = com.luma.local.util.AppLanguage.tr(
                                "无法打开浏览器。文件名为 ${download.archiveName}.zip。",
                                "Cannot open browser. File name: ${download.archiveName}.zip.",
                            )
                        }
                },
                style = LumaButtonStyle.Ghost,
                enabled = !busy,
            )
            Text(
                tr("手动下载后直接导入 ${download.archiveName}.zip。", "Import ${download.archiveName}.zip after downloading manually."),
                style = Luma.type.caption,
                color = Luma.colors.textSecondary,
            )
        }

        LumaDivider(startInset = 0.dp)
        LumaSectionHeader(title = tr("语音播报", "Speech synthesis (TTS)"))
        Text(
            tr("播报使用系统中已安装的离线音色，语速和音调可在声线设置中调整。", "Uses offline system TTS voices. Adjust speech rate and pitch in voice settings."),
            style = Luma.type.caption,
            color = Luma.colors.textSecondary,
        )
        LumaButton(
            tr("打开语音合成设置", "Open system TTS settings"),
            {
                runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                    .onFailure {
                        linkError = com.luma.local.util.AppLanguage.tr(
                            "本机没有语音合成设置入口。",
                            "No system TTS settings found on this device.",
                        )
                    }
            },
            style = LumaButtonStyle.Ghost,
        )
    }
}
